(ns quicksilver.cli.main
  "Babashka command-line client for the Quicksilver HTTP/EDN API."
  (:require [babashka.cli :as cli]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [quicksilver.cli.format :as fmt]
            [quicksilver.cli.http :as http])
  (:import [java.time Instant LocalDate LocalDateTime LocalTime OffsetDateTime ZoneId ZonedDateTime]
           [java.time.format DateTimeParseException]
           [java.util Date UUID]))

(def ^:dynamic *request-fn*
  "Request function used by command handlers. Bound in tests."
  http/request)

(def ^:dynamic *env*
  "Environment map used for QS_URL and QS_TZ. Bound in tests."
  (System/getenv))

(defn- usage-error
  ([message]
   (usage-error message nil))
  ([message dispatch]
   (throw (ex-info message {:type ::usage-error :dispatch dispatch}))))

(defn- usage-command [dispatch]
  (if (seq dispatch)
    (str "qs " (str/join " " dispatch))
    "qs"))

(defn- env-value [environment-name]
  (not-empty (get *env* environment-name)))

(defn- base-url [opts]
  (str/replace (or (:url opts)
                   (env-value "QS_URL")
                   "http://127.0.0.1:18081")
               #"/+$" ""))

(defn- output-format [opts]
  (let [value (or (:format opts) :pretty)]
    (if (keyword? value) value (keyword value))))

(defn- resolve-zone [opts dispatch]
  (let [zone-name (or (:tz opts)
                      (env-value "QS_TZ")
                      (str (ZoneId/systemDefault)))]
    (try
      (ZoneId/of zone-name)
      (catch Exception exception
        (usage-error (str "Invalid time zone: " zone-name
                          " (" (or (ex-message exception) "invalid") ")")
                     dispatch)))))

(defn parse-tags
  "Parse repeated and/or comma-separated tag option values into keywords."
  [values]
  (let [values (cond
                 (nil? values) []
                 (coll? values) values
                 :else [values])]
    (into #{}
          (comp (mapcat #(str/split (str %) #","))
                (map #(str/replace (str/trim %) #"^[:#]+" ""))
                (remove str/blank?)
                (map keyword))
          values)))

(defn- tags-query [tags]
  (when (seq tags)
    (str/join ","
              (map #(str/replace (str %) #"^:" "")
                   (sort-by str tags)))))

(defn parse-props
  "Parse a --props EDN map."
  [value]
  (let [props (try
                (edn/read-string value)
                (catch Exception exception
                  (usage-error (str "Invalid --props EDN: "
                                    (or (ex-message exception) "parse error")))))]
    (cond
      (not (map? props))
      (usage-error "--props must be an EDN map")

      (not (every? keyword? (keys props)))
      (usage-error "--props keys must be keywords")

      :else props)))

(defn- parse-id [value dispatch]
  (when-not (nil? value)
    (try
      (UUID/fromString (str value))
      (catch IllegalArgumentException _
        (usage-error (str "Invalid UUID: " value) dispatch)))))

(defn- parse-kind [value dispatch]
  (when-not (nil? value)
    (case (str/lower-case (str/replace (str value) #"^:" ""))
      "entry" :entry
      "checkpoint" :checkpoint
      (usage-error "Invalid --kind: expected entry or checkpoint" dispatch))))

(defn- parse-axis [value dispatch]
  (when-not (nil? value)
    (case (str/lower-case (str value))
      "valid" :valid
      "recorded" :recorded
      (usage-error "Invalid --axis: expected valid or recorded" dispatch))))

(defn- parse-limit [value dispatch]
  (when-not (nil? value)
    (let [limit (try
                  (Long/parseLong (str value))
                  (catch NumberFormatException _ nil))]
      (if (and limit (pos? limit))
        limit
        (usage-error "Invalid --limit: expected a positive integer" dispatch)))))

(defn- parse-day [value dispatch]
  (let [day (str/trim (str (or value "")))]
    (if (re-matches #"\d{4}-\d{2}-\d{2}" day)
      (try
        (LocalDate/parse day)
        day
        (catch DateTimeParseException _
          (usage-error (str "Invalid day: " value) dispatch)))
      (usage-error (str "Invalid day: " value) dispatch))))

(defn- clock-text? [text]
  (some? (re-matches #"\d{2}:\d{2}" text)))

(defn- date-text? [text]
  (some? (re-matches #"\d{4}-\d{2}-\d{2}" text)))

(defn parse-at
  "Parse a CLI time value into a java.time.Instant.

  Accepts ISO-8601 instants and offsets, YYYY-MM-DDTHH:MM in `zone-id`,
  YYYY-MM-DD at local midnight, and HH:MM relative to the local date of `now`."
  ([value zone-id]
   (parse-at value zone-id (Instant/now)))
  ([value zone-id now]
   (let [zone (try
                (if (instance? ZoneId zone-id)
                  zone-id
                  (ZoneId/of (str zone-id)))
                (catch Exception exception
                  (usage-error (str "Invalid time zone: " zone-id
                                    " (" (or (ex-message exception) "invalid") ")"))))
         now (if (instance? Date now)
               (Instant/ofEpochMilli (inst-ms now))
               now)
         text (str/trim (str value))]
     (when (str/blank? text)
       (usage-error "Time value must not be blank"))
     (try
       (cond
         (clock-text? text)
         (let [local-date (ZonedDateTime/.toLocalDate (Instant/.atZone now zone))
               local-date-time (LocalDate/.atTime local-date (LocalTime/parse text))]
           (ZonedDateTime/.toInstant (LocalDateTime/.atZone local-date-time zone)))

         (date-text? text)
         (ZonedDateTime/.toInstant (LocalDate/.atStartOfDay (LocalDate/parse text) zone))

         :else
         (or (try
               (Instant/parse text)
               (catch DateTimeParseException _ nil))
             (try
               (OffsetDateTime/.toInstant (OffsetDateTime/parse text))
               (catch DateTimeParseException _ nil))
             (try
               (ZonedDateTime/.toInstant (LocalDateTime/.atZone (LocalDateTime/parse text) zone))
               (catch DateTimeParseException _ nil))
             (usage-error (str "Invalid time value: " value))))
       (catch DateTimeParseException _
         (usage-error (str "Invalid time value: " value)))))))

(defn- stdin-body [dispatch]
  (let [body (str/trim (slurp *in*))]
    (when (str/blank? body)
      (usage-error "No body provided on standard input" dispatch))
    body))

(defn- body-from-args [args dispatch]
  (let [words (vec (concat (or (get-in args [:opts :body]) [])
                           (:args args)))]
    (cond
      (= ["-"] words)
      (stdin-body dispatch)

      (empty? words)
      (if (some? (System/console))
        (usage-error "No body provided; pass text, use -, or pipe stdin" dispatch)
        (stdin-body dispatch))

      :else
      (let [body (str/join " " words)]
        (when (str/blank? body)
          (usage-error "Body must not be blank" dispatch))
        body))))

(defn- focus-text [args dispatch]
  (let [opts (:opts args)
        clear? (:clear opts)
        words (vec (concat (or (get-in args [:opts :text]) [])
                           (:args args)))]
    (when (and clear? (seq words))
      (usage-error "Cannot combine --clear with focus text" dispatch))
    (cond
      clear? nil
      (empty? words) (usage-error "Focus text is required unless --clear is used" dispatch)
      :else (let [text (str/join " " words)]
              (when (str/blank? text)
                (usage-error "Focus text must not be blank" dispatch))
              text))))

(defn- day-from-args [args dispatch]
  (let [opts (:opts args)
        words (vec (remove nil? (concat (when-let [day (:day opts)] [day])
                                        (:args args))))
        day (first words)]
    (cond
      (nil? day) (usage-error "Day is required (YYYY-MM-DD)" dispatch)
      (next words) (usage-error "Expected exactly one day argument" dispatch)
      :else (parse-day day dispatch))))

(defn- compact-query [query]
  (into {} (remove (fn [[_ value]] (nil? value)) query)))

(defn- request! [opts method path query body]
  (*request-fn* (cond-> {:method method
                         :url (base-url opts)
                         :path path}
                  (seq query) (assoc :query query)
                  (some? body) (assoc :body body))))

(defn- error-detail [error]
  (cond
    (map? error) (str (when-let [code (:code error)]
                        (str code ": "))
                      (or (:message error) (pr-str error)))
    (string? error) error
    :else (pr-str error)))

(defn- print-server-error [opts result]
  (binding [*out* *err*]
    (if (= :connection (:kind result))
      (do
        (println (str "Error: could not reach the Quicksilver server at "
                      (base-url opts)
                      ": "
                      (error-detail (:error result))))
        (println "Start the server with: just server"))
      (do
        (println (str "Error: server returned HTTP " (:status result)
                      (when-let [detail (some-> (:error result) error-detail)]
                        (str ": " detail))))
        (println "If the server is not running, start it with: just server"))))
  1)

(defn- print-output [args opts data]
  (let [format-key (output-format opts)
        text (case format-key
               :pretty (fmt/format-pretty data)
               :edn (fmt/format-edn data)
               :tsv (fmt/format-tsv data)
               (usage-error (str "Unsupported output format: " format-key)
                            (:dispatch args)))]
    (cond
      (and (= :tsv format-key) (nil? text))
      (usage-error "TSV output is not available for this response" (:dispatch args))

      (str/blank? text)
      nil

      :else
      (println text))
    0))

(defn- handle-result [args opts result]
  (if (:ok result)
    (print-output args opts (:data result))
    (print-server-error opts result)))

(defn- health-command [args]
  (let [opts (:opts args)
        result (request! opts :get "/sys/health" nil nil)]
    (handle-result args opts result)))

(defn- stats-command [args]
  (let [opts (:opts args)
        result (request! opts :get "/sys/stats" nil nil)]
    (handle-result args opts result)))

(defn- props-command [args]
  (let [opts (:opts args)
        result (request! opts :get "/q/props" nil nil)]
    (handle-result args opts result)))

(defn- add-command [args]
  (let [opts (:opts args)
        dispatch (:dispatch args)
        zone (resolve-zone opts dispatch)
        tz (str zone)
        body (body-from-args args dispatch)
        tags (parse-tags (:tag opts))
        kind (if (= ["checkpoint"] dispatch)
               :checkpoint
               (parse-kind (:kind opts) dispatch))
        at (when (:at opts)
             (parse-at (:at opts) zone))
        id (parse-id (:id opts) dispatch)
        props (when (contains? opts :props)
                (parse-props (:props opts)))
        entry (cond-> {:log/body body
                       :log/tz tz}
                (seq tags) (assoc :log/tags tags)
                kind (assoc :log/kind kind)
                at (assoc :log/at (Date/from at))
                id (assoc :log/id id)
                props (assoc :log/props props))
        result (request! opts :post "/cmd/log" nil entry)]
    (handle-result args opts result)))

(defn- checkpoint-command [args]
  (add-command args))

(defn- focus-command [args]
  (let [opts (:opts args)
        dispatch (:dispatch args)
        zone (resolve-zone opts dispatch)
        clear? (:clear opts)
        text (focus-text args dispatch)
        day (if-let [day (:day opts)]
              (parse-day day dispatch)
              (str (ZonedDateTime/.toLocalDate (Instant/.atZone (Instant/now) zone))))
        input (cond-> {:day/key day
                       :day/tz (str zone)}
                clear? (assoc :day/focus nil)
                (not clear?) (assoc :day/focus text))
        result (request! opts :post "/cmd/day-focus" nil input)]
    (handle-result args opts result)))

(defn- today-command [args]
  (let [opts (:opts args)
        zone (resolve-zone opts (:dispatch args))
        query {"tz" (str zone)
               "include-retroactive" (if (:no-retroactive opts) "false" "true")}
        result (request! opts :get "/q/today" query nil)]
    (handle-result args opts result)))

(defn- day-command [args]
  (let [opts (:opts args)
        dispatch (:dispatch args)
        zone (resolve-zone opts dispatch)
        day (day-from-args args dispatch)
        query {"tz" (str zone)
               "include-retroactive" (if (:no-retroactive opts) "false" "true")}
        result (request! opts :get (str "/q/day/" day) query nil)]
    (handle-result args opts result)))

(defn- logs-command [args]
  (let [opts (:opts args)
        dispatch (:dispatch args)
        zone (when (or (:from opts) (:to opts))
               (resolve-zone opts dispatch))
        axis (parse-axis (:axis opts) dispatch)
        from (when (:from opts)
               (str (parse-at (:from opts) zone)))
        to (when (:to opts)
             (str (parse-at (:to opts) zone)))
        tags (parse-tags (:tag opts))
        limit (parse-limit (:limit opts) dispatch)
        query (compact-query {"axis" (some-> axis name)
                              "from" from
                              "to" to
                              "tags" (tags-query tags)
                              "text" (:text opts)
                              "limit" (some-> limit str)})
        result (request! opts :get "/q/logs" query nil)]
    (handle-result args opts result)))

(defn- dispatch-error [data]
  (binding [*out* *err*]
    (println (str/trim (cli/format-command-error data))))
  2)

(def ^:private common-options
  {:url {:coerce :string
         :desc "Base URL of the Quicksilver server"
         :ref "<url>"
         :default-desc "QS_URL or http://127.0.0.1:18081"}
   :tz {:coerce :string
        :desc "IANA time zone for local time interpretation"
        :ref "<zone>"
        :default-desc "QS_TZ or system default"}
   :format {:coerce :keyword
            :enum [:pretty :edn :tsv]
            :desc "Output format"
            :ref "<format>"
            :default-desc "pretty"}})

(def ^:private add-options
  {:body {:positional true
          :coerce []
          :desc "Log body words. Pass - or pipe stdin to read from stdin."
          :ref "<body>"}
   :tag {:alias :t
         :coerce []
         :desc "Tag (repeatable; comma-separated values allowed)"
         :ref "<tag>"}
   :at {:coerce :string
        :desc "Event time: ISO-8601, YYYY-MM-DDTHH:MM, or HH:MM in --tz"
        :ref "<time>"}
   :kind {:coerce :string
          :desc "Log kind"
          :ref "<entry|checkpoint>"}
   :id {:coerce :string
        :desc "Explicit UUID for idempotent writes"
        :ref "<uuid>"}
   :props {:coerce :string
           :desc "EDN map of free-form properties"
           :ref "<edn-map>"}})

(def ^:private checkpoint-options
  (dissoc add-options :kind))

(def ^:private focus-options
  {:text {:positional true
          :coerce []
          :desc "Focus text"
          :ref "<text>"}
   :day {:coerce :string
         :desc "Day (defaults to today in --tz)"
         :ref "<YYYY-MM-DD>"}
   :clear {:coerce :boolean
           :desc "Clear the focus"}})

(def ^:private day-view-options
  {:no-retroactive {:coerce :boolean
                    :desc "Exclude retroactively recorded logs"}})

(def ^:private logs-options
  {:axis {:coerce :string
          :desc "Time axis"
          :ref "<valid|recorded>"}
   :from {:coerce :string
          :desc "Inclusive start time"
          :ref "<time>"}
   :to {:coerce :string
        :desc "Inclusive end time"
        :ref "<time>"}
   :tag {:alias :t
         :coerce []
         :desc "Filter by tag (repeatable; comma-separated values allowed)"
         :ref "<tag>"}
   :text {:coerce :string
          :desc "Full-text search in log bodies"
          :ref "<text>"}
   :limit {:coerce :string
           :desc "Maximum number of logs"
           :ref "<n>"}})

(def ^:private command-table
  [{:cmds []
    :doc "Quicksilver command-line client"
    :epilog ["Examples:"
             "  qs health"
             "  qs add \"first log\" -t qs,m2"
             "  qs logs --text checkpoint --format tsv"]}
   {:cmds ["health"]
    :doc "Check server health"
    :fn health-command
    :restrict true
    :restrict-args true}
   {:cmds ["stats"]
    :doc "Show stored log and day counts"
    :fn stats-command
    :restrict true
    :restrict-args true}
   {:cmds ["add"]
    :doc "Append a log entry"
    :fn add-command
    :args->opts (repeat :body)
    :repeated-opts true
    :restrict true
    :spec add-options}
   {:cmds ["checkpoint"]
    :doc "Append a checkpoint log entry"
    :fn checkpoint-command
    :args->opts (repeat :body)
    :repeated-opts true
    :restrict true
    :spec checkpoint-options}
   {:cmds ["focus"]
    :doc "Set or clear a day's focus"
    :fn focus-command
    :args->opts (repeat :text)
    :repeated-opts true
    :restrict true
    :spec focus-options}
   {:cmds ["today"]
    :doc "Show today's day view"
    :fn today-command
    :restrict true
    :restrict-args true
    :spec day-view-options}
   {:cmds ["day"]
    :doc "Show a day view by date"
    :fn day-command
    :args->opts [:day]
    :restrict true
    :spec (assoc day-view-options
                 :day {:positional true
                       :coerce :string
                       :desc "Day to view"
                       :ref "<YYYY-MM-DD>"})}
   {:cmds ["logs"]
    :doc "List logs with optional filters"
    :fn logs-command
    :repeated-opts true
    :restrict true
    :restrict-args true
    :spec logs-options}
   {:cmds ["props"]
    :doc "Inspect property usage summary"
    :fn props-command
    :restrict true
    :restrict-args true}])

(def ^:private dispatch-options
  {:prog "qs"
   :help true
   :spec common-options
   :inherit true
   :error-fn dispatch-error})

(defn run
  "Run the CLI with arguments and return the process exit code."
  [args]
  (try
    (or (cli/dispatch command-table (vec (or args [])) dispatch-options)
        0)
    (catch Exception exception
      (let [data (ex-data exception)]
        (if (= ::usage-error (:type data))
          (do
            (binding [*out* *err*]
              (println (str "Error: " (ex-message exception)))
              (println (str "Run \"" (usage-command (:dispatch data)) " --help\" for usage.")))
            2)
          (do
            (binding [*out* *err*]
              (println (str "Error: "
                            (or (ex-message exception) (str exception)))))
            1))))))

(defn -main [& args]
  (let [exit-code (run args)]
    (flush)
    (binding [*out* *err*]
      (flush))
    (System/exit exit-code)))
