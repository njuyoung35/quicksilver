(ns quicksilver.cli.spool-test
  (:require [babashka.fs :as fs]
            [clojure.test :refer [deftest is testing]]
            [quicksilver.cli.spool :as spool]))

(defn- sample [index]
  {:log/id (java.util.UUID/randomUUID)
   :log/at #inst "2026-12-24T00:30:00Z"
   :log/tz "Asia/Seoul"
   :log/kind :entry
   :log/body (str "offline " index)
   :log/tags #{:offline}
   :log/props {:source :spool}})

(defn- spool-env [path]
  {"QS_SPOOL_FILE" path})

(deftest spool-path-test
  (let [dir "/tmp/qs-spool-path-test"]
    (testing "QS_SPOOL_FILE wins"
      (is (= (str dir "/custom.ednl")
             (spool/spool-path {"QS_SPOOL_FILE" (str dir "/custom.ednl")
                                "XDG_STATE_HOME" (str dir "/state")
                                "HOME" (str dir "/home")}))))
    (testing "XDG_STATE_HOME is the next choice"
      (is (= (str dir "/state/quicksilver/spool.ednl")
             (spool/spool-path {"XDG_STATE_HOME" (str dir "/state")
                                "HOME" (str dir "/home")}))))
    (testing "HOME state directory is the fallback"
      (is (= (str dir "/home/.local/state/quicksilver/spool.ednl")
             (spool/spool-path {"HOME" (str dir "/home")}))))))

(deftest private-append-load-and-rewrite-test
  (fs/with-temp-dir [dir {}]
    (let [path (str dir "/nested/spool.ednl")
          env (spool-env path)
          first-entry (sample 1)
          second-entry (sample 2)]
      (testing "a missing spool is empty and is not created by reads"
        (is (= {:ok true :path path :exists? false :entries []} (spool/read-spool env)))
        (is (= {:ok true :path path :pending 0} (spool/status env)))
        (is (not (fs/exists? path))))
      (testing "append creates mode 600 lines and preserves EDN types"
        (is (:ok (spool/append! env first-entry)))
        (is (:ok (spool/append! env second-entry)))
        (is (= "rw-------"
               (fs/posix->str (fs/posix-file-permissions path))))
        (let [loaded (spool/read-spool env)]
          (is (true? (:exists? loaded)))
          (is (= [first-entry second-entry] (:entries loaded)))
          (is (= 2 (:pending (spool/status env))))))
      (testing "rewrite is atomic with the same mode and empty clears the file"
        (is (= {:ok true :path path :pending 1}
               (spool/rewrite! env [second-entry])))
        (is (= [second-entry] (:entries (spool/read-spool env))))
        (is (= "rw-------"
               (fs/posix->str (fs/posix-file-permissions path))))
        (is (= {:ok true :path path :pending 0} (spool/rewrite! env [])))
        (is (not (fs/exists? path)))
        (is (zero? (:pending (spool/status env))))))))

(deftest malformed-spool-fails-closed
  (fs/with-temp-dir [dir {}]
    (let [path (str dir "/spool.ednl")
          env (spool-env path)]
      (testing "invalid EDN and a second EDN form on one line are reported by line"
        (spit path "{:log/body \"ok\"}\n{:log/body\n")
        (let [before (slurp path)
              loaded (spool/read-spool env)
              appended (spool/append! env (sample 1))]
          (is (false? (:ok loaded)))
          (is (= 2 (:line loaded)))
          (is (false? (:ok appended)))
          (is (= before (slurp path))))
        (is (false? (:ok (spool/parse-content "{:log/body \"a\"} {:log/body \"b\"}"))))
        (is (false? (:ok (spool/parse-content "{:log/body \"a\" :log/id \"not-a-uuid\"}"))))
        (is (false? (:ok (spool/parse-content "{:log/id #uuid \"019b9d3f-5b4c-7c43-9a29-3c5a1e0e2f11\"}"))))))))
