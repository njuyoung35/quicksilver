(ns quicksilver.store.evt-archive
  "Atomic, checksum-verified, Zstandard archives for Aux events."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [quicksilver.evt.api :as evt]
            [quicksilver.proto.api :as proto]
            [quicksilver.store.db :as db]
            [quicksilver.store.evt :as store-evt]
            [quicksilver.store.schema :as schema])
  (:import [com.github.luben.zstd ZstdInputStream ZstdOutputStream]
           [java.io ByteArrayInputStream ByteArrayOutputStream IOException InputStream OutputStream PushbackReader StringReader]
           [java.nio.charset StandardCharsets]
           [java.nio.file CopyOption FileAlreadyExistsException Files LinkOption NoSuchFileException
            OpenOption Path StandardCopyOption StandardOpenOption]
           [java.nio.file.attribute BasicFileAttributes FileAttribute PosixFilePermissions]
           [java.security MessageDigest]
           [java.util Date HexFormat]))

(defn- invalid-input [message details]
  {:ok false
   :error {:code :qs/invalid-input
           :message message
           :details details}})

(defn- reject! [message details]
  (throw (ex-info message {::failure (invalid-input message details)})))

(defn- failure [exception message details]
  (or (::failure (ex-data exception))
      (invalid-input message (assoc details :error (ex-message exception)))))

(defn- as-path ^Path [path-like]
  (if (instance? Path path-like)
    path-like
    (Path/of (str path-like) (make-array String 0))))

(def ^:private no-follow-links (into-array LinkOption [LinkOption/NOFOLLOW_LINKS]))
(def ^:private temp-attributes (make-array FileAttribute 0))
(def ^:private private-mode (PosixFilePermissions/fromString "rw-------"))

(defn- attributes ^BasicFileAttributes [^Path path]
  (try
    (Files/readAttributes path BasicFileAttributes no-follow-links)
    (catch NoSuchFileException _ nil)))

(defn- regular-file? [^Path path]
  (when-let [attrs (attributes path)]
    (BasicFileAttributes/.isRegularFile attrs)))

(defn- sha256 [^bytes contents]
  (HexFormat/.formatHex
   (HexFormat/of)
   (MessageDigest/.digest (MessageDigest/getInstance "SHA-256") contents)))

