(ns quicksilver.store.export
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [datalevin.core :as d]
            [quicksilver.log.api :as log]
            [quicksilver.proto.api :as proto]
            [quicksilver.store.db :as db]
            [quicksilver.store.entity :as entity]
            [quicksilver.store.schema :as schema]
            [quicksilver.store.ttt :as ttt])
  (:import [java.io IOException InputStream PushbackReader StringReader]
           [java.nio ByteBuffer]
           [java.nio.charset Charset CharsetDecoder StandardCharsets]
           [java.nio.file CopyOption DirectoryStream FileSystems FileVisitOption Files LinkOption
            NoSuchFileException OpenOption Path StandardCopyOption]
           [java.nio.file.attribute BasicFileAttributes FileAttribute]
           [java.security MessageDigest]
           [java.util Date HexFormat Iterator]
           [java.util.stream Stream]))

(defn- invalid-input [message details]
  {:ok false
   :error {:code :qs/invalid-input
           :message message
           :details details}})

(defn- add-focus-section [day markdown focus]
  (if (str/blank? focus)
    markdown
    (let [heading (str "# " day)
          body (if (str/starts-with? markdown (str heading "\n"))
                 (str/triml (subs markdown (inc (count heading))))
                 markdown)]
      (str heading "\n\n## Focus\n" focus "\n"
           (when-not (str/blank? body) (str "\n" body))))))

(defn export-day->md!
  ([conn-or-db day out-path] (export-day->md! conn-or-db day out-path {}))
  ([conn-or-db day out-path {:keys [zone-id]}]
   (let [view (db/get-day-view conn-or-db day (when zone-id {:zone-id zone-id}))
         entries (into (:entries view) (:checkpoints view))
         markdown (log/format-day->md day entries {:zone-id (:zone-id view)})
         content (add-focus-section day markdown (:focus view))]
     (spit (str out-path) content :encoding "UTF-8")
     {:ok true
      :data {:path (str out-path) :day day}
      :meta {:tx-id (db/tx-id conn-or-db)}})))

(defn export-snapshot-result [conn-or-db]
  (entity/with-read-view conn-or-db
    (fn [view]
      (let [{:keys [logs days tx-id]} (db/read-snapshot view)]
        (proto/ok {:version 1
                   :exported-at (Date.)
                   :logs (log/sort-timeline logs)
                   :days days
                   :anchors (entity/list-anchors view)
                   :desigs (entity/all-desigs view)
                   :ttts (ttt/export-facts view)}
                  {:tx-id tx-id})))))

(defn export-snapshot [conn-or-db]
  (:data (export-snapshot-result conn-or-db)))

(defn export-all->edn! [conn-or-db out-path]
  (let [{:keys [data] snapshot-meta :meta} (export-snapshot-result conn-or-db)]
    (spit (str out-path) (str (pr-str data) "\n") :encoding "UTF-8")
    {:ok true
     :data {:path (str out-path) :logs (count (:logs data)) :days (count (:days data))}
     :meta snapshot-meta}))

(defn- restore-log-days! [conn logs days]
  (let [{restored-logs :logs restored-days :days tx-id :tx-id} (db/restore-dump! conn logs days)]
    ;; Keep the existing import/backup summary shape; entity facts live in the snapshot.
    (proto/ok {:logs restored-logs :days restored-days} {:tx-id tx-id})))

(defn- restore-records! [conn rules logs days anchors desigs ttts]
  (if (or (seq anchors) (seq desigs) (seq ttts))
    (d/with-transaction [tx conn]
      (let [view (d/db tx)
            entities (entity/restore-data view anchors desigs)]
        (if-not (:ok entities)
          entities
          (let [schedules (ttt/restore-data view anchors ttts rules)]
            (if-not (:ok schedules)
              schedules
              (do
                (when (seq (:data entities)) (d/transact! tx (:data entities)))
                (when (seq (:data schedules)) (d/transact! tx (:data schedules)))
                ;; The log/day importer joins the same transaction, including on failure.
                (restore-log-days! tx logs days)))))))
    (restore-log-days! conn logs days)))

(def ^:private entity-vector-defaults {:anchors [] :desigs [] :ttts []})

