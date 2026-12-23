(ns quicksilver.server.token-test
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [quicksilver.server.auth :as auth]
            [quicksilver.server.token :as token])
  (:import [java.io StringWriter]
           [java.nio.file Files LinkOption Path]
           [java.nio.file.attribute FileAttribute PosixFilePermissions]))

(defn- invoke [args]
  (let [out (StringWriter.)
        err (StringWriter.)
        code (binding [*out* out *err* err] (token/run args))]
    {:code code :out (str out) :err (str err)}))

(defn- with-temp-dir [f]
  (let [dir (Files/createTempDirectory "quicksilver-token-test" (make-array FileAttribute 0))]
    (try
      (f dir)
      (finally
        (doseq [file (reverse (file-seq (io/file (str dir))))]
          (io/delete-file file true))))))

(defn- posix-permissions [path]
  (PosixFilePermissions/toString
   (Files/getPosixFilePermissions (Path/of (str path) (into-array String []))
                                  (make-array LinkOption 0))))

(defn- token-entry [output]
  (->> (str/split-lines output)
       (filter #(or (str/starts-with? % "{")
                    (str/starts-with? % "#:token{")))
       first
       edn/read-string))

(defn- client-token [output]
  (re-find #"(?m)^qs_[A-Za-z0-9_-]{43}$" output))

(deftest new-command-test
  (testing "new prints a hashed entry and its one-time client token"
    (let [{:keys [code out err]} (invoke ["new" "laptop-read" "read"])
          entry (token-entry out)
          secret (client-token out)
          runtime (auth/resolve-runtime {} [entry])
          handler ((auth/wrap-role runtime :read) (fn [_] {:status 200}))]
      (is (zero? code))
      (is (= "" err))
      (is (str/includes? out "tokens.edn entry"))
      (is (str/includes? out "QS_TOKEN"))
      (is (str/includes? out "config.edn"))
      (is (= "laptop-read" (:token/id entry)))
      (is (= :read (:token/role entry)))
      (is (re-matches #"^[0-9a-f]{64}$" (:token/sha256 entry)))
      (is (not (contains? entry :token/secret)))
      (is (re-matches #"^qs_[A-Za-z0-9_-]{43}$" secret))
      (is (= 200 (:status (handler {:headers {"authorization" (str "Bearer " secret)}}))))))
  (testing "invalid arguments, IDs, and roles exit 2"
    (doseq [args [["new"] ["new" "only-id"] ["new" "id" "write"] ["new" " " "read"]]]
      (let [{:keys [code out err]} (invoke args)]
        (is (= 2 code) (pr-str args))
        (is (= "" out))
        (is (str/includes? err "Usage:"))))))

(deftest dev-init-test
  (with-temp-dir
    (fn [root]
      (let [auth-dir (Path/.resolve root "auth")
            tokens (Path/.resolve auth-dir "tokens.edn")
            dev-env (Path/.resolve auth-dir "dev.env")]
        (testing "creates a private directory, hashed tokens, and dev.env"
          (let [{:keys [code out err]} (invoke ["dev-init" "--dir" (str auth-dir)])
                entries (edn/read-string (slurp (str tokens)))
                env-content (slurp (str dev-env))
                secret (second (re-find #"export QS_TOKEN=\"(qs_[A-Za-z0-9_-]+)\"" env-content))]
            (is (zero? code))
            (is (= "" err))
            (is (str/includes? out (str "Created dev auth files in " auth-dir)))
            (is (= "rwx------" (posix-permissions auth-dir)))
            (is (= "rw-------" (posix-permissions tokens)))
            (is (= "rw-------" (posix-permissions dev-env)))
            (is (= 3 (count entries)))
            (is (= ["dev-admin" "dev-append" "dev-read"] (mapv :token/id entries)))
            (is (= [:admin :append :read] (mapv :token/role entries)))
            (is (every? #(= #{:token/id :token/role :token/sha256} (set (keys %))) entries))
            (is (not (str/includes? (slurp (str tokens)) ":token/secret")))
            (is (not (str/includes? (slurp (str tokens)) "qs_")))
            (is (str/includes? env-content (str "QS_AUTH_TOKENS_FILE=" (pr-str (str tokens)))))
            (is (re-matches #"^qs_[A-Za-z0-9_-]{43}$" secret))
            (is (= (:token/sha256 (first entries))
                   (:token/sha256
                    (:entry (auth/make-hashed-token-entry "dev-admin" :admin secret)))))
            (is (= :enabled (:auth/mode (auth/resolve-runtime {} entries))))))
        (testing "existing files are not overwritten without --force"
          (let [before-tokens (slurp (str tokens))
                before-env (slurp (str dev-env))
                {:keys [code out err]} (invoke ["dev-init" "--dir" (str auth-dir)])]
            (is (= 1 code))
            (is (= "" out))
            (is (str/includes? err "already exists"))
            (is (= before-tokens (slurp (str tokens))))
            (is (= before-env (slurp (str dev-env))))))
        (testing "--force regenerates both files"
          (let [before (slurp (str tokens))
                {:keys [code]} (invoke ["dev-init" "--dir" (str auth-dir) "--force"])]
            (is (zero? code))
            (is (not= before (slurp (str tokens))))
            (is (= 3 (count (edn/read-string (slurp (str tokens))))))))
        (testing "invalid dev-init arguments exit 2"
          (doseq [args [["dev-init" "--bogus"] ["dev-init" "--dir"] ["dev-init" "--force" "--force"]]]
            (let [{:keys [code out err]} (invoke args)]
              (is (= 2 code) (pr-str args))
              (is (= "" out))
              (is (str/includes? err "Usage:")))))))))
