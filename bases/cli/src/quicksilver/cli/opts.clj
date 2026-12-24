(ns quicksilver.cli.opts
  "Shared argument parsing, settings, requests, and result handling."
  (:require [babashka.cli :as cli]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [quicksilver.cli.config :as config]
            [quicksilver.cli.format :as fmt]
            [quicksilver.cli.http :as http])
  (:import [java.time Instant LocalDate LocalDateTime LocalTime OffsetDateTime ZoneId ZonedDateTime]
           [java.time.format DateTimeParseException]
           [java.util Date UUID]))

(def ^:dynamic *request-fn*
  "Request function used by command handlers. Bound in tests."
  http/request)

(def ^:dynamic *env*
  "Environment map used for configuration and credentials. Bound in tests."
  (System/getenv))

(defn usage-error
  ([message]
   (usage-error message nil))
  ([message dispatch]
   (throw (ex-info message {:type :quicksilver.cli.main/usage-error :dispatch dispatch}))))

(defn- halt!
  "Stop command execution with an already-reported failure code."
  [code]
  (throw (ex-info "CLI command halted" {:type :quicksilver.cli.main/halt :code code})))

(defn- usage-command [dispatch]
  (if (seq dispatch)
    (str "qs " (str/join " " dispatch))
    "qs"))

(defn report-exception
  "Report a command exception and return its process exit code."
  [exception]
  (let [data (ex-data exception)]
    (cond
      (= :quicksilver.cli.main/halt (:type data))
      (:code data)

      (= :quicksilver.cli.main/usage-error (:type data))
      (do
        (binding [*out* *err*]
          (println (str "Error: " (ex-message exception)))
          (println (str "Run \"" (usage-command (:dispatch data)) " --help\" for usage.")))
        2)

      (config/config-error? exception)
      (do
        (binding [*out* *err*]
          (println (str "Error: " (ex-message exception))))
        2)

      :else
      (do
        (binding [*out* *err*]
          (println (str "Error: "
                        (or (ex-message exception) (str exception)))))
        1))))

(defn dispatch-error [data]
  (binding [*out* *err*]
    (println (str/trim (cli/format-command-error data))))
  2)

(def common-options
  {:url {:coerce :string
         :desc "Base URL of the Quicksilver server"
         :ref "<url>"
         :default-desc "QS_URL, config.edn, or http://127.0.0.1:18081"}
   :tz {:coerce :string
        :desc "IANA time zone for local time interpretation"
        :ref "<zone>"
        :default-desc "QS_TZ, config.edn, or system default"}
   :format {:coerce :keyword
            :enum [:pretty :edn :tsv]
            :desc "Output format"
            :ref "<format>"
            :default-desc "QS_FORMAT, config.edn, or pretty"}})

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

(defn parse-id
  "Parse an explicit UUID argument using legacy UUID/fromString semantics."
  [value dispatch]
  (when-not (nil? value)
    (try
      (UUID/fromString (str value))
      (catch IllegalArgumentException _
        (usage-error (str "Invalid UUID: " value) dispatch)))))

