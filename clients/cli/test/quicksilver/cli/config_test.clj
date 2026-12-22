(ns quicksilver.cli.config-test
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [quicksilver.cli.config :as config]))

(defn- write-config [path content]
  (spit (str path) content)
  path)

(defn- value [resolved setting]
  (get-in resolved [:settings setting :value]))

(defn- source [resolved setting]
  (get-in resolved [:settings setting :source]))

(deftest config-path-test
  (testing "QS_CONFIG has the highest priority"
    (is (= "/tmp/custom.edn"
           (config/config-path {"QS_CONFIG" "/tmp/custom.edn"
                                "XDG_CONFIG_HOME" "/tmp/xdg"
                                "HOME" "/tmp/home"}))))
  (testing "XDG_CONFIG_HOME and HOME fallbacks"
    (is (= "/tmp/xdg/quicksilver/config.edn"
           (config/config-path {"XDG_CONFIG_HOME" "/tmp/xdg"
                                "HOME" "/tmp/home"})))
    (is (= "/tmp/home/.config/quicksilver/config.edn"
           (config/config-path {"HOME" "/tmp/home"})))))

(deftest resolve-settings-test
  (fs/with-temp-dir [dir {}]
    (let [config-path (write-config (str dir "/config.edn")
                                    "{:url \"http://file\" :tz \"Europe/Berlin\" :format \"edn\" :limit 7}")
          env {"QS_CONFIG" config-path
               "QS_URL" "http://env"
               "QS_TZ" "Asia/Seoul"
               "QS_FORMAT" "tsv"}]
      (testing "flag > env > file > default"
        (let [resolved (config/resolve-settings env {:url "http://flag"
                                                     :format :pretty})]
          (is (true? (:exists? resolved)))
          (is (= config-path (:path resolved)))
          (is (= "http://flag" (value resolved :url)))
          (is (= :flag (source resolved :url)))
          (is (= "Asia/Seoul" (value resolved :tz)))
          (is (= :env (source resolved :tz)))
          (is (= :pretty (value resolved :format)))
          (is (= :flag (source resolved :format)))
          (is (= 7 (value resolved :limit)))
          (is (= :file (source resolved :limit)))))
      (testing "env overrides file when no flag is provided"
        (let [resolved (config/resolve-settings env {})]
          (is (= "http://env" (value resolved :url)))
          (is (= :env (source resolved :url)))
          (is (= "Asia/Seoul" (value resolved :tz)))
          (is (= :env (source resolved :tz)))
          (is (= :tsv (value resolved :format)))
          (is (= :env (source resolved :format)))
          (is (= :file (source resolved :limit)))))
      (testing "file values beat defaults"
        (let [resolved (config/resolve-settings {"QS_CONFIG" config-path} {})]
          (is (= "http://file" (value resolved :url)))
          (is (= :file (source resolved :url)))
          (is (= "Europe/Berlin" (value resolved :tz)))
          (is (= :file (source resolved :tz)))
          (is (= :edn (value resolved :format)))
          (is (= :file (source resolved :format)))
          (is (= 7 (value resolved :limit)))
          (is (= :file (source resolved :limit)))))
      (testing "limit flag beats the file value"
        (let [resolved (config/resolve-settings env {:limit 2})]
          (is (= 2 (value resolved :limit)))
          (is (= :flag (source resolved :limit))))))))

(deftest default-settings-test
  (fs/with-temp-dir [dir {}]
    (let [missing (str dir "/missing.edn")
          resolved (config/resolve-settings {"QS_CONFIG" missing} {})]
      (is (false? (:exists? resolved)))
      (is (= missing (:path resolved)))
      (is (= config/default-url (value resolved :url)))
      (is (= :default (source resolved :url)))
      (is (= config/default-format (value resolved :format)))
      (is (= :default (source resolved :format)))
      (is (nil? (value resolved :limit)))
      (is (= :default (source resolved :limit)))
      (is (nil? (value resolved :token)))
      (is (= :default (source resolved :token)))
      (is (= :default (source resolved :tz))))))

