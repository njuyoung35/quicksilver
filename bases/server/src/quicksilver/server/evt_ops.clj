(ns quicksilver.server.evt-ops
  "Local, offline Aux EVT archive, verify, import, and GC commands."
  (:require [clojure.string :as str]
            [quicksilver.store.api :as store])
  (:import [java.time Instant OffsetDateTime]
           [java.time.format DateTimeParseException]
           [java.util Date]))

(def ^:private usage
  (str "Usage: archive <out.edn.zst> [--db <path>] [--kind <ns/name> ...] "
       "[--kind-ns <ns>] [--from <RFC3339>] [--to <RFC3339>] [--force]\n"
       "       verify <in.edn.zst> [--require-checksum]\n"
       "       import <in.edn.zst> [--db <path>] [--require-checksum]\n"
       "       gc [--db <path>] [--apply] [--purge-archived] [--as-of <RFC3339>]"))

(defn- usage-error [message]
  (throw (ex-info message {:type ::usage-error})))

(defn- print-usage [message]
  (binding [*out* *err*]
    (when message (println (str "Error: " message)))
    (println usage))
  2)

(defn- default-db-path []
  (or (System/getenv "QS_DB_PATH")
      (str (or (System/getenv "XDG_DATA_HOME")
               (str (System/getProperty "user.home") "/.local/share"))
           "/quicksilver/db")))

