(ns quicksilver.cli.spool
  "Fail-closed EDN Lines spool for offline immutable log captures."
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.string :as str])
  (:import [java.io PushbackReader StringReader]
           [java.nio.file CopyOption Files LinkOption Path StandardCopyOption]
           [java.nio.file.attribute FileAttribute PosixFilePermissions]))

(def ^:private no-follow-links (into-array LinkOption [LinkOption/NOFOLLOW_LINKS]))
(def ^:private temp-attributes (make-array FileAttribute 0))
(def ^:private private-mode (PosixFilePermissions/fromString "rw-------"))
(defn- home-dir [env]
  (or (not-empty (get env "HOME"))
      (System/getProperty "user.home")))

(defn spool-path
  "Resolve QS_SPOOL_FILE, then XDG_STATE_HOME, then ~/.local/state."
  [env]
  (or (not-empty (get env "QS_SPOOL_FILE"))
      (let [state (or (not-empty (get env "XDG_STATE_HOME"))
                      (str (str/replace ^String (str (home-dir env)) #"/+$" "")
                           "/.local/state"))]
        (str (str/replace ^String state #"/+$" "") "/quicksilver/spool.ednl"))))

(defn- absolute-path ^Path [value]
  (Path/.toAbsolutePath (fs/path value)))

(defn- exists-no-follow? [^Path path]
  (Files/exists path no-follow-links))

(defn- regular-file? [^Path path]
  (Files/isRegularFile path no-follow-links))

(defn- private-error [path message]
  {:ok false :path path :error message})

(defn- private-file! [path]
  (fs/set-posix-file-permissions path "rw-------"))

(defn- valid-entry? [entry]
  (and (map? entry)
       (string? (:log/body entry))
       (not (str/blank? (:log/body entry)))
       (or (not (contains? entry :log/id)) (uuid? (:log/id entry)))
       (or (not (contains? entry :log/at)) (inst? (:log/at entry)))
       (or (not (contains? entry :log/tz))
           (and (string? (:log/tz entry)) (not (str/blank? (:log/tz entry)))))
       (or (not (contains? entry :log/kind))
           (contains? #{:entry :checkpoint} (:log/kind entry)))
       (or (not (contains? entry :log/tags))
           (and (set? (:log/tags entry)) (every? keyword? (:log/tags entry))))
       (or (not (contains? entry :log/props)) (map? (:log/props entry)))))

(defn- read-one-edn [line]
  (with-open [reader (PushbackReader. (StringReader. line))]
    (let [eof (Object.)
          options {:eof eof}
          value (edn/read options reader)]
      (when (or (identical? eof value)
                (not (identical? eof (edn/read options reader))))
        (throw (IllegalArgumentException. "expected exactly one EDN form")))
      value)))

(defn parse-content
  "Parse and validate every nonblank EDN line without modifying the source."
  [content]
  (loop [lines (str/split-lines content)
         line-number 1
         entries []]
    (if-let [line (first lines)]
      (if (str/blank? line)
        (recur (next lines) (inc line-number) entries)
        (let [parsed (try
                       (read-one-edn line)
                       (catch Exception _
                         ::invalid-edn))]
          (cond
            (= ::invalid-edn parsed)
            {:ok false :line line-number :error "invalid EDN"}

            (not (valid-entry? parsed))
            {:ok false
             :line line-number
             :error "expected a LogEntryInput map with a nonblank :log/body"}

            :else
            (recur (next lines) (inc line-number) (conj entries parsed)))))
      {:ok true :entries entries})))

(defn read-spool
  "Read the spool without creating or rewriting the file."
  [env]
  (let [path-string (spool-path env)
        path (absolute-path path-string)]
    (if-not (exists-no-follow? path)
      {:ok true :path path-string :exists? false :entries []}
      (if-not (regular-file? path)
        (private-error path-string "Spool path is not a regular file")
        (try
          (let [parsed (parse-content (slurp (str path) :encoding "UTF-8"))]
            (assoc parsed :path path-string :exists? true))
          (catch Exception exception
            (private-error path-string
                           (or (ex-message exception) "Unable to read spool file"))))))))

(defn status
  "Return the spool path and number of pending entries."
  [env]
  (let [loaded (read-spool env)]
    (if (:ok loaded)
      {:ok true :path (:path loaded) :pending (count (:entries loaded))}
      loaded)))

(defn- ensure-parent! [^Path path]
  (when-let [parent (Path/.getParent path)]
    (fs/create-dirs parent)))

(defn append!
  "Append one validated LogEntryInput map to the private spool file."
  [env entry]
  (let [path-string (spool-path env)
        path (absolute-path path-string)
        loaded (read-spool env)]
    (cond
      (not (:ok loaded)) loaded
      (not (valid-entry? entry)) (private-error path-string "Cannot spool an invalid LogEntryInput")
      :else
      (try
        (let [existed? (exists-no-follow? path)]
          (when (and existed? (not (regular-file? path)))
            (throw (ex-info "Spool path is not a regular file" {})))
          (ensure-parent! path)
          (if existed?
            (private-file! path)
            (fs/create-file path {:posix-file-permissions "rw-------"}))
          (let [content (when existed?
                          (slurp (str path) :encoding "UTF-8"))
                separator (if (and content (not (str/ends-with? content "\n")))
                            "\n"
                            "")]
            (spit (str path) (str separator (pr-str entry) "\n")
                  :append true :encoding "UTF-8")))
        (private-file! path)
        {:ok true :path path-string}
        (catch Exception exception
          (private-error path-string
                         (or (ex-message exception) "Unable to write spool file")))))))

(defn rewrite!
  "Atomically replace the spool with entries, or remove it when entries is empty."
  [env entries]
  (let [path-string (spool-path env)
        path (absolute-path path-string)]
    (cond
      (not-every? valid-entry? entries)
      (private-error path-string "Cannot rewrite spool with invalid LogEntryInput entries")

      (empty? entries)
      (try
        (Files/deleteIfExists path)
        {:ok true :path path-string :pending 0}
        (catch Exception exception
          (private-error path-string
                         (or (ex-message exception) "Unable to clear spool file"))))

      :else
      (try
        (ensure-parent! path)
        (let [parent (Path/.getParent path)
              temp (Files/createTempFile parent ".qs-spool-" ".tmp" temp-attributes)]
          (try
            (Files/setPosixFilePermissions temp private-mode)
            (spit (str temp) (str (str/join "\n" (map pr-str entries)) "\n")
                  :encoding "UTF-8")
            (Files/setPosixFilePermissions temp private-mode)
            (Files/move temp path (into-array CopyOption [StandardCopyOption/ATOMIC_MOVE
                                                          StandardCopyOption/REPLACE_EXISTING]))
            (finally
              (Files/deleteIfExists temp)))
          {:ok true :path path-string :pending (count entries)})
        (catch Exception exception
          (private-error path-string
                         (or (ex-message exception) "Unable to rewrite spool file")))))))