(deftest token-precedence-and-mask-test
  (fs/with-temp-dir [dir {}]
    (let [config-path (write-config (str dir "/config.edn")
                                    "{:token \"file-token-0123456789\"}")
          env-file {"QS_CONFIG" config-path}
          env-both {"QS_CONFIG" config-path
                    "QS_TOKEN" "env-token-0123456789"}]
      (testing "config file token and masking"
        (let [resolved (config/resolve-settings env-file {})
              masked (config/mask-settings resolved)]
          (is (= "file-token-0123456789" (value resolved :token)))
          (is (= :file (source resolved :token)))
          (is (= "file...6789" (value masked :token)))
          (is (= :file (source masked :token)))
          (is (= "file-token-0123456789" (value resolved :token)))))
      (testing "QS_TOKEN overrides the file token"
        (let [resolved (config/resolve-settings env-both {})]
          (is (= "env-token-0123456789" (value resolved :token)))
          (is (= :env (source resolved :token)))
          (is (= "env-...6789"
                 (value (config/mask-settings resolved) :token))))))))

(deftest mask-token-test
  (is (nil? (config/mask-token nil)))
  (is (= "***" (config/mask-token "short")))
  (is (= "***" (config/mask-token "abcdefghijk")))
  (is (= "abcd...ijkl" (config/mask-token "abcdefghijkl")))
  (is (= "abcd...mnop" (config/mask-token "abcdefghijklmnop"))))

(deftest invalid-config-test
  (fs/with-temp-dir [dir {}]
    (let [bad-edn (write-config (str dir "/bad-edn.edn") "{:url")
          unknown (write-config (str dir "/unknown.edn") "{:bogus 1}")
          wrong-limit (write-config (str dir "/wrong-limit.edn") "{:limit \"5\"}")
          wrong-zone (write-config (str dir "/wrong-zone.edn") "{:tz \"Not/AZone\"}")
          wrong-format (write-config (str dir "/wrong-format.edn") "{:format :json}")
          wrong-token (write-config (str dir "/wrong-token.edn") "{:token 42}")]
      (is (thrown-with-msg? Exception #"config file"
                            (config/resolve-settings {"QS_CONFIG" bad-edn} {})))
      (is (thrown-with-msg? Exception #"Unknown config key"
                            (config/resolve-settings {"QS_CONFIG" unknown} {})))
      (is (thrown-with-msg? Exception #":limit"
                            (config/resolve-settings {"QS_CONFIG" wrong-limit} {})))
      (is (thrown-with-msg? Exception #":tz"
                            (config/resolve-settings {"QS_CONFIG" wrong-zone} {})))
      (is (thrown-with-msg? Exception #":format"
                            (config/resolve-settings {"QS_CONFIG" wrong-format} {})))
      (is (thrown-with-msg? Exception #":token"
                            (config/resolve-settings {"QS_CONFIG" wrong-token} {}))))))

(deftest init-config-test
  (fs/with-temp-dir [dir {}]
    (let [config-path (str dir "/nested/config.edn")
          env {"QS_CONFIG" config-path}
          first-attempt (config/init-config! env false)
          original-content (slurp config-path)
          second-attempt (config/init-config! env false)]
      (testing "creates a valid template with mode 600"
        (is (true? (:ok first-attempt)))
        (is (fs/exists? config-path))
        (is (= "rw-------"
               (fs/posix->str (fs/posix-file-permissions config-path))))
        (is (= {} (edn/read-string original-content)))
        (is (str/includes? original-content ":token")))
      (testing "refuses to overwrite without --force"
        (is (false? (:ok second-attempt)))
        (is (= :exists (:reason second-attempt)))
        (is (= original-content (slurp config-path))))
      (testing "--force overwrites even an invalid existing file"
        (spit config-path "{:broken")
        (let [forced (config/init-config! env true)]
          (is (true? (:ok forced)))
          (is (true? (:updated? forced)))
          (is (= {} (edn/read-string (slurp config-path))))
          (is (= "rw-------"
                 (fs/posix->str (fs/posix-file-permissions config-path)))))))))
