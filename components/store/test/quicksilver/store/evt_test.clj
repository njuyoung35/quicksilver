(ns quicksilver.store.evt-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [datalevin.core :as d]
            [malli.instrument :as mi]
            [quicksilver.store.api :as store]
            [quicksilver.store.evt :as evt-store])
  (:import [java.nio.file Files LinkOption Path]
           [java.nio.file.attribute FileAttribute PosixFilePermissions]
           [java.security MessageDigest]
           [java.util HexFormat]))

(use-fixtures :once
  (fn [run-tests]
    (let [options {:filters [(mi/-filter-ns 'quicksilver.store.api)
                             (mi/-filter-ns 'quicksilver.evt.api)]}]
      (try
        (mi/instrument! options)
        (run-tests)
        (finally (mi/unstrument! options))))))

(def ^:private now #inst "2026-12-24T00:00:00Z")
(def ^:private old #inst "2026-11-01T00:00:00Z")
(def ^:private fresh #inst "2026-12-20T00:00:00Z")
(def ^:private ancient #inst "2020-01-01T00:00:00Z")
(def ^:private ingest-old #inst "2026-01-01T00:00:00Z")

(def ^:private id1 #uuid "019b0000-0000-7000-8000-000000000001")
(def ^:private id2 #uuid "019b0000-0000-7000-8000-000000000002")
(def ^:private id3 #uuid "019b0000-0000-7000-8000-000000000003")
(def ^:private id4 #uuid "019b0000-0000-7000-8000-000000000004")
(def ^:private id5 #uuid "019b0000-0000-7000-8000-000000000005")
(def ^:private id6 #uuid "019b0000-0000-7000-8000-000000000006")
(def ^:private id7 #uuid "019b0000-0000-7000-8000-000000000007")
(def ^:private id8 #uuid "019b0000-0000-7000-8000-000000000008")
(def ^:private id9 #uuid "019b0000-0000-7000-8000-000000000009")
(def ^:private id10 #uuid "019b0000-0000-7000-8000-000000000010")
(def ^:private id11 #uuid "019b0000-0000-7000-8000-000000000011")
(def ^:private anchor-a #uuid "019b0000-0000-7000-8000-0000000000a1")
(def ^:private anchor-b #uuid "019b0000-0000-7000-8000-0000000000b1")
(def ^:private run-id #uuid "019b0000-0000-7000-8000-0000000000c1")

(defn- with-temp-dir [f]
  (let [dir (Files/createTempDirectory "qs-evt-store-test-" (make-array FileAttribute 0))]
    (try
      (f dir)
      (finally
        (doseq [file (reverse (file-seq (java.io.File. (str dir))))]
          (java.io.File/.delete file))))))

(defn- with-db [f]
  (with-temp-dir
    (fn [dir]
      (let [conn (store/open-conn (str (Path/.resolve dir "db")))]
        (try (f conn) (finally (store/close-conn conn)))))))

(defn- event-input [kind at source summary fields]
  (merge {:evt/kind kind
          :evt/at at
          :evt/source source
          :evt/summary summary}
         fields))

(defn- append! [conn id kind at & [fields]]
  (let [result (store/append-evt! conn
                                  (event-input kind at "tests" (name kind)
                                               (assoc fields :evt/id id))
                                  {:now now})]
    (is (:ok result) (pr-str result))
    result))

(defn- event-ids [events]
  (mapv :evt/id events))

(defn- posix-mode [path]
  (PosixFilePermissions/toString
   (Files/getPosixFilePermissions path (make-array LinkOption 0))))

(defn- file-sha256 [^Path path]
  (HexFormat/.formatHex
   (HexFormat/of)
   (MessageDigest/.digest (MessageDigest/getInstance "SHA-256")
                          (Files/readAllBytes path))))

(deftest dedupe-key-is-deterministic-and-idempotent
  (with-db
    (fn [conn]
      (let [input (event-input :diag/sil-crash old "tests" "same crash"
                               {:evt/dedupe-key "crash-1"})
            first-result (store/append-evt! conn input {:now now})
            id (get-in first-result [:data :events 0 :evt/id])
            second-result (store/append-evt! conn input {:now now})]
        (is (:ok first-result))
        (is (uuid? id))
        (is (= 1 (get-in first-result [:data :inserted])))
        (is (zero? (get-in first-result [:data :skipped])))
        (is (not (contains? (get-in first-result [:data :events 0]) :evt/dedupe-key)))
        (is (zero? (get-in second-result [:data :inserted])))
        (is (= 1 (get-in second-result [:data :skipped])))
        (is (= [id] (event-ids (store/query-evts conn))))
        (is (= "same crash" (:evt/summary (store/get-evt conn id))))))))

(deftest append-batch-query-filters-and-pinning
  (with-db
    (fn [conn]
      (is (:ok (store/append-evt! conn (event-input :diag/a old "s1" "a"
                                                    {:evt/id id1 :evt/refs #{id2} :evt/run run-id}))))
      (is (:ok (store/append-evt! conn (event-input :diag/b fresh "s2" "b"
                                                    {:evt/id id2 :evt/pinned? true}))))
      (is (:ok (store/append-evt! conn (event-input :ops/c old "s1" "c" {:evt/id id3}))))
      (is (:ok (store/append-evt! conn (event-input :sim/d fresh "s3" "d" {:evt/id id4}))))
      (testing "single lookup and full sorted query"
        (is (= id1 (:evt/id (store/get-evt conn id1))))
        (is (nil? (store/get-evt conn (random-uuid))))
        (is (= [id1 id3 id2 id4] (event-ids (store/query-evts conn)))))
      (testing "filters combine as AND"
        (is (= [id1 id2] (event-ids (store/query-evts conn {:kind-ns :diag}))))
        (is (= [id3] (event-ids (store/query-evts conn {:kind :ops/c}))))
        (is (= [id1 id3] (event-ids (store/query-evts conn {:source "s1"}))))
        (is (= [id1] (event-ids (store/query-evts conn {:ref id2}))))
        (is (= [id1] (event-ids (store/query-evts conn {:run run-id}))))
        (is (= [id2] (event-ids (store/query-evts conn {:pinned? true}))))
        (is (= [id1 id3 id4] (event-ids (store/query-evts conn {:pinned? false}))))
        (is (= [id2 id4] (event-ids (store/query-evts conn {:from fresh}))))
        (is (= [id1 id3 id2 id4] (event-ids (store/query-evts conn {:to fresh}))))
        (is (= [id1 id3] (event-ids (store/query-evts conn {:from old :to old}))))
        (is (= [id1 id3] (event-ids (store/query-evts conn {:limit 2})))))
      (testing "pin promotion and release"
        (is (true? (get-in (store/set-evt-pinned! conn id3 true) [:data :evt/pinned?])))
        (is (= [id3 id2] (event-ids (store/query-evts conn {:pinned? true}))))
        (is (false? (get-in (store/set-evt-pinned! conn id3 false) [:data :evt/pinned?])))
        (is (= [id1 id3 id4] (event-ids (store/query-evts conn {:pinned? false}))))
        (is (= :qs/not-found (get-in (store/set-evt-pinned! conn (random-uuid) true)
                                     [:error :code])))))))

(deftest gc-preview-is-safe-and-primary-reference-scan-protects-expired-events
  (with-db
    (fn [conn]
      (append! conn id1 :diag/expired old)
      (append! conn id2 :diag/pinned old {:evt/pinned? true})
      (append! conn id3 :diag/body old)
      (append! conn id4 :diag/anchor old)
      (append! conn id5 :diag/day old)
      (append! conn id6 :diag/ttt old)
      (append! conn id7 :ops/expired ancient)
      (append! conn id8 :diag/fresh fresh)
      (append! conn id9 :sim/forever ancient)
      (append! conn id10 :ingest/expired ingest-old)
      (append! conn id11 :diag/log-props old)
      (is (:ok (store/append-log! conn {:log/at now :log/tz "Asia/Seoul"
                                        :log/body (str "body " id3)
                                        :log/props {:event (str id11)}}
                                  {:now now})))
      (is (:ok (store/create-anchor! conn {:anchor/id anchor-a
                                           :anchor/props {:nested [id4]}} {:now now})))
      (is (:ok (store/create-anchor! conn {:anchor/id anchor-b} {:now now})))
      (is (:ok (store/set-ttt! conn anchor-b {:state :active :rule :rule/effort
                                              :props {:refs #{id6}}}
                               {:now now})))
      (d/transact! conn [{:day/key "2026-12-01" :day/updated-at now
                          :day/tz "Asia/Seoul" :day/props {:event (str id5)}}])
      (let [before (store/tx-id conn)
            preview (store/run-evt-gc! conn {:now now})]
        (is (= :dry-run (:mode preview)) (pr-str preview))
        (is (zero? (:deleted preview)))
        (is (= before (store/tx-id conn)))
        (is (= 11 (:scanned preview)))
        (is (= 2 (:keep-count preview)))
        (is (= 1 (:protected-by-pin preview)))
        (is (= 5 (:protected-by-ref preview)))
        (is (= 1 (:archive-required preview)))
        (is (= #{id1 id10} (set (:delete-ids preview))))
        (is (= 11 (count (store/query-evts conn))))
        (let [applied (store/run-evt-gc! conn {:now now :dry-run? false})]
          (is (= :apply (:mode applied)))
          (is (= 2 (:deleted applied)))
          (is (nil? (store/get-evt conn id1)))
          (is (nil? (store/get-evt conn id10)))
          (is (some? (store/get-evt conn id2)))
          (is (some? (store/get-evt conn id3)))
          (is (some? (store/get-evt conn id4)))
          (is (some? (store/get-evt conn id5)))
          (is (some? (store/get-evt conn id6)))
          (is (some? (store/get-evt conn id7)))
          (is (some? (store/get-evt conn id8)))
          (is (some? (store/get-evt conn id9)))
          (is (some? (store/get-evt conn id11))))
        (let [purged (store/run-evt-gc! conn {:now now :dry-run? false
                                              :allow-purge-archived? true})]
          (is (= 1 (:deleted purged)))
          (is (nil? (store/get-evt conn id7)))
          (is (= #{id2 id3 id4 id5 id6 id8 id9 id11}
                 (set (event-ids (store/query-evts conn))))))))))

(defn- tamper-copy! [source-archive source-sidecar dir]
  (let [tampered (Path/.resolve dir "events.edn.zst")
        sidecar (Path/.resolve dir "events.edn.zst.sha256")]
    (Files/createDirectory dir (make-array FileAttribute 0))
    (Files/copy source-archive tampered (make-array java.nio.file.CopyOption 0))
    (Files/copy source-sidecar sidecar (make-array java.nio.file.CopyOption 0))
    (let [payload (Files/readAllBytes tampered)
          index (dec (alength payload))]
      (aset-byte payload index (unchecked-byte (bit-xor (aget payload index) 1)))
      (Files/write tampered payload (make-array java.nio.file.OpenOption 0)))
    tampered))

(deftest evt-archive-export-checksum-mode-filter-and-tamper-test
  (with-temp-dir
    (fn [^Path root]
      (let [conn (store/open-conn (Path/.resolve root "source"))]
        (try
          (append! conn id1 :diag/old old)
          (append! conn id2 :ops/old old)
          (append! conn id3 :sim/run ancient)
          (let [archive (Path/.resolve root "events.edn.zst")
                sidecar (Path/.resolve root "events.edn.zst.sha256")
                exported (store/export-evt-archive! conn archive {:now now})
                verified (store/verify-evt-archive! archive {:require-checksum? true})
                events (:events (get-in verified [:data :archive]))
                hex (file-sha256 archive)]
            (is (:ok exported))
            (is (= 3 (get-in exported [:data :count])))
            (is (= hex (get-in exported [:data :sha256])))
            (is (= "rw-------" (posix-mode archive)))
            (is (= "rw-------" (posix-mode sidecar)))
            (is (= (str hex "  events.edn.zst\n") (slurp (str sidecar) :encoding "UTF-8")))
            (is (= 3 (:count (get-in verified [:data :archive]))))
            (is (= [id3 id1 id2] (event-ids events)))
            (is (= :sim/run (:evt/kind (first events))))
            (is (= :diag/old (:evt/kind (second events))))
            (is (not (str/starts-with? (String. (Files/readAllBytes archive)
                                                java.nio.charset.StandardCharsets/UTF_8)
                                       "{:version")))
            (is (= :qs/invalid-input
                   (get-in (store/export-evt-archive! conn archive {:now now})
                           [:error :code])))
            (is (:ok (store/export-evt-archive! conn archive {:now now :force? true})))
            (let [only-diag (Path/.resolve root "diag.edn.zst")]
              (is (:ok (store/export-evt-archive! conn only-diag
                                                  {:now now :kinds #{:diag/old}})))
              (is (= [id1] (event-ids (:events (get-in (store/verify-evt-archive! only-diag)
                                                       [:data :archive]))))))
            (let [tampered (tamper-copy! archive sidecar (Path/.resolve root "tampered"))]
              (is (= :qs/invalid-input
                     (get-in (store/verify-evt-archive! tampered) [:error :code]))))
            (let [no-sidecar-dir (Path/.resolve root "no-sidecar")
                  no-sidecar (Path/.resolve no-sidecar-dir "events.edn.zst")]
              (Files/createDirectory no-sidecar-dir (make-array FileAttribute 0))
              (Files/copy archive no-sidecar (make-array java.nio.file.CopyOption 0))
              (is (= :qs/invalid-input
                     (get-in (store/verify-evt-archive! no-sidecar {:require-checksum? true})
                             [:error :code])))
              (is (:ok (store/verify-evt-archive! no-sidecar)))))
          (finally (store/close-conn conn)))))))

(deftest evt-archive-import-is-idempotent
  (with-temp-dir
    (fn [^Path root]
      (let [archive (Path/.resolve root "events.edn.zst")
            source (store/open-conn (Path/.resolve root "source"))
            source-events (atom nil)]
        (try
          (append! source id1 :diag/old old)
          (append! source id2 :ops/old old)
          (append! source id3 :sim/run ancient)
          (is (:ok (store/export-evt-archive! source archive {:now now})))
          (reset! source-events (store/query-evts source))
          (finally (store/close-conn source)))
        (let [target (store/open-conn (Path/.resolve root "target"))]
          (try
            (is (empty? (store/query-evts target)))
            (let [first-import (store/import-evt-archive! target archive)]
              (is (:ok first-import))
              (is (= {:inserted 3 :skipped 0 :count 3 :sha256 (file-sha256 archive)}
                     (:data first-import)))
              (is (= @source-events (store/query-evts target)))
              (let [second-import (store/import-evt-archive! target archive)]
                (is (= {:inserted 0 :skipped 3 :count 3 :sha256 (file-sha256 archive)}
                       (:data second-import)))))
            (finally (store/close-conn target))))))))

(deftest tampered-evt-archive-is-rejected-before-a-write
  (with-temp-dir
    (fn [^Path root]
      (let [archive (Path/.resolve root "events.edn.zst")
            source (store/open-conn (Path/.resolve root "source"))]
        (try
          (append! source id1 :diag/old old)
          (is (:ok (store/export-evt-archive! source archive {:now now})))
          (finally (store/close-conn source)))
        (let [tampered (tamper-copy! archive
                                     (Path/.resolve root "events.edn.zst.sha256")
                                     (Path/.resolve root "tampered"))
              target (store/open-conn (Path/.resolve root "target"))]
          (try
            (let [before (store/tx-id target)
                  failed (store/import-evt-archive! target tampered)]
              (is (= :qs/invalid-input (get-in failed [:error :code])))
              (is (= before (store/tx-id target)))
              (is (empty? (store/query-evts target))))
            (finally (store/close-conn target))))))))

(deftest nothing-expired-does-not-touch-primary-scan
  (with-db
    (fn [conn]
      (append! conn id1 :diag/fresh fresh)
      (let [before (store/tx-id conn)]
        (with-redefs [evt-store/primary-reference-ids
                      (fn [_] (throw (ex-info "Primary scan must not run" {})))]
          (let [report (store/run-evt-gc! conn {:now now})]
            (is (= {:mode :dry-run :deleted 0 :scanned 1 :keep-count 1
                    :protected-by-pin 0 :protected-by-ref 0
                    :archive-required 0 :delete-ids []}
                   (select-keys report [:mode :deleted :scanned :keep-count
                                        :protected-by-pin :protected-by-ref
                                        :archive-required :delete-ids])))))
        (is (= before (store/tx-id conn)))))))