(defn- output-targets! [out-path force?]
  (let [path (Path/.toAbsolutePath (as-path out-path))
        parent (Path/.getParent path)
        basename (str (Path/.getFileName path))
        details {:path (str out-path)}]
    (when (or (nil? parent) (contains? #{"." ".."} basename)
              (re-find #"[\\\r\n]" basename))
      (reject! "Invalid event archive path" details))
    (when-not (and parent (Files/isDirectory parent (make-array LinkOption 0)))
      (reject! "Event archive directory does not exist or is not a directory" details))
    (let [checksum (Path/.resolveSibling path (str basename ".sha256"))]
      (doseq [target [path checksum]]
        (when (attributes target)
          (when-not force?
            (reject! "Event archive output already exists" (assoc details :path (str target))))
          (when-not (regular-file? target)
            (reject! "Event archive output is not a regular file" (assoc details :path (str target))))))
      {:archive path :checksum checksum})))

(defn- set-private! [^Path path]
  (Files/setPosixFilePermissions path private-mode))

(defn- compress-zstd ^bytes [^bytes payload]
  (let [out (ByteArrayOutputStream.)]
    (with-open [zstd (ZstdOutputStream. out)]
      (ZstdOutputStream/.write zstd payload))
    (ByteArrayOutputStream/.toByteArray out)))

(defn- write-private! [^Path path ^bytes contents]
  (with-open [out (Files/newOutputStream
                   path
                   (into-array OpenOption [StandardOpenOption/WRITE
                                           StandardOpenOption/TRUNCATE_EXISTING
                                           LinkOption/NOFOLLOW_LINKS]))]
    (OutputStream/.write out contents))
  (set-private! path))

(defn- publish! [temp target force?]
  (if force?
    (do
      (when (and (attributes target) (not (regular-file? target)))
        (reject! "Event archive output is not a regular file" {:path (str target)}))
      (Files/move temp target (into-array CopyOption [StandardCopyOption/ATOMIC_MOVE
                                                      StandardCopyOption/REPLACE_EXISTING])))
    (try
      (Files/createLink target temp)
      (catch FileAlreadyExistsException _
        (reject! "Event archive output already exists" {:path (str target)})))))

(defn- publish-archive! [^Path parent ^Path target ^Path checksum ^bytes payload hex force?]
  (let [stage (Files/createTempFile parent ".qs-evt-archive-" ".tmp" temp-attributes)
        checksum-stage (Files/createTempFile parent ".qs-evt-checksum-" ".tmp" temp-attributes)
        published? (volatile! false)]
    (try
      (write-private! stage payload)
      (write-private! checksum-stage
                      (String/.getBytes (str hex "  " (Path/.getFileName target) "\n") StandardCharsets/UTF_8))
      (publish! checksum-stage checksum force?)
      (publish! stage target force?)
      (vreset! published? true)
      (finally
        (Files/deleteIfExists stage)
        (Files/deleteIfExists checksum-stage)
        (when-not @published?
          (when (and (nil? (attributes target)) (some? (attributes checksum)))
            (when (regular-file? checksum)
              (Files/delete checksum))))))))

(defn- normalize-kind-ns [value]
  (cond
    (keyword? value) (keyword (name value))
    (string? value) (keyword (str/replace value #"^:" ""))
    :else nil))

(defn- filter-map [options]
  (let [kinds (some->> (:kinds options) seq (sort-by str) vec)
        kind-ns (normalize-kind-ns (:kind-ns options))]
    (cond-> {}
      (seq kinds) (assoc :kinds kinds)
      (some? kind-ns) (assoc :kind-ns kind-ns)
      (some? (:from options)) (assoc :from (:from options))
      (some? (:to options)) (assoc :to (:to options)))))

(defn- select-events [conn-or-db options]
  (let [kinds (some-> (:kinds options) set)
        query-options (cond-> (select-keys options [:from :to])
                        (some? (:kind-ns options))
                        (assoc :kind-ns (normalize-kind-ns (:kind-ns options))))
        events (store-evt/query-evts conn-or-db query-options)
        events (if (seq kinds)
                 (filterv #(contains? kinds (:evt/kind %)) events)
                 events)]
    (evt/sort-events events)))

(defn export-evt-archive!
  ([conn-or-db out-path] (export-evt-archive! conn-or-db out-path {}))
  ([conn-or-db out-path options]
   (try
     (let [targets (output-targets! out-path (:force? options))
           now (or (:now options) (Date.))
           events (select-events conn-or-db options)
           archive {:version 1
                    :format :quicksilver/evt-archive
                    :exported-at now
                    :filter (filter-map options)
                    :count (count events)
                    :events events}
           payload (String/.getBytes (pr-str archive) StandardCharsets/UTF_8)
           compressed (compress-zstd payload)
           hex (sha256 compressed)]
       (publish-archive! (Path/.getParent (:archive targets))
                         (:archive targets)
                         (:checksum targets)
                         compressed
                         hex
                         (:force? options))
       (proto/ok {:path (str (:archive targets))
                  :count (:count archive)
                  :sha256 hex}
                 {:tx-id (db/tx-id conn-or-db)}))
     (catch Exception exception
       (failure exception "Unable to export event archive"
                {:path (str out-path)})))))

(defn- read-sidecar! [^Path path details]
  (try
    (let [contents (Files/readAllBytes path)]
      (str (String. ^bytes contents StandardCharsets/UTF_8)))
    (catch IOException exception
      (reject! "Unable to read event archive checksum sidecar"
               (assoc details :error (ex-message exception))))))

(defn- expected-checksum! [^Path path require-checksum?]
  (let [basename (str (Path/.getFileName path))
        sidecar (Path/.resolveSibling path (str basename ".sha256"))
        details {:path (str sidecar) :archive basename}]
    (if-let [attrs (attributes sidecar)]
      (do
        (when-not (BasicFileAttributes/.isRegularFile attrs)
          (reject! "Event archive checksum sidecar is not a regular file" details))
        (let [record (read-sidecar! sidecar details)
              [_ hex recorded-name] (re-matches #"([0-9a-fA-F]{64}) [ *]([^\r\n]+)(?:\r?\n)?" record)]
          (when-not (and hex (= basename recorded-name))
            (reject! "Invalid event archive checksum sidecar" details))
          (str/lower-case hex)))
      (when require-checksum?
        (reject! "Missing event archive checksum sidecar" details)))))

(defn- unzstd [^bytes contents]
  (with-open [input (ZstdInputStream. (ByteArrayInputStream. contents))]
    (InputStream/.readAllBytes input)))

(defn- parse-edn [contents]
  (with-open [reader (PushbackReader. (StringReader. (String. ^bytes contents StandardCharsets/UTF_8)))]
    (let [eof (Object.)
          options {:eof eof}
          dump (edn/read options reader)]
      (when (or (identical? eof dump)
                (not (identical? eof (edn/read options reader))))
        (throw (IllegalArgumentException. "Expected exactly one EDN event archive")))
      dump)))

(defn- verified-archive! [archive-path {:keys [require-checksum?]}]
  (let [path (Path/.toAbsolutePath (as-path archive-path))
        contents (Files/readAllBytes path)
        hex (sha256 contents)
        expected (expected-checksum! path require-checksum?)]
    (when (and expected (not= hex expected))
      (reject! "Event archive SHA-256 checksum mismatch"
               {:path (str path) :expected expected :actual hex}))
    (let [archive (parse-edn (unzstd contents))]
      (when-not (schema/valid-evt-archive? archive)
        (reject! "Invalid event archive envelope"
                 {:path (str path)
                  :validation (schema/explain-evt-archive archive)}))
      (when-not (= (:count archive) (count (:events archive)))
        (reject! "Event archive count does not match its events"
                 {:path (str path) :count (:count archive)
                  :actual (count (:events archive))}))
      {:archive archive :sha256 hex})))

(defn verify-evt-archive!
  ([archive-path] (verify-evt-archive! archive-path {}))
  ([archive-path options]
   (try
     (proto/ok (verified-archive! archive-path options))
     (catch Exception exception
       (failure exception "Unable to verify event archive"
                {:path (str archive-path)})))))

(defn import-evt-archive!
  ([conn archive-path] (import-evt-archive! conn archive-path {}))
  ([conn archive-path options]
   (let [verified (verify-evt-archive! archive-path options)]
     (if-not (:ok verified)
       verified
       (let [{:keys [archive] archive-hash :sha256} (:data verified)
             result (store-evt/append-evts! conn (:events archive))]
         (if (:ok result)
           (proto/ok {:inserted (get-in result [:data :inserted])
                      :skipped (get-in result [:data :skipped])
                      :count (:count archive)
                      :sha256 archive-hash}
                     (:meta result))
           result))))))
