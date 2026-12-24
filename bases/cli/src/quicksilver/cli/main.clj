(ns quicksilver.cli.main
  "Babashka command-line client for the Quicksilver HTTP/EDN API."
  (:require [babashka.cli :as cli]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [quicksilver.cli.backup :as backup]
            [quicksilver.cli.config :as config]
            [quicksilver.cli.format :as fmt]
            [quicksilver.cli.http :as http]
            [quicksilver.cli.pipe :as pipe]
            [quicksilver.cli.spool :as spool]
            [quicksilver.id.api :as qid])
  (:import [java.time Instant LocalDate LocalDateTime LocalTime OffsetDateTime ZoneId ZonedDateTime]
           [java.time.format DateTimeParseException]
           [java.util Date UUID]))

(def ^:dynamic *request-fn*
  "Request function used by command handlers. Bound in tests."
  http/request)

(def ^:dynamic *env*
  "Environment map used for configuration and credentials. Bound in tests."
  (System/getenv))

(def ^:dynamic *process-runner*
  "External process runner for grep/browse. Bound in tests."
  pipe/run-command)

(defn- usage-error
  ([message]
   (usage-error message nil))
  ([message dispatch]
   (throw (ex-info message {:type ::usage-error :dispatch dispatch}))))

(defn- halt!
  "Stop command execution with an already-reported failure code."
  [code]
  (throw (ex-info "CLI command halted" {:type ::halt :code code})))

(defn- usage-command [dispatch]
  (if (seq dispatch)
    (str "qs " (str/join " " dispatch))
    "qs"))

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

(defn- try-uuid [value]
  (when (some? value)
    (try
      (UUID/fromString (str value))
      (catch IllegalArgumentException _ nil))))

(defn- required-value [args option message dispatch]
  (let [value (get-in args [:opts option])]
    (if (or (nil? value) (str/blank? (str value)))
      (usage-error message dispatch)
      (str value))))

(defn- required-uuid [value message dispatch]
  (or (parse-id value dispatch)
      (usage-error message dispatch)))