(defn- parse-kind [value]
  (let [kind (keyword (str/replace (str value) #"^:" ""))]
    (if (and (some? (namespace kind))
             (not (str/blank? (name kind))))
      kind
      (usage-error (str "Invalid kind: " value " (expected ns/name)")))))

(defn- parse-kind-ns [value]
  (let [kind-ns (keyword (str/replace (str value) #"^:" ""))]
    (if (str/blank? (name kind-ns))
      (usage-error "Invalid kind namespace")
      kind-ns)))

(defn- parse-rfc3339 [value flag]
  (when-not (and (string? value)
                 (re-matches #"(?i)\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?(?:Z|[+-]\d{2}:\d{2})"
                             value))
    (usage-error (str "Invalid " flag ": expected RFC3339 with seconds and an explicit offset or Z")))
  (try
    (Date/from (Instant/from (OffsetDateTime/parse value)))
    (catch DateTimeParseException _
      (usage-error (str "Invalid " flag ": expected RFC3339 with seconds and an explicit offset or Z")))))

(defn- next-value [flag args]
  (let [value (first args)]
    (when (or (nil? value) (str/blank? value))
      (usage-error (str flag " requires a value")))
    value))

(defn- parse-archive-options [args]
  (loop [[arg & more] args
         {:keys [kinds] :as options} {:kinds []}
         positionals []]
    (cond
      (nil? arg)
      (if (and (= 1 (count positionals)) (not (str/blank? (first positionals))))
        {:path (first positionals) :options options}
        (usage-error "archive requires exactly one output path"))

      (= "--" arg)
      (let [paths (into positionals more)]
        (if (and (= 1 (count paths)) (not (str/blank? (first paths))))
          {:path (first paths) :options options}
          (usage-error "archive requires exactly one output path")))

      (= "--db" arg)
      (if (:db options)
        (usage-error "--db specified more than once")
        (let [value (next-value arg more)]
          (recur (rest more) (assoc options :db value) positionals)))

      (= "--kind" arg)
      (let [value (next-value arg more)]
        (recur (rest more) (assoc options :kinds (conj kinds (parse-kind value))) positionals))

      (= "--kind-ns" arg)
      (if (:kind-ns options)
        (usage-error "--kind-ns specified more than once")
        (let [value (next-value arg more)]
          (recur (rest more) (assoc options :kind-ns (parse-kind-ns value)) positionals)))

      (= "--from" arg)
      (if (:from options)
        (usage-error "--from specified more than once")
        (let [value (next-value arg more)]
          (recur (rest more) (assoc options :from (parse-rfc3339 value "--from")) positionals)))

      (= "--to" arg)
      (if (:to options)
        (usage-error "--to specified more than once")
        (let [value (next-value arg more)]
          (recur (rest more) (assoc options :to (parse-rfc3339 value "--to")) positionals)))

      (= "--force" arg)
      (if (:force? options)
        (usage-error "--force specified more than once")
        (recur more (assoc options :force? true) positionals))

      (str/starts-with? arg "-")
      (usage-error (str "Unknown archive argument: " arg))

      :else
      (recur more options (conj positionals arg)))))

(defn- parse-verify-options [args]
  (loop [[arg & more] args, positionals [], require-checksum? false]
    (cond
      (nil? arg)
      (if (and (= 1 (count positionals)) (not (str/blank? (first positionals))))
        {:path (first positionals)
         :options {:require-checksum? require-checksum?}}
        (usage-error "verify requires exactly one archive path"))

      (= "--" arg)
      (let [paths (into positionals more)]
        (if (and (= 1 (count paths)) (not (str/blank? (first paths))))
          {:path (first paths)
           :options {:require-checksum? require-checksum?}}
          (usage-error "verify requires exactly one archive path")))

      (= "--require-checksum" arg)
      (if require-checksum?
        (usage-error "--require-checksum specified more than once")
        (recur more positionals true))

      (str/starts-with? arg "-")
      (usage-error (str "Unknown verify argument: " arg))

      :else
      (recur more (conj positionals arg) require-checksum?))))

(defn- parse-import-options [args]
  (loop [[arg & more] args, {:keys [require-checksum?] :as options} {}
         positionals []]
    (cond
      (nil? arg)
      (if (and (= 1 (count positionals)) (not (str/blank? (first positionals))))
        {:path (first positionals) :options options}
        (usage-error "import requires exactly one archive path"))

      (= "--" arg)
      (let [paths (into positionals more)]
        (if (and (= 1 (count paths)) (not (str/blank? (first paths))))
          {:path (first paths) :options options}
          (usage-error "import requires exactly one archive path")))

      (= "--db" arg)
      (if (:db options)
        (usage-error "--db specified more than once")
        (let [value (next-value arg more)]
          (recur (rest more) (assoc options :db value) positionals)))

      (= "--require-checksum" arg)
      (if require-checksum?
        (usage-error "--require-checksum specified more than once")
        (recur more (assoc options :require-checksum? true) positionals))

      (str/starts-with? arg "-")
      (usage-error (str "Unknown import argument: " arg))

      :else
      (recur more options (conj positionals arg)))))

(defn- parse-gc-options [args]
  (loop [[arg & more] args, options {}]
    (cond
      (nil? arg) {:options options}
      (= "--" arg)
      (if (empty? more)
        {:options options}
        (usage-error (str "Unexpected gc argument: " (first more))))
      (= "--db" arg)
      (if (:db options)
        (usage-error "--db specified more than once")
        (let [value (next-value arg more)]
          (recur (rest more) (assoc options :db value))))
      (= "--apply" arg)
      (if (:apply? options)
        (usage-error "--apply specified more than once")
        (recur more (assoc options :apply? true)))
      (= "--purge-archived" arg)
      (if (:purge-archived? options)
        (usage-error "--purge-archived specified more than once")
        (recur more (assoc options :purge-archived? true)))
      (= "--as-of" arg)
      (if (:as-of options)
        (usage-error "--as-of specified more than once")
        (let [value (next-value arg more)]
          (recur (rest more) (assoc options :as-of (parse-rfc3339 value "--as-of")))))
      (str/starts-with? arg "-")
      (usage-error (str "Unknown gc argument: " arg))
      :else
      (usage-error (str "Unexpected gc argument: " arg)))))

(defn- report-result [summary result]
  (if (:ok result)
    (let [data (:data result)
          {:keys [path sha256 inserted skipped]} data
          event-count (or (:count data) (get-in data [:archive :count]))]
      (if path
        (println (format "%s: path=%s count=%d sha256=%s" summary path event-count sha256))
        (if (contains? data :inserted)
          (println (format "%s: inserted=%d skipped=%d count=%d sha256=%s"
                           summary inserted skipped event-count sha256))
          (println (format "%s: count=%d sha256=%s" summary event-count sha256))))
      0)
    (do (binding [*out* *err*]
          (println (str "Error: " (get-in result [:error :message]))))
        1)))

(defn- with-conn [db-path f]
  (let [conn (store/open-conn db-path)]
    (try (f conn) (finally (store/close-conn conn)))))

(defn- archive-command [args]
  (let [{:keys [path options]} (parse-archive-options args)
        db (or (:db options) (default-db-path))
        export-options (cond-> {}
                         (seq (:kinds options)) (assoc :kinds (:kinds options))
                         (:kind-ns options) (assoc :kind-ns (:kind-ns options))
                         (:from options) (assoc :from (:from options))
                         (:to options) (assoc :to (:to options))
                         (:force? options) (assoc :force? true))]
    (with-conn db
      (fn [conn]
        (report-result "Archive OK" (store/export-evt-archive! conn path export-options))))))

(defn- verify-command [args]
  (let [{:keys [path options]} (parse-verify-options args)]
    (report-result "Verify OK" (store/verify-evt-archive! path options))))

(defn- import-command [args]
  (let [{:keys [path options]} (parse-import-options args)
        db (or (:db options) (default-db-path))
        import-options (select-keys options [:require-checksum?])]
    (with-conn db
      (fn [conn]
        (report-result "Import OK" (store/import-evt-archive! conn path import-options))))))

(defn- gc-command [args]
  (let [{:keys [options]} (parse-gc-options args)
        db (or (:db options) (default-db-path))
        gc-options (cond-> {:dry-run? (not (true? (:apply? options)))
                            :allow-purge-archived? (true? (:purge-archived? options))}
                     (:as-of options) (assoc :now (:as-of options)))]
    (with-conn db
      (fn [conn]
        (let [result (store/run-evt-gc! conn gc-options)]
          (println (format "%s scanned=%d keep=%d protected-pin=%d protected-ref=%d archive-required=%d delete=%d deleted=%d"
                           (if (= :apply (:mode result)) "[APPLY]" "[DRY-RUN]")
                           (:scanned result)
                           (:keep-count result)
                           (:protected-by-pin result)
                           (:protected-by-ref result)
                           (:archive-required result)
                           (count (:delete-ids result))
                           (:deleted result)))
          0)))))

(defn run
  "Run the EVT utility, returning 0 on success, 1 on failure, or 2 for usage errors."
  [[command & args]]
  (try
    (case command
      "archive" (archive-command args)
      "verify" (verify-command args)
      "import" (import-command args)
      "gc" (gc-command args)
      (print-usage nil))
    (catch Exception exception
      (if (= ::usage-error (:type (ex-data exception)))
        (print-usage (ex-message exception))
        (do
          (binding [*out* *err*]
            (println (str "Error: " (or (ex-message exception) "EVT operation failed"))))
          1)))))

(defn -main [& args]
  (let [code (run args)]
    (flush)
    (binding [*out* *err*] (flush))
    (System/exit code)))