(defn- import-parsed-dump! [dump write-dump!]
  (if-not (schema/valid-log-dump? dump)
    (invalid-input "Invalid EDN backup"
                   {:validation (schema/explain-log-dump dump)})
    (let [{:keys [logs days anchors desigs ttts]} (merge entity-vector-defaults dump)
          normalized (db/normalize-entries logs {:preserve-sys-at? true})]
      (if (:ok normalized)
        (write-dump! (:entries normalized) days anchors desigs ttts)
        normalized))))

(defn import-edn! [conn in-path {:keys [rules]}]
  (let [read-result (try
                      {:ok true
                       :dump (edn/read-string (slurp (str in-path) :encoding "UTF-8"))}
                      (catch Exception e
                        {:ok false :message (ex-message e)}))]
    (if-not (:ok read-result)
      (invalid-input "Unable to read EDN backup"
                     {:path (str in-path) :error (:message read-result)})
      (import-parsed-dump! (:dump read-result) (partial restore-records! conn rules)))))

(defn snapshots-equivalent? [left right]
  (let [comparable (fn [snapshot]
                     (let [snapshot (merge entity-vector-defaults (dissoc snapshot :exported-at))]
                       (update snapshot :logs
                               (fn [logs] (mapv #(dissoc % :log/mention-keys) logs)))))]
    (= (comparable left) (comparable right))))

(def ^:private no-follow-links (into-array LinkOption [LinkOption/NOFOLLOW_LINKS]))
(def ^:private temp-attributes (make-array FileAttribute 0))

(defn- as-path ^Path [path-like]
  (if (instance? Path path-like)
    path-like
    (Path/of (str path-like) (make-array String 0))))

(defn- attributes ^BasicFileAttributes [^Path path]
  (try
    (Files/readAttributes path BasicFileAttributes no-follow-links)
    (catch NoSuchFileException _ nil)))

(defn- reject! [message details]
  (throw (ex-info message {::failure (invalid-input message details)})))

(defn- backup-failure [exception message details]
  (or (::failure (ex-data exception))
      (invalid-input message (assoc details :error (ex-message exception)))))

(defn- sha256 [^bytes contents]
  (HexFormat/.formatHex (HexFormat/of) (MessageDigest/.digest (MessageDigest/getInstance "SHA-256") contents)))

(defn- utf8 [^bytes contents]
  (str (CharsetDecoder/.decode (Charset/.newDecoder StandardCharsets/UTF_8) (ByteBuffer/wrap contents))))

(defn- read-sidecar! [^Path path details]
  (try
    (with-open [stream (Files/newInputStream path (into-array OpenOption [LinkOption/NOFOLLOW_LINKS]))]
      (utf8 (InputStream/.readAllBytes stream)))
    (catch IOException e
      (reject! "Unable to read SHA-256 checksum sidecar" (assoc details :error (ex-message e))))))

(defn- expected-checksum! [^Path in-path require-checksum?]
  (let [basename (str (Path/.getFileName in-path))
        sidecar (Path/.resolveSibling in-path (str basename ".sha256"))
        details {:path (str sidecar) :snapshot basename}]
    (if-let [attrs (attributes sidecar)]
      (do
        (when-not (BasicFileAttributes/.isRegularFile attrs)
          (reject! "SHA-256 checksum sidecar is not a regular file" details))
        (let [record (read-sidecar! sidecar details)
              [_ hex checksum-name] (re-matches #"([0-9a-fA-F]{64}) [ *]([^\r\n]+)(?:\r?\n)?" record)]
          (when-not (and hex (= basename checksum-name))
            (reject! "Invalid SHA-256 checksum sidecar for snapshot basename" details))
          (str/lower-case hex)))
      (when require-checksum?
        (reject! "Missing required SHA-256 checksum sidecar" details)))))

(defn- parse-dump! [in-path contents]
  (try
    (with-open [reader (PushbackReader. (StringReader. (utf8 contents)))]
      (let [eof (Object.)
            opts {:eof eof}
            dump (edn/read opts reader)]
        (when (or (identical? eof dump) (not (identical? eof (edn/read opts reader))))
          (throw (IllegalArgumentException. "Expected exactly one EDN snapshot")))
        dump))
    (catch Exception e
      (reject! "Unable to read EDN backup" {:path (str in-path) :error (ex-message e)}))))

(defn- verified-dump! [in-path {:keys [require-checksum?]}]
  (let [path (as-path in-path)
        contents (Files/readAllBytes path)
        hex (sha256 contents)
        expected (expected-checksum! path require-checksum?)]
    (when (and expected (not= hex expected))
      (reject! "Snapshot SHA-256 checksum mismatch" {:path (str path) :expected expected :actual hex}))
    {:dump (parse-dump! path contents) :sha256 hex}))

(defn- target-path! ^Path [target-dir]
  (let [path (Path/.toAbsolutePath (as-path target-dir))
        parent (Path/.getParent path)
        filename (Path/.getFileName path)
        details {:target-dir (str target-dir)}]
    (when-not (identical? (Path/.getFileSystem path) (FileSystems/getDefault))
      (reject! "Restore target must be on the default filesystem" details))
    (when (or (nil? parent) (contains? #{"." ".."} (str filename)))
      (reject! "Restore target must name a directory beneath an existing parent" details))
    ;; Resolve ancestors, but never follow the final directory entry.
    (Path/.resolve (Path/.toRealPath parent (make-array LinkOption 0)) filename)))

(defn- ensure-empty-target! [^Path target]
  (when-let [attrs (attributes target)]
    (let [details {:target-dir (str target)}]
      (when-not (BasicFileAttributes/.isDirectory attrs)
        (reject! "Restore target is not a directory or is a symbolic link" details))
      (with-open [entries (Files/newDirectoryStream target)]
        (when (Iterator/.hasNext (DirectoryStream/.iterator entries))
          (reject! "Restore target directory is not empty" details))))))

(defn- delete-tree! [^Path dir]
  ;; Files/walk does not follow symbolic links without FOLLOW_LINKS.
  (with-open [paths (Files/walk dir (make-array FileVisitOption 0))]
    (doseq [path (reverse (iterator-seq (Stream/.iterator paths)))]
      (Files/delete path))))

(defn- publish-dump! [^Path target rules logs days anchors desigs ttts]
  (let [stage (Files/createTempDirectory (Path/.getParent target) ".quicksilver-restore-" temp-attributes)
        published? (volatile! false)]
    (try
      (let [conn (db/open-conn stage)
            report (try
                     (restore-records! conn rules logs days anchors desigs ttts)
                     (finally (db/close-conn conn)))]
        (when (:ok report)
          ;; On POSIX a directory rename cannot replace a nonempty directory or a
          ;; nondirectory, even if one appeared after our initial target check.
          ;; Do not fall back to a non-atomic move or remove the target ourselves.
          (Files/move stage target (into-array CopyOption [StandardCopyOption/ATOMIC_MOVE]))
          (vreset! published? true))
        report)
      (finally
        (when-not @published?
          (delete-tree! stage))))))

(defn- restore-verified! [target {:keys [dump] hex :sha256} {:keys [rules]}]
  (let [result (import-parsed-dump! dump (partial publish-dump! target rules))]
    (if (:ok result)
      (update result :data (fn [{:keys [logs days]}]
                             {:logs (:inserted logs) :days (:restored days) :sha256 hex}))
      result)))

(defn restore-edn-to-empty-dir! [in-path target-dir options]
  (try
    (let [target (target-path! target-dir)]
      (ensure-empty-target! target)
      (restore-verified! target (verified-dump! in-path options) options))
    (catch Exception e
      (backup-failure e "Unable to restore EDN backup" {:path (str in-path) :target-dir (str target-dir)}))))

(defn- verify-restored! [target dump in-path]
  (let [conn (db/open-conn target)]
    (try
      (when-not (snapshots-equivalent? dump (export-snapshot conn))
        (reject! "Restored EDN snapshot is not equivalent to the backup" {:path (str in-path)}))
      (finally (db/close-conn conn)))))

(defn drill-backup-edn! [in-path options]
  (try
    (let [backup (verified-dump! in-path options)
          root (Files/createTempDirectory "quicksilver-backup-drill-" temp-attributes)]
      (try
        (let [target (Path/.resolve root "store")
              result (restore-verified! target backup options)]
          (when (:ok result)
            (verify-restored! target (:dump backup) in-path))
          result)
        (finally (delete-tree! root))))
    (catch Exception e
      (backup-failure e "Unable to drill EDN backup" {:path (str in-path)}))))
