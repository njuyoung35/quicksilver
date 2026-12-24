(ns quicksilver.store.backup-test
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [datalevin.core :as d]
            [malli.core :as m]
            [malli.instrument :as mi]
            [quicksilver.store.api :as store]
            [quicksilver.store.db :as db])
  (:import [java.nio.file FileVisitOption Files LinkOption Path]
           [java.nio.file.attribute FileAttribute]
           [java.security MessageDigest]
           [java.util.stream Stream]))

(use-fixtures :once
  (fn [run-tests]
    (let [options {:filters [(mi/-filter-ns 'quicksilver.store.api)]}]
      (try
        (mi/instrument! options)
        (run-tests)
        (finally
          (mi/unstrument! options))))))

(def ^:private empty-attrs (make-array FileAttribute 0))
(def ^:private no-follow-links (into-array LinkOption [LinkOption/NOFOLLOW_LINKS]))
(def ^:private valid-snapshot? (m/validator store/snapshot-schema))

(defn- with-temp-dir [f]
  (let [dir (Files/createTempDirectory "quicksilver-store-backup-test-" empty-attrs)]
    (try
      (f dir)
      (finally
        (with-open [paths (Files/walk dir (make-array FileVisitOption 0))]
          (doseq [path (reverse (iterator-seq (Stream/.iterator paths)))]
            (Files/delete path)))))))

(defn- with-conn [path f]
  (let [conn (store/open-conn path)]
    (try
      (f conn)
      (finally (store/close-conn conn)))))

(defn- write-text! [path text]
  (spit (str path) text :encoding "UTF-8"))

(defn- read-text [path]
  (slurp (str path) :encoding "UTF-8"))

(defn- sha256 [^Path path]
  (let [digest (MessageDigest/.digest (MessageDigest/getInstance "SHA-256") (Files/readAllBytes path))]
    (str/join (map #(format "%02x" (bit-and 0xff %)) digest))))

(defn- checksum-path ^Path [^Path path]
  (Path/.resolveSibling path (str (Path/.getFileName path) ".sha256")))

(defn- write-checksum! [^Path path]
  (let [hex (sha256 path)]
    (write-text! (checksum-path path) (str hex "  " (Path/.getFileName path) "\n"))
    hex))

(def ^:private empty-snapshot
  {:version 1 :exported-at #inst "2026-12-23T00:00:00Z" :logs [] :days []})

(def ^:private uuid-1 #uuid "0193b6f0-0000-7000-8000-000000000001")
(def ^:private uuid-2 #uuid "0193b6f0-0000-7000-8000-000000000002")
(def ^:private uuid-3 #uuid "0193b6f0-0000-7000-8000-000000000003")
(def ^:private uuid-4 #uuid "0193b6f0-0000-7000-8000-000000000004")
(def ^:private late-sys-at #inst "2026-12-23T12:00:00.123Z")
(def ^:private focused-day
  {:day/key "2026-12-19"
   :day/focus "백업 검증"
   :day/tz "Europe/Berlin"
   :day/updated-at #inst "2026-12-20T03:40:00Z"})
(def ^:private unfocused-day
  {:day/key "2026-12-20"
   :day/tz "Asia/Seoul"
   :day/updated-at #inst "2026-12-21T04:00:00Z"})

(defn- append! [conn id at sys-at body]
  (is (:ok (store/append-log! conn (merge {:log/id id :log/at at} body) {:now sys-at}))))

(defn- seed-ledger! [conn]
  (let [at #inst "2026-12-19T21:15:00Z"]
    (append! conn uuid-3 at late-sys-at {:log/body "타임스탬프 동률"})
    (append! conn uuid-1 at late-sys-at {:log/body "집중 체크포인트"
                                         :log/kind :checkpoint
                                         :log/tz "Europe/Berlin"
                                         :log/tags #{:focus :journal}
                                         :log/props {:rating 5 :marks [:work #{:keep}]}})
    (append! conn uuid-2 at #inst "2026-12-23T10:00:00Z" {:log/body "먼저 적재"})
    (append! conn uuid-4 #inst "2024-05-01T13:05:00Z" late-sys-at {:log/body "소급 기록"}))
  (doseq [day [unfocused-day focused-day]]
    (is (:ok (store/set-day-focus! conn (assoc day :now (:day/updated-at day)))))))

(deftest snapshot-order-and-exact-round-trip
  (with-temp-dir
    (fn [^Path root]
      (with-conn (Path/.resolve root "source")
        (fn [conn]
          (seed-ledger! conn)
          (let [{snapshot :data snapshot-meta :meta :keys [ok]} (store/export-snapshot-result conn)
                in-path (Path/.resolve root "daily backup snapshot.edn")
                target (Files/createDirectory (Path/.resolve root "restore") empty-attrs)
                written (store/export-all->edn! conn in-path)
                from-file (edn/read-string (read-text in-path))]
            (is ok)
            (is (= {:tx-id (store/tx-id conn)} snapshot-meta (:meta written)))
            (is (= {:version 1} (select-keys snapshot [:version])))
            (is (= [uuid-4 uuid-2 uuid-1 uuid-3] (mapv :log/id (:logs snapshot))))
            (is (= [focused-day unfocused-day] (:days snapshot)))
            (is (store/snapshots-equivalent? snapshot (store/export-snapshot (d/db conn))))
            (is (store/snapshots-equivalent? snapshot from-file))
            (is (valid-snapshot? (assoc snapshot :future-ledger {:key "value"})))
            (testing "equivalence ignores only the export timestamp"
              (is (store/snapshots-equivalent? snapshot (assoc snapshot :exported-at #inst "2026-01-01")))
              (doseq [different [(update snapshot :logs (comp vec reverse))
                                 (update snapshot :days (comp vec reverse))
                                 (assoc-in snapshot [:logs 0 :log/sys-at] #inst "2026-01-01")
                                 (assoc-in snapshot [:days 0 :day/focus] "다른 집중")
                                 (assoc snapshot :future-ledger {})]]
                (is (not (store/snapshots-equivalent? snapshot different)))))
            ;; Comments and CRLF bytes count toward the checksum, not the EDN value.
            (write-text! in-path (str (read-text in-path) "; trailing comment\r\n"))
            (let [hex (write-checksum! in-path)
                  expected {:logs 4 :days 2 :sha256 hex}
                  restored (store/restore-edn-to-empty-dir! in-path target {:require-checksum? true})
                  drilled (store/drill-backup-edn! in-path {:require-checksum? true})]
              (is (:ok restored))
              (is (:ok drilled))
              (is (= expected (:data restored) (:data drilled)))
              (with-conn target
                (fn [restored-conn]
                  (let [round-trip (store/export-snapshot restored-conn)
                        retroactive (first (:logs round-trip))]
                    (is (= {:tx-id (store/tx-id restored-conn)} (:meta restored)))
                    (is (store/snapshots-equivalent? snapshot round-trip))
                    (is (= late-sys-at (:log/sys-at retroactive)))
                    (is (= "2024-05-01" (:log/day retroactive)))
                    (is (= [focused-day unfocused-day] (:days round-trip)))))))))))))

(deftest snapshot-pins-logs-days-and-tx-through-concurrent-commits
  (with-temp-dir
    (fn [^Path root]
      (with-conn (Path/.resolve root "source")
        (fn [conn]
          (seed-ledger! conn)
          (let [before (store/export-snapshot-result conn)
                stale-db (d/db conn)
                read-logs db/all-logs
                logs-read (promise)
                release (promise)]
            (with-redefs [db/all-logs (fn [view]
                                        (let [logs (read-logs view)]
                                          (deliver logs-read true)
                                          (when (= ::timeout (deref release 10000 ::timeout))
                                            (throw (ex-info "Timed out waiting for test commits" {})))
                                          logs))]
              (let [snapshot (future (store/export-snapshot-result conn))]
                (try
                  (is (true? (deref logs-read 10000 ::timeout)))
                  (append! conn (random-uuid) late-sys-at late-sys-at {:log/body "after snapshot read began"})
                  (is (:ok (store/set-day-focus! conn {:day/key "2026-12-19" :day/focus "새 집중"})))
                  (let [created (store/create-anchor! conn {:desigs [{:desig/scheme :code :desig/value "QS-NEW"}]})]
                    (is (:ok created))
                    (is (:ok (store/set-ttt! conn (get-in created [:data :anchor/id])
                                             {:state :inbox :rule :rule/effort} {:now late-sys-at}))))
                  ;; Warm the newer day and anchor state before the pinned reader continues.
                  (is (= 1 (count (store/list-anchors conn))))
                  (is (= "새 집중" (:day/focus (first (db/all-days conn)))))
                  (finally (deliver release true)))
                (let [captured (deref snapshot 10000 ::timeout)]
                  (is (= (:meta before) (:meta captured)))
                  (is (store/snapshots-equivalent? (:data before) (:data captured))))))
            (let [after (store/export-snapshot-result stale-db)]
              (is (< (get-in before [:meta :tx-id]) (get-in after [:meta :tx-id])))
              (is (= {:tx-id (store/tx-id conn)} (:meta after)))
              (is (= 5 (count (get-in after [:data :logs]))))
              (is (= :active (get-in after [:data :anchors 0 :anchor/status])))
              (is (= "QS-NEW" (get-in after [:data :desigs 0 :desig/norm])))
              (is (= :inbox (get-in after [:data :ttts 0 :ttt/state])))
              (is (= "새 집중" (get-in after [:data :days 0 :day/focus]))))))))))

(deftest initially-unsafe-targets-never-open-datalevin
  (with-temp-dir
    (fn [^Path root]
      (let [in-path (Path/.resolve root "backup.edn")
            nonempty (Files/createDirectory (Path/.resolve root "nonempty") empty-attrs)
            empty-dir (Files/createDirectory (Path/.resolve root "empty") empty-attrs)
            existing-file (Path/.resolve root "file")
            sentinel (Path/.resolve nonempty ".keep")
            symlink (Files/createSymbolicLink (Path/.resolve root "symlink") empty-dir empty-attrs)
            dangling (Files/createSymbolicLink (Path/.resolve root "dangling") (Path/.resolve root "missing") empty-attrs)]
        (write-text! in-path (pr-str empty-snapshot))
        (write-text! existing-file "not a directory")
        (write-text! sentinel "do not clobber")
        (with-redefs [db/open-conn (fn [_] (throw (AssertionError. "Unsafe target opened a DB")))]
          (doseq [target [nonempty existing-file symlink dangling]]
            (is (= :qs/invalid-input (get-in (store/restore-edn-to-empty-dir! in-path target) [:error :code])))))
        (is (= "do not clobber" (read-text sentinel)))
        (is (= "not a directory" (read-text existing-file)))
        (is (Files/isSymbolicLink symlink))
        (is (Files/isSymbolicLink dangling))
        (with-open [entries (Files/list empty-dir)]
          (is (zero? (Stream/.count entries))))))))

(deftest checksum-and-invalid-snapshot-fail-before-db-open
  (with-temp-dir
    (fn [^Path root]
      (let [in-path (Path/.resolve root "backup.edn")
            sidecar (checksum-path in-path)
            target (Path/.resolve root "never-created")]
        (write-text! in-path (pr-str empty-snapshot))
        (with-redefs [db/open-conn (fn [_] (throw (AssertionError. "Unverified input opened a DB")))]
          (testing "required but absent sidecar"
            (is (re-find #"Missing required" (get-in (store/drill-backup-edn! in-path {:require-checksum? true}) [:error :message])))
            (is (re-find #"Missing required" (get-in (store/restore-edn-to-empty-dir! in-path target {:require-checksum? true})
                                                     [:error :message]))))
          (let [hex (sha256 in-path)]
            (doseq [record ["malformed"
                            (str hex "  another.edn\n")
                            (str hex "  backup.edn\n" hex "  backup.edn\n")
                            (str (str/join (repeat 64 "0")) "  backup.edn\n")]]
              (write-text! sidecar record)
              (is (false? (:ok (store/restore-edn-to-empty-dir! in-path target))))))
          (testing "changing even one whitespace byte invalidates a present checksum"
            (write-checksum! in-path)
            (write-text! in-path (str (read-text in-path) " "))
            (is (re-find #"checksum mismatch" (get-in (store/drill-backup-edn! in-path) [:error :message]))))
          (testing "even a correct checksum is not enough for an invalid EDN document"
            (doseq [text [(str (pr-str empty-snapshot) " {}") (pr-str (assoc empty-snapshot :version 2))]]
              (write-text! in-path text)
              (write-checksum! in-path)
              (is (false? (:ok (store/restore-edn-to-empty-dir! in-path target))))))
          (testing "a dangling sidecar cannot fall back to unchecked restore"
            (Files/delete sidecar)
            (Files/createSymbolicLink sidecar (Path/.resolve root "missing") empty-attrs)
            (is (false? (:ok (store/restore-edn-to-empty-dir! in-path target))))))
        (is (not (Files/exists target no-follow-links)))
        (testing "a genuinely absent optional sidecar permits restore to a new directory"
          (Files/delete sidecar)
          (write-text! in-path (pr-str empty-snapshot))
          (let [restored (store/restore-edn-to-empty-dir! in-path target)]
            (is (:ok restored))
            (is (= {:logs 0 :days 0 :sha256 (sha256 in-path)} (:data restored)))))))))

(deftest restore-does-not-clobber-a-target-populated-during-import
  (with-temp-dir
    (fn [^Path root]
      (let [in-path (Path/.resolve root "backup.edn")
            target (Files/createDirectory (Path/.resolve root "becomes-nonempty") empty-attrs)
            sentinel (Path/.resolve target "racer")
            open-db db/open-conn
            close-db db/close-conn
            opened (atom [])]
        (write-text! in-path (pr-str empty-snapshot))
        (with-redefs [db/open-conn (fn [path]
                                     (swap! opened conj path)
                                     (open-db path))
                      db/close-conn (fn [conn]
                                      (close-db conn)
                                      (write-text! sentinel "racer's file"))]
          (is (false? (:ok (store/restore-edn-to-empty-dir! in-path target)))))
        (is (= "racer's file" (read-text sentinel)))
        (is (= 1 (count @opened)))
        (is (every? #(not= target %) @opened))
        (is (not-any? #(Files/exists % no-follow-links) @opened))))))

(deftest drill-reuses-verified-bytes-and-removes-its-temporary-db
  (with-temp-dir
    (fn [^Path root]
      (let [in-path (Path/.resolve root "backup.edn")
            open-db db/open-conn
            opened (atom [])]
        (write-text! in-path (pr-str empty-snapshot))
        (let [hex (write-checksum! in-path)]
          (with-redefs [db/open-conn (fn [path]
                                       (swap! opened conj path)
                                       (write-text! in-path (pr-str (assoc empty-snapshot :version 2)))
                                       (open-db path))]
            (let [result (store/drill-backup-edn! in-path)]
              (is (:ok result))
              (is (= {:logs 0 :days 0 :sha256 hex} (:data result))))))
        (is (= 2 (count @opened)) "staging and verification DB opens")
        (is (not-any? (fn [^Path path] (Files/exists (Path/.getParent path) no-follow-links)) @opened))
        (testing "the same cleanup runs when re-export differs from the verified snapshot"
          (reset! opened [])
          (write-text! in-path (pr-str (assoc empty-snapshot :future-ledger [:unknown])))
          (write-checksum! in-path)
          (with-redefs [db/open-conn (fn [path]
                                       (swap! opened conj path)
                                       (open-db path))]
            (let [result (store/drill-backup-edn! in-path)]
              (is (false? (:ok result)))
              (is (str/includes? (get-in result [:error :message]) "not equivalent"))))
          (is (= 2 (count @opened)))
          (is (not-any? (fn [^Path path] (Files/exists (Path/.getParent path) no-follow-links)) @opened)))))))

(def ^:private source-anchor #uuid "019b0000-0000-7000-8000-000000000021")
(def ^:private target-anchor #uuid "019b0000-0000-7000-8000-000000000022")
(def ^:private retired-handle #uuid "019b0000-0000-7000-8000-000000000031")
(def ^:private retired-code #uuid "019b0000-0000-7000-8000-000000000032")
(def ^:private active-handle #uuid "019b0000-0000-7000-8000-000000000033")

(defn- seed-entity-history! [conn]
  (let [old-time #inst "2026-12-22T00:00:00Z"]
    (is (:ok (store/create-anchor! conn {:anchor/id target-anchor :anchor/tags #{} :anchor/props {:keep "그대로"}}
                                   {:now late-sys-at})))
    (is (:ok (store/create-anchor! conn {:anchor/id source-anchor
                                         :desigs [{:desig/id retired-code :desig/scheme :code :desig/value " QS-CORE "}
                                                  {:desig/id retired-handle :desig/scheme :handle :desig/value "@OLD"}]}
                                   {:now old-time})))
    (is (:ok (store/merge-anchor! conn source-anchor target-anchor {:now late-sys-at})))
    (is (:ok (store/add-desig! conn {:desig/id active-handle :desig/target target-anchor
                                     :desig/scheme :handle :desig/value "@old" :desig/primary? true}
                               {:now late-sys-at})))))

(deftest primary-entity-snapshot-round-trip-and-rebuild-of-unique-keys
  (with-temp-dir
    (fn [^Path root]
      (with-conn (Path/.resolve root "source")
        (fn [conn]
          (seed-ledger! conn)
          (seed-entity-history! conn)
          (let [snapshot (store/export-snapshot conn)
                file (Path/.resolve root "extended.edn")
                target (Path/.resolve root "restored")]
            (is (= [source-anchor target-anchor] (mapv :anchor/id (:anchors snapshot))))
            (is (= [retired-handle retired-code active-handle] (mapv :desig/id (:desigs snapshot))))
            (is (= [source-anchor source-anchor target-anchor] (mapv :desig/target (:desigs snapshot))))
            (is (valid-snapshot? snapshot))
            (is (:ok (store/export-all->edn! conn file)))
            (is (not (str/includes? (read-text file) "unique-key")))
            (is (store/snapshots-equivalent? snapshot (edn/read-string (read-text file))))
            (is (not (store/snapshots-equivalent? snapshot (update snapshot :anchors (comp vec reverse)))))
            (is (not (store/snapshots-equivalent? snapshot (update snapshot :desigs (comp vec reverse)))))
            (let [hex (write-checksum! file)
                  options {:require-checksum? true}
                  drill (store/drill-backup-edn! file options)
                  restore (store/restore-edn-to-empty-dir! file target options)]
              (is (:ok drill) (pr-str drill))
              (is (:ok restore) (pr-str restore))
              (is (= {:logs 4 :days 2 :sha256 hex} (:data drill) (:data restore))))
            (with-conn target
              (fn [restored]
                (let [view (d/db restored)
                      stored-key (fn [id]
                                   (:desig/unique-key (d/pull view [:desig/unique-key] [:desig/id id])))
                      round-trip (store/export-snapshot restored)]
                  (is (store/snapshots-equivalent? snapshot round-trip))
                  (is (= "code:QS-CORE" (stored-key retired-code)))
                  (is (= "handle:old" (stored-key active-handle)))
                  (is (nil? (stored-key retired-handle)))
                  (is (= target-anchor (get-in (store/resolve-sign restored "@OLD") [:anchor :anchor/id])))
                  (is (= :redirected (:status (store/resolve-sign restored "QS-CORE"))))
                  (is (= :qs/conflict
                         (get-in (store/add-desig! restored {:desig/target target-anchor :desig/scheme :code
                                                             :desig/value "qs-core"}) [:error :code])))
                  (is (:ok (store/import-edn! restored file)))
                  (is (store/snapshots-equivalent? snapshot (store/export-snapshot restored))))))))))))

(deftest legacy-v1-without-entity-vectors-remains-lossless
  (with-temp-dir
    (fn [^Path root]
      (with-conn (Path/.resolve root "source")
        (fn [conn]
          (seed-ledger! conn)
          (let [legacy (dissoc (store/export-snapshot conn) :anchors :desigs :ttts)
                file (Path/.resolve root "tx-021.edn")
                target (Path/.resolve root "legacy-restore")]
            (write-text! file (pr-str legacy))
            (let [hex (write-checksum! file)
                  options {:require-checksum? true}
                  drill (store/drill-backup-edn! file options)
                  restore (store/restore-edn-to-empty-dir! file target options)]
              (is (:ok drill) (pr-str drill))
              (is (:ok restore) (pr-str restore))
              (is (= {:logs 4 :days 2 :sha256 hex} (:data drill) (:data restore))))
            (with-conn target
              (fn [restored]
                (let [after (store/export-snapshot restored)]
                  (is (store/snapshots-equivalent? legacy after))
                  (is (= [] (:anchors after) (:desigs after)))
                  (is (= late-sys-at (get-in after [:logs 0 :log/sys-at])))
                  (is (= [focused-day unfocused-day] (:days after)))
                  (let [imported (store/import-edn! restored file)]
                    (is (:ok imported))
                    (is (= {:inserted 0 :skipped 4} (get-in imported [:data :logs])))
                    (is (store/snapshots-equivalent? legacy (store/export-snapshot restored)))))))))))))

(def ^:private mention-anchor #uuid "019b0000-0000-7000-8000-000000000041")

(deftest mention-keys-stay-out-of-snapshots-and-survive-import
  (with-temp-dir
    (fn [^Path root]
      (let [file (Path/.resolve root "mentions.edn")
            restored-target (Path/.resolve root "mentions-restored")
            imported-target (Path/.resolve root "mentions-imported")]
        (with-conn (Path/.resolve root "mentions-source")
          (fn [conn]
            (is (:ok (store/create-anchor! conn
                                           {:anchor/id mention-anchor
                                            :desigs [{:desig/scheme :handle :desig/value "@aidlab"}
                                                     {:desig/scheme :code :desig/value "AL-0014"}]}
                                           {:now late-sys-at})))
            (append! conn uuid-1 #inst "2026-12-22T00:00:00Z" late-sys-at
                     {:log/body "오늘 @aidlab에서 AL-0014 점검"})
            (let [snapshot (store/export-snapshot conn)]
              (is (not (str/includes? (pr-str snapshot) "mention-keys")))
              (is (every? #(not (contains? % :log/mention-keys)) (:logs snapshot)))
              (is (:ok (store/export-all->edn! conn file)))
              (is (not (str/includes? (read-text file) "mention-keys")))
              (let [hex (write-checksum! file)
                    options {:require-checksum? true}
                    drill (store/drill-backup-edn! file options)
                    restored (store/restore-edn-to-empty-dir! file restored-target options)]
                (is (:ok drill) (pr-str drill))
                (is (:ok restored) (pr-str restored))
                (is (= {:logs 1 :days 0 :sha256 hex} (:data drill) (:data restored)))))))
        (with-conn restored-target
          (fn [restored]
            (is (= [uuid-1] (mapv :log/id
                                  (:logs (store/find-refs-for-anchor restored {:sign "@aidlab"})))))
            (is (every? #(not (contains? % :log/mention-keys))
                        (:logs (store/find-refs-for-anchor restored {:sign "@aidlab"}))))
            (is (= {:scanned 1 :updated 0} (store/rebuild-mentions! restored)))
            (testing "re-importing a snapshot keeps the derived backtrace alive"
              (is (:ok (store/import-edn! restored file)))
              (is (= [uuid-1] (mapv :log/id
                                    (:logs (store/find-refs-for-anchor restored {:sign "@aidlab"}))))))))
        (with-conn imported-target
          (fn [imported]
            (is (:ok (store/import-edn! imported file)))
            (is (= :resolved (get-in (store/find-refs-for-anchor imported {:sign "@aidlab"})
                                     [:resolution :status])))
            (is (= [uuid-1] (mapv :log/id
                                  (:logs (store/find-refs-for-anchor imported {:sign "AL-0014"})))))))))))

(deftest legacy-snapshot-without-entity-vectors-still-indexes-mentions
  (with-temp-dir
    (fn [^Path root]
      (let [file (Path/.resolve root "legacy-mentions.edn")
            target (Path/.resolve root "legacy-mentions-restored")]
        (with-conn (Path/.resolve root "legacy-mentions-source")
          (fn [conn]
            (append! conn uuid-1 #inst "2026-12-22T00:00:00Z" late-sys-at
                     {:log/body "오늘 @aidlab에서 AL-0014 점검"})
            (let [legacy (dissoc (store/export-snapshot conn) :anchors :desigs :ttts)]
              (write-text! file (pr-str legacy))
              (is (:ok (store/restore-edn-to-empty-dir! file target))))))
        (with-conn target
          (fn [restored]
            (is (store/snapshots-equivalent?
                 (edn/read-string (read-text file))
                 (store/export-snapshot restored)))
            (is (= [] (store/list-anchors restored)))
            (is (:ok (store/create-anchor! restored
                                           {:anchor/id mention-anchor
                                            :desigs [{:desig/scheme :handle :desig/value "@aidlab"}
                                                     {:desig/scheme :code :desig/value "AL-0014"}]}
                                           {:now late-sys-at})))
            (is (= [uuid-1] (mapv :log/id
                                  (:logs (store/find-refs-for-anchor restored {:sign "@aidlab"})))))
            (is (= {:scanned 1 :updated 0} (store/rebuild-mentions! restored)))))))))

(deftest ttt-primary-facts-round-trip-and-rebuild-the-global-queue
  (with-temp-dir
    (fn [^Path root]
      (let [file (Path/.resolve root "ttt.edn")
            restored-target (Path/.resolve root "ttt-restored")
            imported-target (Path/.resolve root "ttt-imported")
            until #inst "2026-12-23T15:00:00Z"
            snooze {:state :snoozed :rule :rule/manual :until until :props {:context ["유지" :tag]}}
            snapshot (with-conn (Path/.resolve root "ttt-source")
                       (fn [conn]
                         (seed-ledger! conn)
                         (doseq [id [mention-anchor target-anchor source-anchor]]
                           (is (:ok (store/create-anchor! conn {:anchor/id id} {:now late-sys-at}))))
                         (is (:ok (store/set-ttt! conn source-anchor snooze {:now late-sys-at})))
                         (is (:ok (store/set-ttt! conn mention-anchor snooze {:now late-sys-at})))
                         (is (:ok (store/set-ttt! conn target-anchor {:state :inbox :rule :rule/effort}
                                                  {:now late-sys-at})))
                         (is (:ok (store/merge-anchor! conn source-anchor target-anchor {:now late-sys-at})))
                         (is (= [mention-anchor target-anchor]
                                (mapv :ttt/target (store/query-ttt-queue conn))))
                         (is (:ok (store/export-all->edn! conn file)))
                         (store/export-snapshot conn)))
            text (read-text file)
            facts (:ttts (edn/read-string text))]
        (is (valid-snapshot? snapshot))
        (is (= [source-anchor target-anchor mention-anchor] (mapv :ttt/target facts)))
        (is (= [:archived :inbox :snoozed] (mapv :ttt/state facts)))
        (is (= [nil nil until] (mapv :ttt/until facts)))
        (is (= (:props snooze) (:ttt/props (peek facts))))
        (is (every? #(not (contains? % :ttt/due-at)) facts))
        (is (not (str/includes? text "due-at")))
        (is (not (store/snapshots-equivalent? snapshot (dissoc snapshot :ttts))))
        (is (not (store/snapshots-equivalent? snapshot (assoc-in snapshot [:ttts 2 :ttt/props] {}))))
        (let [hex (write-checksum! file)
              options {:require-checksum? true}
              restored (store/restore-edn-to-empty-dir! file restored-target options)
              drill (store/drill-backup-edn! file options)]
          (is (:ok restored) (pr-str restored))
          (is (:ok drill) (pr-str drill))
          (is (= {:logs 4 :days 2 :sha256 hex} (:data restored) (:data drill))))
        (with-conn imported-target
          (fn [conn]
            (is (:ok (store/import-edn! conn file)))
            (is (:ok (store/import-edn! conn file)))))
        (doseq [target [restored-target imported-target]]
          (with-conn target
            (fn [conn]
              (is (store/snapshots-equivalent? snapshot (store/export-snapshot conn)))
              (is (= [until #inst "2027-01-22T12:00:00.123Z"]
                     (mapv :v (d/index-range (d/db conn) :ttt/due-at nil nil))))
              (is (= [mention-anchor] (mapv :ttt/target (store/query-ttt-queue conn {:as-of until}))))
              (is (= :merged (:anchor/status (store/get-anchor conn source-anchor))))
              (is (= :archived (:ttt/state (store/get-ttt conn source-anchor))))
              (is (not (contains? (store/get-ttt conn source-anchor) :ttt/due-at))))))))))

(deftest legacy-ttt-less-snapshot-preserves-entity-history
  (with-temp-dir
    (fn [^Path root]
      (let [file (Path/.resolve root "tx-026.edn")
            target (Path/.resolve root "legacy-restored")
            legacy (with-conn (Path/.resolve root "legacy-source")
                     (fn [conn]
                       (seed-entity-history! conn)
                       (append! conn uuid-1 late-sys-at late-sys-at {:log/body "QS-CORE 검토"})
                       (dissoc (store/export-snapshot conn) :ttts)))]
        (write-text! file (pr-str legacy))
        (is (not (contains? legacy :ttts)))
        (is (:ok (store/drill-backup-edn! file)))
        (is (:ok (store/restore-edn-to-empty-dir! file target)))
        (with-conn target
          (fn [conn]
            (let [after (store/export-snapshot conn)]
              (is (= [] (:ttts after) (store/query-ttt-queue conn)))
              (is (= legacy (dissoc (assoc after :exported-at (:exported-at legacy)) :ttts)))
              (is (store/snapshots-equivalent? legacy after))
              (is (= [uuid-1] (mapv :log/id (:logs (store/find-refs-for-anchor conn {:id target-anchor}))))))))))))

(deftest ttt-import-validates-attachment-before-writing-any-primary-facts
  (with-temp-dir
    (fn [^Path root]
      (let [file (Path/.resolve root "invalid-ttt.edn")
            anchor {:anchor/id target-anchor :anchor/status :active
                    :anchor/created-at late-sys-at :anchor/updated-at late-sys-at}
            fact {:ttt/target target-anchor :ttt/state :active :ttt/rule :rule/custom
                  :ttt/entered-at late-sys-at :ttt/touched-at late-sys-at}
            snapshot (assoc empty-snapshot :days [focused-day] :anchors [anchor] :ttts [fact])
            rules {:rule/custom {:active {:on-idle-days 2 :to :archived}}}]
        (with-conn (Path/.resolve root "target")
          (fn [conn]
            (let [before (store/tx-id conn)]
              (doseq [[invalid code]
                      [[(assoc snapshot :anchors []) :qs/invalid-input]
                       [(assoc snapshot :ttts [(assoc fact :ttt/state :archived)]) :qs/invalid-input]
                       [(assoc snapshot :ttts [(assoc fact :ttt/due-at late-sys-at)]) :qs/invalid-input]
                       [(assoc snapshot :ttts [fact fact]) :qs/conflict]]]
                (write-text! file (pr-str invalid))
                (is (= code (get-in (store/import-edn! conn file) [:error :code])))
                (is (= before (store/tx-id conn)))
                (is (= {:anchors [] :days [] :ttts []}
                       (select-keys (store/export-snapshot conn) [:anchors :days :ttts])))))
            (write-text! file (pr-str snapshot))
            (is (:ok (store/import-edn! conn file {:rules rules})))
            (is (= #inst "2026-12-25T12:00:00.123Z" (:ttt/due-at (store/get-ttt conn target-anchor))))
            (is (store/snapshots-equivalent? snapshot (store/export-snapshot conn)))
            (write-text! file (pr-str (assoc snapshot :ttts [(assoc fact :ttt/props {:different true})])))
            (is (= :qs/conflict (get-in (store/import-edn! conn file {:rules rules}) [:error :code])))
            (is (store/snapshots-equivalent? snapshot (store/export-snapshot conn)))))))))

(deftest primary-snapshot-excludes-aux-events-and-drills-clean
  (with-temp-dir
    (fn [^Path root]
      (let [file (Path/.resolve root "primary.events.edn")
            target (Path/.resolve root "primary.events-restored")]
        (with-conn (Path/.resolve root "primary.events-source")
          (fn [conn]
            (seed-ledger! conn)
            (let [event {:evt/id uuid-1
                         :evt/kind :diag/snapshot-isolation
                         :evt/source "tests"
                         :evt/summary "not in the primary snapshot"
                         :evt/at late-sys-at}
                  appended (store/append-evt! conn event {:now late-sys-at})]
              (is (:ok appended))
              (d/transact! conn [{:day/key "2026-12-19"
                                  :day/props {:event (str (:evt/id event))}}])
              (is (= 1 (count (store/query-evts conn))))
              (let [snapshot (store/export-snapshot conn)]
                (is (not (contains? snapshot :evts)))
                (is (not (str/includes? (pr-str snapshot) ":evt/")))
                (is (:ok (store/export-all->edn! conn file)))
                (is (not (str/includes? (read-text file) ":evt/")))
                (let [hex (write-checksum! file)
                      options {:require-checksum? true}]
                  (is (:ok (store/drill-backup-edn! file options)))
                  (is (:ok (store/restore-edn-to-empty-dir! file target options)))
                  (is (= {:logs 4 :days 2 :sha256 hex}
                         (:data (store/restore-edn-to-empty-dir! file
                                                                 (Path/.resolve root "second")
                                                                 options)))))))))
        (with-conn target
          (fn [conn]
            (is (empty? (store/query-evts conn)))
            (let [after (store/export-snapshot conn)]
              (is (not (str/includes? (pr-str after) ":evt/"))))))))))
