(ns quicksilver.cli.backup
  "Publish a UTF-8 snapshot and its SHA-256 sidecar on a POSIX filesystem."
  (:require [babashka.fs :as fs]
            [clojure.string :as str])
  (:import [java.nio.charset StandardCharsets]
           [java.nio.file CopyOption FileAlreadyExistsException Files LinkOption NoSuchFileException
            OpenOption Path StandardCopyOption StandardOpenOption]
           [java.nio.file.attribute BasicFileAttributes FileAttribute PosixFilePermissions]
           [java.security MessageDigest]
           [java.util HexFormat]))

(defn invalid-output? [exception]
  (= ::invalid-output (:type (ex-data exception))))

(defn- invalid-output! [message]
  (throw (ex-info message {:type ::invalid-output})))

(defn- already-exists! [path]
  (invalid-output! (str "Export output already exists: " path
                        ". Use --force to overwrite regular files.")))

(def ^:private nofollow-links
  (into-array LinkOption [LinkOption/NOFOLLOW_LINKS]))

(defn- check-target! [path force?]
  (when-let [attrs (try
                     (Files/readAttributes path BasicFileAttributes nofollow-links)
                     (catch NoSuchFileException _ nil))]
    (when-not force?
      (already-exists! path))
    (when-not (BasicFileAttributes/.isRegularFile attrs)
      (invalid-output! (str "Export output is not a regular file: " path)))))

(defn output-paths
  "Resolve and check both destination paths before requesting a snapshot."
  [out force?]
  (when (or (str/blank? out) (str/ends-with? out "/"))
    (invalid-output! (str "Invalid export output path: " (pr-str out))))
  (let [path (try
               (Path/.toAbsolutePath (fs/path out))
               (catch IllegalArgumentException _
                 (invalid-output! (str "Invalid export output path: " (pr-str out)))))
        basename (str (Path/.getFileName path))
        parent (Path/.getParent path)]
    ;; GNU sha256sum treats - as stdin and escapes backslashes and line breaks.
    (when (or (contains? #{"-" "." ".."} basename) (re-find #"[\\\r\n]" basename))
      (invalid-output! (str "Invalid export basename for a checksum file: " (pr-str basename))))
    (when-not (fs/directory? parent)
      (invalid-output! (str "Export output directory does not exist or is not a directory: " parent)))
    (let [dir (fs/real-path parent)
          snapshot (Path/.resolve dir basename)
          checksum (Path/.resolve dir (str basename ".sha256"))]
      (check-target! snapshot force?)
      (check-target! checksum force?)
      {:snapshot snapshot :checksum checksum})))

(defn- utf8-bytes [text]
  (String/.getBytes text StandardCharsets/UTF_8))

(defn- sha256 [content]
  (HexFormat/.formatHex (HexFormat/of)
                        (MessageDigest/.digest (MessageDigest/getInstance "SHA-256") content)))

(defn- with-staged-file! [dir content f]
  (let [mode (PosixFilePermissions/fromString "rw-------")
        temp (Files/createTempFile dir ".qs-export-" ".tmp"
                                   (into-array FileAttribute [(PosixFilePermissions/asFileAttribute mode)]))]
    (try
      ;; Creation permissions are subject to umask; set the exact mode before writing.
      (Files/setAttribute temp "posix:permissions" mode nofollow-links)
      (Files/write temp content (into-array OpenOption [StandardOpenOption/WRITE
                                                        StandardOpenOption/TRUNCATE_EXISTING
                                                        LinkOption/NOFOLLOW_LINKS]))
      (f temp)
      (finally
        (Files/deleteIfExists temp)))))

(defn- publish! [temp target force?]
  (if force?
    (do
      (check-target! target true)
      (Files/move temp target (into-array CopyOption [StandardCopyOption/ATOMIC_MOVE
                                                      StandardCopyOption/REPLACE_EXISTING])))
    ;; ATOMIC_MOVE alone can replace an existing path on POSIX. A link cannot.
    (try
      (Files/createLink target temp)
      (catch FileAlreadyExistsException _
        (already-exists! target)))))

(defn write-snapshot!
  "Stage both files and publish them atomically per path, not as a pair."
  [{:keys [snapshot checksum]} text force?]
  (let [dir (Path/.getParent snapshot)
        snapshot-bytes (utf8-bytes text)
        checksum-bytes (utf8-bytes (str (sha256 snapshot-bytes) "  " (Path/.getFileName snapshot) "\n"))]
    (with-staged-file! dir snapshot-bytes
      (fn [snapshot-temp]
        (with-staged-file! dir checksum-bytes
          (fn [checksum-temp]
            (check-target! snapshot force?)
            ;; Publish the snapshot last so a new snapshot is not exposed without a checksum.
            (publish! checksum-temp checksum force?)
            (publish! snapshot-temp snapshot force?)))))))
