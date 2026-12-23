(ns quicksilver.server.backup-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [quicksilver.server.backup :as backup]
            [quicksilver.store.api :as store])
  (:import [java.io StringWriter]))

(defn- invoke [args]
  (let [out (StringWriter.)
        err (StringWriter.)
        code (binding [*out* out *err* err] (backup/run args))]
    {:code code :out (str out) :err (str err)}))

(def ^:private success
  {:ok true :data {:logs 2 :days 1 :sha256 (str/join (repeat 64 "a"))} :meta {:tx-id 2}})

(deftest backup-command-test
  (testing "the drill prints counts and forwards the checksum requirement"
    (with-redefs [store/drill-backup-edn! (fn [snapshot options]
                                            (is (= "a file.edn" snapshot))
                                            (is (= {:require-checksum? true} options))
                                            success)]
      (is (= {:code 0
              :out (str "Backup drill OK: logs=2 days=1 sha256=" (get-in success [:data :sha256]) "\n")
              :err ""}
             (invoke ["drill" "a file.edn" "--require-checksum"])))))
  (testing "restore also works without a mandatory sidecar"
    (with-redefs [store/restore-edn-to-empty-dir! (fn [snapshot target options]
                                                    (is (= ["snapshot.edn" "new store"] [snapshot target]))
                                                    (is (= {:require-checksum? false} options))
                                                    success)]
      (is (= {:code 0
              :out (str "Restore OK: logs=2 days=1 sha256=" (get-in success [:data :sha256]) "\n")
              :err ""}
             (invoke ["restore" "snapshot.edn" "new store"])))))
  (testing "validation failure prints the cause only to stderr and exits 1"
    (with-redefs [store/drill-backup-edn! (constantly {:ok false
                                                       :error {:code :qs/invalid-input
                                                               :message "SHA-256 checksum mismatch"
                                                               :details {}}})]
      (is (= {:code 1 :out "" :err "Error: SHA-256 checksum mismatch\n"}
             (invoke ["drill" "snapshot.edn"]))))))

(deftest invalid-usage-test
  (let [unexpected (fn [& _] (throw (AssertionError. "should not invoke the store")))]
    (with-redefs [store/drill-backup-edn! unexpected
                  store/restore-edn-to-empty-dir! unexpected]
      (doseq [args [[] ["unknown"] ["drill"] ["drill" ""] ["restore" "a.edn"]
                    ["drill" "a.edn" "--bogus"] ["restore" "a.edn" "db" "--force"]
                    ["drill" "--require-checksum" "--require-checksum" "a.edn"]]]
        (let [{:keys [code out err]} (invoke args)]
          (is (= 2 code) (pr-str args))
          (is (= "" out))
          (is (str/includes? err "Usage:")))))))