(defn- parse-scheme [value dispatch]
  (when-not (nil? value)
    (case (str/lower-case (str/replace (str value) #"^:" ""))
      "code" :code
      "handle" :handle
      "label" :label
      "nick" :nick
      "uri" :uri
      (usage-error "Invalid --scheme: expected code, handle, label, nick, or uri" dispatch))))

(defn- parse-anchor-status [value dispatch]
  (when-not (nil? value)
    (case (str/lower-case (str value))
      "active" :active
      "archived" :archived
      "merged" :merged
      "all" :all
      (usage-error "Invalid --status: expected active, archived, merged, or all" dispatch))))

(defn- parse-single-tag [value dispatch]
  (when (some? value)
    (let [tags (parse-tags value)]
      (if (= 1 (count tags))
        (str/replace (str (first tags)) #"^:" "")
        (usage-error "Invalid --tag: expected exactly one non-blank tag" dispatch)))))

(defn- parse-boolean-option [value flag dispatch]
  (when-not (nil? value)
    (case (str/lower-case (str value))
      "true" true
      "false" false
      (usage-error (str "Invalid " flag ": expected true or false") dispatch))))

(defn- desig-option [opts dispatch]
  (let [schemes [:code :handle :label :nick :uri]
        selected (filter #(contains? opts %) schemes)]
    (cond
      (empty? selected)
      (usage-error "Exactly one of --code, --handle, --label, --nick, or --uri is required"
                   dispatch)

      (next selected)
      (usage-error "Only one of --code, --handle, --label, --nick, or --uri may be provided"
                   dispatch)

      :else
      (let [scheme (first selected)
            value (get opts scheme)]
        (if (str/blank? (str value))
          (usage-error (str "--" (name scheme) " requires a non-blank value") dispatch)
          [scheme (str value)])))))

(defn- anchor-desig-inputs [opts dispatch]
  (let [values (or (:desig opts) [])
        positional (map (fn [value]
                          (when (str/blank? (str value))
                            (usage-error "Anchor designations must not be blank" dispatch))
                          {:desig/scheme (if (str/starts-with? (str value) "@")
                                           :handle
                                           :code)
                           :desig/value (str value)})
                        values)
        flagged (keep (fn [scheme]
                        (when (contains? opts scheme)
                          (let [value (get opts scheme)]
                            (when (str/blank? (str value))
                              (usage-error (str "--" (name scheme)
                                                " requires a non-blank value")
                                           dispatch))
                            {:desig/scheme scheme
                             :desig/value (str value)})))
                      [:handle :code :label :nick :uri])]
    (vec (concat positional flagged))))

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

(defn- grep-pattern [args dispatch]
  (let [pattern (str/join " "
                          (remove nil?
                                  (concat (when-let [pattern (:pattern (:opts args))]
                                            [pattern])
                                          (:args args))))]
    (when (str/blank? pattern)
      (usage-error "Pattern is required" dispatch))
    pattern))

(defn- compact-query [query]
  (into {} (remove (fn [[_ value]] (nil? value)) query)))

(defn- resolve-settings [args]
  (let [opts (:opts args)
        dispatch (:dispatch args)
        flags (cond-> (select-keys opts [:url :tz :format])
                (contains? opts :limit)
                (assoc :limit (parse-limit (:limit opts) dispatch)))]
    (config/resolve-settings *env* flags)))

(defn- setting-value [settings setting]
  (get-in settings [:settings setting :value]))

(defn- base-url [settings]
  (str/replace (str (setting-value settings :url)) #"/+$" ""))

(defn- resolve-zone [settings]
  (try
    (ZoneId/of (str (setting-value settings :tz)))
    (catch Exception exception
      (usage-error (str "Invalid time zone: " (setting-value settings :tz)
                        " (" (or (ex-message exception) "invalid") ")")))))

(defn- output-format [settings]
  (setting-value settings :format))

(defn- logs-query [args settings]
  (let [opts (:opts args)
        dispatch (:dispatch args)
        zone (resolve-zone settings)
        axis (parse-axis (:axis opts) dispatch)
        from (when (:from opts)
               (str (parse-at (:from opts) zone)))
        to (when (:to opts)
             (str (parse-at (:to opts) zone)))
        tags (parse-tags (:tag opts))
        limit (setting-value settings :limit)]
    (compact-query {"axis" (some-> axis name)
                    "from" from
                    "to" to
                    "tags" (tags-query tags)
                    "text" (:text opts)
                    "limit" (some-> limit str)})))

(defn- request! [settings method path query body]
  (let [token (setting-value settings :token)]
    (*request-fn* (cond-> {:method method
                           :url (base-url settings)
                           :path path}
                    (seq query) (assoc :query query)
                    (some? body) (assoc :body body)
                    (and (string? token) (not (str/blank? token)))
                    (assoc :token token)))))

(defn- error-detail [error]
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

(defn- print-auth-error [result]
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

(defn- print-server-error [settings result]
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

(defn- resolution-successful? [resolution]
  (contains? #{:resolved :redirected} (:status resolution)))

(defn- print-resolution-failure [sign resolution]
  (binding [*out* *err*]
    (println (str "Error: could not resolve " (pr-str (str sign)) ": "
                  (case (:status resolution)
                    :not-found "not found"
                    :ambiguous "ambiguous designation"
                    (str "unexpected resolution status "
                         (pr-str (:status resolution))))))
    (println "Provide an existing designation or anchor UUID."))
  (halt! 1))

(defn- resolve-anchor-id!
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

(defn- spool-add-failure [entry result]
  (let [outcome (spool/append! *env* entry)]
    (binding [*out* *err*]
      (println (str "Server unavailable: " (error-detail (:error result))))
      (if (:ok outcome)
        (do
          (println (str "Spooled log entry " (:log/id entry) " at " (:path outcome)))
          (println "Run \"qs sync\" when the server is available."))
        (println (str "Error: could not write spool: " (:error outcome)))))
    (if (:ok outcome) 3 1)))

(defn- print-output [args settings data]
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

(defn- handle-result [args settings result]
  (if (:ok result)
    (print-output args settings (:data result))
    (print-server-error settings result)))

(defn- missing-tool [tool purpose]
  (binding [*out* *err*]
    (println (str "Error: " tool " is required for " purpose "."))
    (println (str "Install " (case tool
                               "rg" "ripgrep (rg)"
                               "fzf" "fzf"
                               tool)
                  " and ensure it is on PATH.")))
  1)

(defn- tool-error [tool outcome]
  (binding [*out* *err*]
    (println (str "Error: " tool " failed with exit code " (:exit outcome) "."))
    (when-let [error-text (not-empty (str/trim (str (or (:error outcome) ""))))]
      (println error-text)))
  1)

(defn- health-command [args]
  (let [settings (resolve-settings args)
        result (request! settings :get "/sys/health" nil nil)]
    (handle-result args settings result)))

(defn- whoami-command [args]
  (let [settings (resolve-settings args)
        result (request! settings :get "/sys/whoami" nil nil)]
    (handle-result args settings result)))

(defn- stats-command [args]
  (let [settings (resolve-settings args)
        result (request! settings :get "/sys/stats" nil nil)]
    (handle-result args settings result)))

(defn- export-command [args]
  (let [settings (resolve-settings args)
        opts (:opts args)
        out (:out opts)
        force? (:force opts)
        dispatch (:dispatch args)]
    (when (and force? (nil? out))
      (usage-error "--force requires --out" dispatch))
    (try
      (let [paths (when out (backup/output-paths out force?))
            result (request! settings :get "/sys/export" nil nil)]
        (if (:ok result)
          (let [text (fmt/format-snapshot (:data result))]
            (if paths
              (do
                (backup/write-snapshot! paths text force?)
                (binding [*out* *err*]
                  (println (str "Saved snapshot to " (:snapshot paths)
                                " (checksum: " (:checksum paths) ")"))))
              (print text))
            0)
          (print-server-error settings result)))
      (catch clojure.lang.ExceptionInfo exception
        (if (backup/invalid-output? exception)
          (usage-error (ex-message exception) dispatch)
          (throw exception))))))

(defn- props-command [args]
  (let [settings (resolve-settings args)
        result (request! settings :get "/q/props" nil nil)]
    (handle-result args settings result)))

(defn- add-command [args]
  (let [settings (resolve-settings args)
        opts (:opts args)
        dispatch (:dispatch args)
        zone (resolve-zone settings)
        tz (str zone)
        body (body-from-args args dispatch)
        tags (parse-tags (:tag opts))
        kind (if (= ["checkpoint"] dispatch)
               :checkpoint
               (or (parse-kind (:kind opts) dispatch) :entry))
        at (if (:at opts) (parse-at (:at opts) zone) (Instant/now))
        explicit-id (parse-id (:id opts) dispatch)
        log-id (or explicit-id (qid/uuid-v7))
        props (when (contains? opts :props)
                (parse-props (:props opts)))
        entry (cond-> {:log/id log-id
                       :log/at (Date/from at)
                       :log/tz tz
                       :log/kind kind
                       :log/body body}
                (seq tags) (assoc :log/tags tags)
                props (assoc :log/props props))
        result (request! settings :post "/cmd/log" nil entry)]
    (if (and (not (:ok result)) (http/retryable-failure? result))
      (spool-add-failure entry result)
      (handle-result args settings result))))

(defn- checkpoint-command [args]
  (add-command args))

(def ^:private sync-batch-size 100)

(defn- print-spool-load-error [outcome]
  (binding [*out* *err*]
    (if-let [line (:line outcome)]
      (println (str "Error: spool line " line ": " (:error outcome)))
      (println (str "Error: " (:error outcome)))))
  1)

(defn- print-sync-failure [settings result]
  (cond
    (= :connection (:kind result))
    (binding [*out* *err*]
      (println (str "Error: sync failed: could not reach " (base-url settings) ": "
                    (error-detail (:error result))))
      (println "Remaining spool entries were preserved. Run \"qs sync\" again."))

    (contains? #{401 403} (:status result))
    (do
      (print-auth-error result)
      (binding [*out* *err*]
        (println "Remaining spool entries were preserved. Run \"qs sync\" again.")))

    :else
    (binding [*out* *err*]
      (println (str "Error: sync failed (HTTP " (:status result) "): "
                    (error-detail (:error result))))
      (when-let [details (some-> (:error result) :details)]
        (when (seq details)
          (println (str "Details: " (pr-str details)))))
      (println "Remaining spool entries were preserved. Run \"qs sync\" again.")))
  1)

(defn- sync-command [args]
  (let [settings (resolve-settings args)
        status? (boolean (get-in args [:opts :status]))
        loaded (spool/read-spool *env*)]
    (cond
      (not (:ok loaded))
      (print-spool-load-error loaded)

      status?
      (print-output args settings {:path (:path loaded)
                                   :pending (count (:entries loaded))})

      :else
      (let [entries (:entries loaded)]
        (if (empty? entries)
          (print-output args settings {:inserted 0 :skipped 0 :pending 0})
          (loop [remaining (vec entries) inserted 0 skipped 0]
            (let [batch (vec (take sync-batch-size remaining))
                  result (request! settings :post "/cmd/logs" nil batch)
                  data (:data result)]
              (if-not (:ok result)
                (print-sync-failure settings result)
                (let [inserted (+ inserted (or (:inserted data) 0))
                      skipped (+ skipped (or (:skipped data) 0))
                      remaining (vec (drop (count batch) remaining))
                      rewrite (spool/rewrite! *env* remaining)]
                  (if-not (:ok rewrite)
                    (print-spool-load-error rewrite)
                    (if (empty? remaining)
                      (print-output args settings
                                    {:inserted inserted :skipped skipped :pending 0})
                      (recur remaining inserted skipped))))))))))))

(defn- focus-command [args]
  (let [settings (resolve-settings args)
        opts (:opts args)
        dispatch (:dispatch args)
        zone (resolve-zone settings)
        clear? (:clear opts)
        text (focus-text args dispatch)
        day (if-let [day (:day opts)]
              (parse-day day dispatch)
              (str (ZonedDateTime/.toLocalDate (Instant/.atZone (Instant/now) zone))))
        input (cond-> {:day/key day
                       :day/tz (str zone)}
                clear? (assoc :day/focus nil)
                (not clear?) (assoc :day/focus text))
        result (request! settings :post "/cmd/day-focus" nil input)]
    (handle-result args settings result)))

(defn- today-command [args]
  (let [settings (resolve-settings args)
        zone (resolve-zone settings)
        query {"tz" (str zone)
               "include-retroactive" (if (:no-retroactive (:opts args)) "false" "true")}
        result (request! settings :get "/q/today" query nil)]
    (handle-result args settings result)))

(defn- day-command [args]
  (let [settings (resolve-settings args)
        dispatch (:dispatch args)
        zone (resolve-zone settings)
        day (day-from-args args dispatch)
        query {"tz" (str zone)
               "include-retroactive" (if (:no-retroactive (:opts args)) "false" "true")}
        result (request! settings :get (str "/q/day/" day) query nil)]
    (handle-result args settings result)))

(defn- fetch-logs [args settings]
  (request! settings :get "/q/logs" (logs-query args settings) nil))

(defn- logs-command [args]
  (let [settings (resolve-settings args)]
    (handle-result args settings (fetch-logs args settings))))

(defn- config-show-command [args]
  (let [resolved (resolve-settings args)
        format-key (output-format resolved)]
    (case format-key
      :edn (do (println (fmt/format-config-edn resolved)) 0)
      :pretty (do (println (fmt/format-config-pretty resolved)) 0)
      (usage-error "Config output supports only pretty and edn formats"
                   (:dispatch args)))))

(defn- config-init-command [args]
  (let [force? (boolean (get-in args [:opts :force]))
        outcome (config/init-config! *env* force?)]
    (if (:ok outcome)
      (do
        (println (str (if (:updated? outcome) "Updated config file: " "Created config file: ")
                      (:path outcome)
                      " (mode 600)"))
        0)
      (do
        (binding [*out* *err*]
          (println (str "Config file already exists: " (:path outcome)))
          (println "Use \"qs config init --force\" to overwrite it."))
        2))))

(defn- grep-command [args]
  (let [settings (resolve-settings args)
        dispatch (:dispatch args)
        opts (:opts args)
        pattern (grep-pattern args dispatch)
        result (fetch-logs args settings)]
    (if (:ok result)
      (let [entries (or (:data result) [])
            tsv (or (fmt/format-tsv entries) "")
            outcome (pipe/grep-entries {:entries entries
                                        :tsv tsv
                                        :pattern pattern
                                        :ignore-case (:ignore-case opts)
                                        :fixed-strings (:fixed-strings opts)
                                        :runner *process-runner*})]
        (case (:status outcome)
          :missing (missing-tool "rg" "`qs grep`")
          :error (tool-error "rg" outcome)
          (print-output args settings (:entries outcome))))
      (handle-result args settings result))))

(defn- browse-command [args]
  (let [settings (resolve-settings args)
        opts (:opts args)
        result (fetch-logs args settings)]
    (if (:ok result)
      (let [entries (or (:data result) [])
            tsv (or (fmt/format-tsv entries) "")
            outcome (pipe/browse-entries {:entries entries
                                          :tsv tsv
                                          :multi (:multi opts)
                                          :query (:query opts)
                                          :runner *process-runner*})]
        (case (:status outcome)
          :missing (missing-tool "fzf" "`qs browse`")
          :error (tool-error "fzf" outcome)
          :cancelled 0
          (print-output args settings (:entries outcome))))
      (handle-result args settings result))))

(defn- anchor-new-command [args]
  (let [settings (resolve-settings args)
        opts (:opts args)
        dispatch (:dispatch args)
        tags (parse-tags (:tag opts))
        desigs (anchor-desig-inputs opts dispatch)
        body (cond-> {}
               (seq tags) (assoc :anchor/tags tags)
               (seq desigs) (assoc :desigs desigs))
        result (request! settings :post "/cmd/anchor" nil body)]
    (handle-result args settings result)))

(defn- anchor-ls-command [args]
  (let [settings (resolve-settings args)
        opts (:opts args)
        dispatch (:dispatch args)
        status (parse-anchor-status (:status opts) dispatch)
        tag (parse-single-tag (:tag opts) dispatch)
        limit (when (contains? opts :limit)
                (parse-limit (:limit opts) dispatch))
        query (compact-query {"status" (some-> status name)
                              "tag" tag
                              "limit" (some-> limit str)})
        result (request! settings :get "/q/anchors" query nil)]
    (if (:ok result)
      (let [format-key (output-format settings)
            data (:data result)
            data (if (and (vector? data) (not= :edn format-key))
                   {:anchors data}
                   data)]
        (print-output args settings data))
      (print-server-error settings result))))

(defn- anchor-show-command [args]
  (let [settings (resolve-settings args)
        dispatch (:dispatch args)
        sign (required-value args :sign "An anchor sign or UUID is required" dispatch)
        anchor-id (resolve-anchor-id! settings sign)
        result (request! settings :get (str "/q/anchors/" anchor-id) nil nil)]
    (handle-result args settings result)))

(defn- anchor-desig-add-command [args]
  (let [settings (resolve-settings args)
        dispatch (:dispatch args)
        sign (required-value args :anchor "An anchor sign or UUID is required" dispatch)
        [scheme value] (desig-option (:opts args) dispatch)
        primary? (boolean (get-in args [:opts :primary]))
        anchor-id (resolve-anchor-id! settings sign)
        input (cond-> {:desig/target anchor-id
                       :desig/scheme scheme
                       :desig/value value}
                primary? (assoc :desig/primary? true))
        result (request! settings :post "/cmd/desig" nil input)]
    (handle-result args settings result)))

(defn- anchor-desig-id-command [args endpoint]
  (let [settings (resolve-settings args)
        dispatch (:dispatch args)
        desig-id (required-uuid (get-in args [:opts :desig])
                                "A designation UUID is required" dispatch)
        result (request! settings :post endpoint nil {:desig/id desig-id})]
    (handle-result args settings result)))

(defn- anchor-desig-primary-command [args]
  (anchor-desig-id-command args "/cmd/desig/primary"))

(defn- anchor-desig-retire-command [args]
  (anchor-desig-id-command args "/cmd/desig/retire"))

(defn- anchor-lifecycle-command [args endpoint]
  (let [settings (resolve-settings args)
        dispatch (:dispatch args)
        sign (required-value args :sign "An anchor sign or UUID is required" dispatch)
        anchor-id (resolve-anchor-id! settings sign)
        result (request! settings :post endpoint nil {:anchor/id anchor-id})]
    (handle-result args settings result)))

(defn- anchor-archive-command [args]
  (anchor-lifecycle-command args "/cmd/anchor/archive"))

(defn- anchor-unarchive-command [args]
  (anchor-lifecycle-command args "/cmd/anchor/unarchive"))

(defn- anchor-merge-command [args]
  (let [settings (resolve-settings args)
        dispatch (:dispatch args)
        source (required-value args :source "A source anchor sign or UUID is required" dispatch)
        target (required-value args :target "A target anchor sign or UUID is required" dispatch)
        source-id (resolve-anchor-id! settings source)
        target-id (resolve-anchor-id! settings target)
        result (request! settings :post "/cmd/anchor/merge" nil
                         {:source-id source-id
                          :target-id target-id})]
    (handle-result args settings result)))

(defn- ref-resolve-only-command [args settings sign scheme]
  (let [query (compact-query {"sign" sign
                              "scheme" (some-> scheme name)})
        result (request! settings :get "/q/resolve" query nil)]
    (if (:ok result)
      (if (resolution-successful? (:data result))
        (handle-result args settings result)
        (print-resolution-failure sign (:data result)))
      (print-server-error settings result))))

(defn- ref-command [args]
  (let [settings (resolve-settings args)
        opts (:opts args)
        dispatch (:dispatch args)
        sign (required-value args :sign "A sign or anchor UUID is required" dispatch)
        scheme (parse-scheme (:scheme opts) dispatch)
        day (when (:day opts)
              (parse-day (:day opts) dispatch))
        limit (when (contains? opts :limit)
                (parse-limit (:limit opts) dispatch))
        include-absorbed (parse-boolean-option (:include-absorbed opts)
                                               "--include-absorbed"
                                               dispatch)]
    (if (:resolve-only opts)
      (ref-resolve-only-command args settings sign scheme)
      (let [id (try-uuid sign)
            query (compact-query {"sign" (when-not id sign)
                                  "id" (some-> id str)
                                  "scheme" (some-> scheme name)
                                  "day" day
                                  "limit" (some-> limit str)
                                  "include-absorbed" (when (some? include-absorbed)
                                                       (str include-absorbed))})
            result (request! settings :get "/q/refs" query nil)]
        (handle-result args settings result)))))

(defn- dispatch-error [data]
  (binding [*out* *err*]
    (println (str/trim (cli/format-command-error data))))
  2)

(def ^:private common-options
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

(def ^:private log-query-options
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
   :limit {:coerce :string
           :desc "Maximum number of logs"
           :ref "<n>"}})

(def ^:private logs-options
  (assoc log-query-options
         :text {:coerce :string
                :desc "Full-text search in log bodies"
                :ref "<text>"}))

(def ^:private grep-options
  (merge log-query-options
         {:pattern {:positional true
                    :coerce :string
                    :desc "Regular expression or fixed string to match"
                    :ref "<pattern>"}
          :ignore-case {:alias :i
                        :coerce :boolean
                        :desc "Ignore case (rg -i)"}
          :fixed-strings {:alias :F
                          :coerce :boolean
                          :desc "Treat pattern as a fixed string (rg -F)"}}))

(def ^:private browse-options
  (merge logs-options
         {:multi {:alias :m
                  :coerce :boolean
                  :desc "Allow selecting multiple rows"}
          :query {:coerce :string
                  :desc "Initial fzf query"
                  :ref "<query>"}}))

(def ^:private anchor-sign-options
  {:sign {:positional true
          :coerce :string
          :desc "Anchor sign or UUID"
          :ref "<sign-or-id>"}})

(def ^:private anchor-merge-options
  {:source {:positional true
            :coerce :string
            :desc "Source anchor sign or UUID"
            :ref "<source-sign-or-id>"}
   :target {:positional true
            :coerce :string
            :desc "Target anchor sign or UUID"
            :ref "<target-sign-or-id>"}})

(def ^:private desig-id-options
  {:desig {:positional true
           :coerce :string
           :desc "Designation UUID"
           :ref "<uuid>"}})

(def ^:private anchor-new-options
  {:desig {:positional true
           :coerce []
           :desc "Initial designation; @value is a handle, otherwise a code"
           :ref "<designation>"}
   :handle {:coerce :string
            :desc "Initial handle designation"
            :ref "<handle>"}
   :code {:coerce :string
          :desc "Initial code designation"
          :ref "<code>"}
   :label {:coerce :string
           :desc "Initial label designation"
           :ref "<label>"}
   :nick {:coerce :string
          :desc "Initial nick designation"
          :ref "<nick>"}
   :uri {:coerce :string
         :desc "Initial URI designation"
         :ref "<uri>"}
   :tag {:alias :t
         :coerce []
         :desc "Anchor tag (repeatable; comma-separated values allowed)"
         :ref "<tag>"}})

(def ^:private anchor-ls-options
  {:status {:coerce :string
            :desc "Anchor status filter"
            :ref "<active|archived|merged|all>"}
   :tag {:alias :t
         :coerce :string
         :desc "Filter by exactly one tag"
         :ref "<tag>"}
   :limit {:coerce :string
           :desc "Maximum number of anchors"
           :ref "<n>"}})

(def ^:private anchor-desig-add-options
  {:anchor {:positional true
            :coerce :string
            :desc "Anchor sign or UUID"
            :ref "<sign-or-id>"}
   :code {:coerce :string
          :desc "Code designation value"
          :ref "<value>"}
   :handle {:coerce :string
            :desc "Handle designation value"
            :ref "<value>"}
   :label {:coerce :string
           :desc "Label designation value"
           :ref "<value>"}
   :nick {:coerce :string
          :desc "Nick designation value"
          :ref "<value>"}
   :uri {:coerce :string
         :desc "URI designation value"
         :ref "<value>"}
   :primary {:coerce :boolean
             :desc "Make the new designation primary for its scheme"}})

(def ^:private ref-options
  {:sign {:positional true
          :coerce :string
          :desc "Anchor sign or UUID"
          :ref "<sign-or-id>"}
   :scheme {:coerce :string
            :desc "Designation scheme for sign interpretation"
            :ref "<code|handle|label|nick|uri>"}
   :day {:coerce :string
         :desc "Filter logs to a day"
         :ref "<YYYY-MM-DD>"}
   :limit {:coerce :string
           :desc "Maximum number of referenced logs"
           :ref "<n>"}
   :include-absorbed {:coerce :string
                      :desc "Include absorbed anchors (true|false)"
                      :ref "<true|false>"}
   :resolve-only {:coerce :boolean
                  :desc "Only resolve the sign and print the anchor identity"}})

(def ^:private command-table
  [{:cmds []
    :doc "Quicksilver command-line client"
    :epilog ["Examples:"
             "  qs health"
             "  qs whoami"
             "  qs export -o backup.edn"
             "  qs add \"first log\" -t qs,m2"
             "  qs sync --status"
             "  qs config init"
             "  qs grep \"부분일치\""
             "  qs browse --format edn"]}
   {:cmds ["health"]
    :doc "Check server health"
    :fn health-command
    :restrict true
    :restrict-args true}
   {:cmds ["whoami"]
    :doc "Show the authenticated token identity"
    :fn whoami-command
    :restrict true
    :restrict-args true}
   {:cmds ["stats"]
    :doc "Show stored log and day counts"
    :fn stats-command
    :restrict true
    :restrict-args true}
   {:cmds ["export"]
    :doc "Export a lossless EDN snapshot (requires admin access)"
    :fn export-command
    :restrict true
    :restrict-args true
    :spec {:out {:alias :o
                 :coerce :string
                 :desc "Write the snapshot and .sha256 sidecar instead of printing EDN"
                 :ref "<path>"}
           :force {:coerce :boolean
                   :desc "Overwrite existing regular files when using --out"}}}
   {:cmds ["sync"]
    :doc "Flush spooled log entries to the server"
    :fn sync-command
    :restrict true
    :restrict-args true
    :spec {:status {:coerce :boolean
                    :desc "Show the spool path and pending count without sending"}}}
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
    :restrict-args true}
   {:cmds ["config"]
    :doc "Show effective configuration"
    :fn config-show-command
    :restrict true
    :restrict-args true}
   {:cmds ["config" "show"]
    :doc "Show effective configuration"
    :fn config-show-command
    :restrict true
    :restrict-args true}
   {:cmds ["config" "init"]
    :doc "Create a commented config.edn template"
    :fn config-init-command
    :restrict true
    :restrict-args true
    :spec {:force {:coerce :boolean
                   :desc "Overwrite an existing config file"}}}
   {:cmds ["grep"]
    :doc "Filter logs with ripgrep"
    :fn grep-command
    :args->opts [:pattern]
    :repeated-opts true
    :restrict true
    :spec grep-options}
   {:cmds ["browse"]
    :doc "Browse logs interactively with fzf"
    :fn browse-command
    :repeated-opts true
    :restrict true
    :restrict-args true
    :spec browse-options}
   {:cmds ["anchor" "new"]
    :doc "Create an anchor with initial designations"
    :fn anchor-new-command
    :args->opts (repeat :desig)
    :repeated-opts true
    :restrict true
    :spec anchor-new-options}
   {:cmds ["anchor" "ls"]
    :doc "List anchors"
    :fn anchor-ls-command
    :restrict true
    :restrict-args true
    :spec anchor-ls-options}
   {:cmds ["anchor" "show"]
    :doc "Show an anchor and its designations"
    :fn anchor-show-command
    :args->opts [:sign]
    :restrict true
    :restrict-args true
    :spec anchor-sign-options}
   {:cmds ["anchor" "desig" "add"]
    :doc "Add a designation to an anchor"
    :fn anchor-desig-add-command
    :args->opts [:anchor]
    :restrict true
    :restrict-args true
    :spec anchor-desig-add-options}
   {:cmds ["anchor" "desig" "primary"]
    :doc "Make a designation primary for its scheme"
    :fn anchor-desig-primary-command
    :args->opts [:desig]
    :restrict true
    :restrict-args true
    :spec desig-id-options}
   {:cmds ["anchor" "desig" "retire"]
    :doc "Retire a designation"
    :fn anchor-desig-retire-command
    :args->opts [:desig]
    :restrict true
    :restrict-args true
    :spec desig-id-options}
   {:cmds ["anchor" "archive"]
    :doc "Archive an anchor"
    :fn anchor-archive-command
    :args->opts [:sign]
    :restrict true
    :restrict-args true
    :spec anchor-sign-options}
   {:cmds ["anchor" "unarchive"]
    :doc "Unarchive an anchor"
    :fn anchor-unarchive-command
    :args->opts [:sign]
    :restrict true
    :restrict-args true
    :spec anchor-sign-options}
   {:cmds ["anchor" "merge"]
    :doc "Merge a source anchor into a target anchor"
    :fn anchor-merge-command
    :args->opts [:source :target]
    :restrict true
    :restrict-args true
    :spec anchor-merge-options}
   {:cmds ["ref"]
    :doc "Find logs that mention an anchor or designation"
    :fn ref-command
    :args->opts [:sign]
    :restrict true
    :restrict-args true
    :spec ref-options}])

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
        (cond
          (= ::halt (:type data))
          (:code data)

          (= ::usage-error (:type data))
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
            1))))))

(defn -main [& args]
  (let [exit-code (run args)]
    (flush)
    (binding [*out* *err*]
      (flush))
    (System/exit exit-code)))
