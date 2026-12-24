(ns quicksilver.server.evt-ops-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [quicksilver.server.evt-ops :as evt-ops]
            [quicksilver.store.api :as store])
  (:import [java.io StringWriter]))

(def ^:private sha (str/join (repeat 64 "a")))
(def ^:private archive-data
  {:ok true
   :data {:path "/tmp/events.edn.zst" :count 3 :sha256 sha}
   :meta {:tx-id 7}})
(def ^:private verify-data
  {:ok true
   :data {:archive {:version 1 :format :quicksilver/evt-archive
                    :exported-at #inst "2026-12-24T00:00:00Z"
                    :filter {} :count 3 :events []}
          :sha256 sha}})
(def ^:private import-data
  {:ok true
   :data {:inserted 2 :skipped 1 :count 3 :sha256 sha}
   :meta {:tx-id 8}})
(def ^:private gc-report
  {:mode :dry-run :now #inst "2026-12-24T00:00:00Z" :scanned 4 :keep-count 1
   :protected-by-pin 1 :protected-by-ref 1 :archive-required 1
   :delete-ids [#uuid "019c4000-0000-7000-8000-000000000001"]
   :deleted 0 :items []})

(defn- invoke [args]
  (let [out (StringWriter.)
        err (StringWriter.)
        code (binding [*out* out *err* err] (evt-ops/run args))]
    {:code code :out (str out) :err (str err)}))

(defn- fake-db [expected-db f]
  (with-redefs [store/open-conn (fn [db]
                                  (is (= expected-db db))
                                  ::conn)
                store/close-conn (fn [conn] (is (= ::conn conn)))]
    (f)))

(deftest archive-and-verify-commands-test
  (testing "archive forwards filters, path, force, and db"
    (with-redefs [store/export-evt-archive! (fn [conn path options]
                                              (is (= ::conn conn))
                                              (is (= "/tmp/events.edn.zst" path))
                                              (is (= [:sim/run-finished :diag/sil-crash]
                                                     (:kinds options)))
                                              (is (= :sim (:kind-ns options)))
                                              (is (= (inst-ms #inst "2026-11-01T00:00:00Z")
                                                     (inst-ms (:from options))))
                                              (is (= (inst-ms #inst "2026-12-01T00:00:00Z")
                                                     (inst-ms (:to options))))
                                              (is (true? (:force? options)))
                                              archive-data)]
      (fake-db "local-db"
               (fn []
                 (is (= {:code 0
                         :out (str "Archive OK: path=/tmp/events.edn.zst count=3 sha256="
                                   sha "\n")
                         :err ""}
                        (invoke ["archive" "/tmp/events.edn.zst"
                                 "--db" "local-db"
                                 "--kind" "sim/run-finished"
                                 "--kind" "diag/sil-crash"
                                 "--kind-ns" "sim"
                                 "--from" "2026-11-01T00:00:00Z"
                                 "--to" "2026-12-01T00:00:00Z"
                                 "--force"]))))))
    (testing "verify never opens a database"
      (with-redefs [store/open-conn (fn [_] (throw (AssertionError. "verify opened the DB")))
                    store/verify-evt-archive! (fn [path options]
                                                (is (= "/tmp/events.edn.zst" path))
                                                (is (= {:require-checksum? true} options))
                                                verify-data)]
        (is (= {:code 0
                :out (str "Verify OK: count=3 sha256=" sha "\n")
                :err ""}
               (invoke ["verify" "/tmp/events.edn.zst" "--require-checksum"])))))
    (testing "store failures are one-line stderr failures"
      (with-redefs [store/verify-evt-archive! (constantly {:ok false
                                                           :error {:code :qs/invalid-input
                                                                   :message "SHA-256 checksum mismatch"}})]
        (is (= {:code 1 :out "" :err "Error: SHA-256 checksum mismatch\n"}
               (invoke ["verify" "/tmp/events.edn.zst"])))))))

(deftest import-and-gc-commands-test
  (testing "import opens the selected db and forwards checksum policy"
    (with-redefs [store/import-evt-archive! (fn [conn path options]
                                              (is (= ::conn conn))
                                              (is (= "/tmp/events.edn.zst" path))
                                              (is (= {:require-checksum? true} options))
                                              import-data)]
      (fake-db "import-db"
               (fn []
                 (is (= {:code 0
                         :out (str "Import OK: inserted=2 skipped=1 count=3 sha256=" sha "\n")
                         :err ""}
                        (invoke ["import" "/tmp/events.edn.zst"
                                 "--db" "import-db" "--require-checksum"]))))))
    (testing "gc defaults to preview and only apply changes flags"
      (with-redefs [store/run-evt-gc! (fn [conn options]
                                        (is (= ::conn conn))
                                        (is (= {:dry-run? true :allow-purge-archived? false}
                                               options))
                                        gc-report)]
        (fake-db "gc-db"
                 (fn []
                   (is (= {:code 0
                           :out (str "[DRY-RUN] scanned=4 keep=1 protected-pin=1 protected-ref=1 "
                                     "archive-required=1 delete=1 deleted=0\n")
                           :err ""}
                          (invoke ["gc" "--db" "gc-db"]))))))
      (with-redefs [store/run-evt-gc! (fn [_ options]
                                        (is (false? (:dry-run? options)))
                                        (is (true? (:allow-purge-archived? options)))
                                        (is (= (inst-ms #inst "2026-12-24T00:00:00Z")
                                               (inst-ms (:now options))))
                                        (assoc gc-report :mode :apply :deleted 2))]
        (fake-db "gc-db"
                 (fn []
                   (let [{:keys [code out]} (invoke ["gc" "--db" "gc-db" "--apply"
                                                     "--purge-archived"
                                                     "--as-of" "2026-12-24T00:00:00Z"])]
                     (is (zero? code))
                     (is (str/starts-with? out "[APPLY]"))
                     (is (str/includes? out "deleted=2")))))))))

(deftest evt-ops-usage-errors-test
  (with-redefs [store/open-conn (fn [_] (throw (AssertionError. "usage opened the DB")))
                store/verify-evt-archive! (fn [& _] (throw (AssertionError. "usage verified")))
                store/export-evt-archive! (fn [& _] (throw (AssertionError. "usage archived")))
                store/import-evt-archive! (fn [& _] (throw (AssertionError. "usage imported")))
                store/run-evt-gc! (fn [& _] (throw (AssertionError. "usage gc")))]
    (doseq [args [[] ["unknown"] ["archive"] ["archive" ""]
                  ["archive" "a" "--bogus"] ["archive" "a" "--kind" "bad"]
                  ["archive" "a" "--kind-ns"] ["archive" "a" "--from" "2026-12-24"]
                  ["verify"] ["verify" "a" "--db" "db"] ["verify" "a" "--require-checksum" "--require-checksum"]
                  ["import"] ["import" "a" "--force"] ["gc" "extra"] ["gc" "--apply" "--apply"]
                  ["gc" "--as-of" "2026-12-24"]]]
      (let [{:keys [code err]} (invoke args)]
        (is (= 2 code) (pr-str args))
        (is (str/includes? err "Usage:") (pr-str args))))))