(defn try-uuid
  "Return a UUID only for a canonical 8-4-4-4-12 sign or UUID value."
  [value]
  (let [text (str value)]
    (when (re-matches #"(?i)[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}" text)
      (UUID/fromString text))))

(defn required-value [args option message dispatch]
  (let [value (get-in args [:opts option])]
    (if (or (nil? value) (str/blank? (str value)))
      (usage-error message dispatch)
      (str value))))

(defn parse-boolean-option [value flag dispatch]
  (when-not (nil? value)
    (case (str/lower-case (str value))
      "true" true
      "false" false
      (usage-error (str "Invalid " flag ": expected true or false") dispatch))))

(defn parse-limit [value dispatch]
  (when-not (nil? value)
    (let [limit (try
                  (Long/parseLong (str value))
                  (catch NumberFormatException _ nil))]
      (if (and limit (pos? limit))
        limit
        (usage-error "Invalid --limit: expected a positive integer" dispatch)))))

(defn parse-day [value dispatch]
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

(defn parse-rule
  "Normalize a rule shorthand or validate a namespaced keyword."
  [value dispatch]
  (when (some? value)
    (let [token (cond
                  (keyword? value) (str value)
                  (string? value) (str ":" (str/replace value #"^:" "")))]
      (case token
        ":effort" :rule/effort
        ":manual" :rule/manual
        (let [rule (when (and token (re-matches #":[^/]+/[^/]+" token))
                     (try
                       (edn/read-string token)
                       (catch Exception _ nil)))]
          (if (and (qualified-keyword? rule) (= token (str rule)))
            rule
            (usage-error "Invalid --rule: expected effort, manual, or a namespaced keyword"
                         dispatch)))))))

(defn parse-rfc3339
  "Validate a timestamp with RFC3339 seconds and an explicit offset or Z."
  [value flag dispatch]
  (when (some? value)
    (let [message (str "Invalid " flag ": expected RFC3339 with seconds and an explicit offset or Z")]
      (when-not (and (string? value)
                     (re-matches #"(?i)\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?(?:Z|[+-]\d{2}:\d{2})" value))
        (usage-error message dispatch))
      (try
        (OffsetDateTime/parse value)
        value
        (catch DateTimeParseException _
          (usage-error message dispatch))))))

(defn parse-until
  "Expand a bare date at the start of day in `zone`, or retain an RFC3339 timestamp."
  [value zone dispatch]
  (if (and (string? value) (date-text? value))
    (try
      (str (ZonedDateTime/.toInstant (LocalDate/.atStartOfDay (LocalDate/parse value) zone)))
      (catch DateTimeParseException _
        (usage-error (str "Invalid --until date: " value) dispatch)))
    (parse-rfc3339 value "--until" dispatch)))

(defn compact-query [query]
  (into {} (remove (fn [[_ value]] (nil? value)) query)))

(defn resolve-settings [args]
  (let [opts (:opts args)
        dispatch (:dispatch args)
        flags (cond-> (select-keys opts [:url :tz :format])
                (contains? opts :limit)
                (assoc :limit (parse-limit (:limit opts) dispatch)))]
    (config/resolve-settings *env* flags)))

(defn setting-value [settings setting]
  (get-in settings [:settings setting :value]))

(defn base-url [settings]
  (str/replace (str (setting-value settings :url)) #"/+$" ""))

(defn resolve-zone [settings]
  (try
    (ZoneId/of (str (setting-value settings :tz)))
    (catch Exception exception
      (usage-error (str "Invalid time zone: " (setting-value settings :tz)
                        " (" (or (ex-message exception) "invalid") ")")))))

(defn output-format [settings]
  (setting-value settings :format))

(defn request! [settings method path query body]
  ;; Pass the unencoded query through; babashka.http-client encodes it once.
  (let [token (setting-value settings :token)]
    (*request-fn* (cond-> {:method method
                           :url (base-url settings)
                           :path path}
                    (seq query) (assoc :query query)
                    (some? body) (assoc :body body)
                    (and (string? token) (not (str/blank? token)))
                    (assoc :token token)))))

(defn error-detail [error]
  (cond
    (map? error) (str (when-let [code (:code error)]
                        (str code ": "))
                      (or (:message error) (pr-str error)))
    (string? error) error
    :else (pr-str error)))

(defn- role-text [role]
  (if (keyword? role)
    (str/replace (str role) #"^:" "")
    (str role)))

(defn print-auth-error [result]
  (let [status (:status result)
        details (get-in result [:error :details])
        reason (:reason details)]
    (binding [*out* *err*]
      (if (= 403 status)
        (do
          (println (str "Error: permission denied (HTTP 403): current role "
                        (role-text (:current-role details))
                        " lacks required role "
                        (role-text (:required-role details)) "."))
          (println "Check QS_TOKEN or :token in config.edn."))
        (do
          (println (str "Error: authentication failed (HTTP 401): "
                        (case reason
                          :missing-token "missing bearer token"
                          :invalid-token "bearer token is invalid"
                          "bearer token is missing or invalid")
                        "."))
          (println "Check QS_TOKEN or :token in config.edn.")))))
  1)

(defn print-server-error [settings result]
  (cond
    (= :connection (:kind result))
    (binding [*out* *err*]
      (println (str "Error: could not reach the Quicksilver server at "
                    (base-url settings)
                    ": "
                    (error-detail (:error result))))
      (println "Start the server with: just server")
      1)

    (contains? #{401 403} (:status result))
    (print-auth-error result)

    :else
    (binding [*out* *err*]
      (println (str "Error: server returned HTTP " (:status result)
                    (when-let [detail (some-> (:error result) error-detail)]
                      (str ": " detail))))
      (println "If the server is not running, start it with: just server")
      1)))

(defn resolution-successful? [resolution]
  (contains? #{:resolved :redirected} (:status resolution)))

(defn print-resolution-failure [sign resolution]
  (binding [*out* *err*]
    (println (str "Error: could not resolve " (pr-str (str sign)) ": "
                  (case (:status resolution)
                    :not-found "not found"
                    :ambiguous "ambiguous designation"
                    (str "unexpected resolution status "
                         (pr-str (:status resolution))))))
    (println "Provide an existing designation or anchor UUID."))
  (halt! 1))

(defn resolve-anchor-id!
  "Return the canonical anchor UUID for `sign`, resolving non-UUIDs first.

  Resolution failures stop the command before any mutable request is made."
  [settings sign]
  (or (try-uuid sign)
      (let [result (request! settings :get "/q/resolve" {"sign" sign} nil)]
        (when-not (:ok result)
          (print-server-error settings result)
          (halt! 1))
        (let [resolution (:data result)]
          (when-not (resolution-successful? resolution)
            (print-resolution-failure sign resolution))
          (let [anchor-id (get-in resolution [:anchor :anchor/id])]
            (if (uuid? anchor-id)
              anchor-id
              (do
                (binding [*out* *err*]
                  (println (str "Error: could not resolve " (pr-str (str sign))
                                ": invalid resolution response")))
                (halt! 1))))))))

(defn print-output [args settings data]
  (let [format-key (output-format settings)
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

(defn handle-result [args settings result]
  (if (:ok result)
    (print-output args settings (:data result))
    (print-server-error settings result)))
