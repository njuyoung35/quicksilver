(ns quicksilver.cli.cmd.log
  "Log, day, spool, and log browsing commands."
  (:require [clojure.string :as str]
            [quicksilver.cli.format :as fmt]
            [quicksilver.cli.http :as http]
            [quicksilver.cli.opts :as opts]
            [quicksilver.cli.pipe :as pipe]
            [quicksilver.cli.spool :as spool]
            [quicksilver.id.api :as qid])
  (:import [java.time Instant ZonedDateTime]
           [java.util Date]))

(def ^:dynamic *process-runner*
  "External process runner for grep/browse. Bound in tests."
  pipe/run-command)

(defn- tags-query [tags]
  (when (seq tags)
    (str/join ","
              (map #(str/replace (str %) #"^:" "")
                   (sort-by str tags)))))

(defn- parse-kind [value dispatch]
  (when-not (nil? value)
    (case (str/lower-case (str/replace (str value) #"^:" ""))
      "entry" :entry
      "checkpoint" :checkpoint
      (opts/usage-error "Invalid --kind: expected entry or checkpoint" dispatch))))

(defn- parse-axis [value dispatch]
  (when-not (nil? value)
    (case (str/lower-case (str value))
      "valid" :valid
      "recorded" :recorded
      (opts/usage-error "Invalid --axis: expected valid or recorded" dispatch))))

(defn- stdin-body [dispatch]
  (let [body (str/trim (slurp *in*))]
    (when (str/blank? body)
      (opts/usage-error "No body provided on standard input" dispatch))
    body))

(defn- body-from-args [args dispatch]
  (let [words (vec (concat (or (get-in args [:opts :body]) [])
                           (:args args)))]
    (cond
      (= ["-"] words)
      (stdin-body dispatch)

      (empty? words)
      (if (some? (System/console))
        (opts/usage-error "No body provided; pass text, use -, or pipe stdin" dispatch)
        (stdin-body dispatch))

      :else
      (let [body (str/join " " words)]
        (when (str/blank? body)
          (opts/usage-error "Body must not be blank" dispatch))
        body))))

(defn- focus-text [args dispatch]
  (let [opts (:opts args)
        clear? (:clear opts)
        words (vec (concat (or (get-in args [:opts :text]) [])
                           (:args args)))]
    (when (and clear? (seq words))
      (opts/usage-error "Cannot combine --clear with focus text" dispatch))
    (cond
      clear? nil
      (empty? words) (opts/usage-error "Focus text is required unless --clear is used" dispatch)
      :else (let [text (str/join " " words)]
              (when (str/blank? text)
                (opts/usage-error "Focus text must not be blank" dispatch))
              text))))

(defn- day-from-args [args dispatch]
  (let [opts (:opts args)
        words (vec (remove nil? (concat (when-let [day (:day opts)] [day])
                                        (:args args))))
        day (first words)]
    (cond
      (nil? day) (opts/usage-error "Day is required (YYYY-MM-DD)" dispatch)
      (next words) (opts/usage-error "Expected exactly one day argument" dispatch)
      :else (opts/parse-day day dispatch))))

(defn- grep-pattern [args dispatch]
  (let [pattern (str/join " "
                          (remove nil?
                                  (concat (when-let [pattern (:pattern (:opts args))]
                                            [pattern])
                                          (:args args))))]
    (when (str/blank? pattern)
      (opts/usage-error "Pattern is required" dispatch))
    pattern))

(defn- logs-query [args settings]
  (let [opts (:opts args)
        dispatch (:dispatch args)
        zone (opts/resolve-zone settings)
        axis (parse-axis (:axis opts) dispatch)
        from (when (:from opts)
               (str (opts/parse-at (:from opts) zone)))
        to (when (:to opts)
             (str (opts/parse-at (:to opts) zone)))
        tags (opts/parse-tags (:tag opts))
        limit (opts/setting-value settings :limit)]
    (opts/compact-query {"axis" (some-> axis name)
                         "from" from
                         "to" to
                         "tags" (tags-query tags)
                         "text" (:text opts)
                         "limit" (some-> limit str)})))

(defn- spool-add-failure [entry result]
  (let [outcome (spool/append! opts/*env* entry)]
    (binding [*out* *err*]
      (println (str "Server unavailable: " (opts/error-detail (:error result))))
      (if (:ok outcome)
        (do
          (println (str "Spooled log entry " (:log/id entry) " at " (:path outcome)))
          (println "Run \"qs sync\" when the server is available."))
        (println (str "Error: could not write spool: " (:error outcome)))))
    (if (:ok outcome) 3 1)))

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

(defn- stats-command [args]
  (let [settings (opts/resolve-settings args)
        result (opts/request! settings :get "/sys/stats" nil nil)]
    (opts/handle-result args settings result)))

(defn- props-command [args]
  (let [settings (opts/resolve-settings args)
        result (opts/request! settings :get "/q/props" nil nil)]
    (opts/handle-result args settings result)))

(defn- add-command [args]
  (let [settings (opts/resolve-settings args)
        opts (:opts args)
        dispatch (:dispatch args)
        zone (opts/resolve-zone settings)
        tz (str zone)
        body (body-from-args args dispatch)
        tags (opts/parse-tags (:tag opts))
        kind (if (= ["checkpoint"] dispatch)
               :checkpoint
               (or (parse-kind (:kind opts) dispatch) :entry))
        at (if (:at opts) (opts/parse-at (:at opts) zone) (Instant/now))
        explicit-id (opts/parse-id (:id opts) dispatch)
        log-id (or explicit-id (qid/uuid-v7))
        props (when (contains? opts :props)
                (opts/parse-props (:props opts)))
        entry (cond-> {:log/id log-id
                       :log/at (Date/from at)
                       :log/tz tz
                       :log/kind kind
                       :log/body body}
                (seq tags) (assoc :log/tags tags)
                props (assoc :log/props props))
        result (opts/request! settings :post "/cmd/log" nil entry)]
    (if (and (not (:ok result)) (http/retryable-failure? result))
      (spool-add-failure entry result)
      (opts/handle-result args settings result))))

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
      (println (str "Error: sync failed: could not reach " (opts/base-url settings) ": "
                    (opts/error-detail (:error result))))
      (println "Remaining spool entries were preserved. Run \"qs sync\" again."))

    (contains? #{401 403} (:status result))
    (do
      (opts/print-auth-error result)
      (binding [*out* *err*]
        (println "Remaining spool entries were preserved. Run \"qs sync\" again.")))

    :else
    (binding [*out* *err*]
      (println (str "Error: sync failed (HTTP " (:status result) "): "
                    (opts/error-detail (:error result))))
      (when-let [details (some-> (:error result) :details)]
        (when (seq details)
          (println (str "Details: " (pr-str details)))))
      (println "Remaining spool entries were preserved. Run \"qs sync\" again.")))
  1)

(defn- sync-command [args]
  (let [settings (opts/resolve-settings args)
        status? (boolean (get-in args [:opts :status]))
        loaded (spool/read-spool opts/*env*)]
    (cond
      (not (:ok loaded))
      (print-spool-load-error loaded)

      status?
      (opts/print-output args settings {:path (:path loaded)
                                        :pending (count (:entries loaded))})

      :else
      (let [entries (:entries loaded)]
        (if (empty? entries)
          (opts/print-output args settings {:inserted 0 :skipped 0 :pending 0})
          (loop [remaining (vec entries) inserted 0 skipped 0]
            (let [batch (vec (take sync-batch-size remaining))
                  result (opts/request! settings :post "/cmd/logs" nil batch)
                  data (:data result)]
              (if-not (:ok result)
                (print-sync-failure settings result)
                (let [inserted (+ inserted (or (:inserted data) 0))
                      skipped (+ skipped (or (:skipped data) 0))
                      remaining (vec (drop (count batch) remaining))
                      rewrite (spool/rewrite! opts/*env* remaining)]
                  (if-not (:ok rewrite)
                    (print-spool-load-error rewrite)
                    (if (empty? remaining)
                      (opts/print-output args settings
                                         {:inserted inserted :skipped skipped :pending 0})
                      (recur remaining inserted skipped))))))))))))

(defn- focus-command [args]
  (let [settings (opts/resolve-settings args)
        opts (:opts args)
        dispatch (:dispatch args)
        zone (opts/resolve-zone settings)
        clear? (:clear opts)
        text (focus-text args dispatch)
        day (if-let [day (:day opts)]
              (opts/parse-day day dispatch)
              (str (ZonedDateTime/.toLocalDate (Instant/.atZone (Instant/now) zone))))
        input (cond-> {:day/key day
                       :day/tz (str zone)}
                clear? (assoc :day/focus nil)
                (not clear?) (assoc :day/focus text))
        result (opts/request! settings :post "/cmd/day-focus" nil input)]
    (opts/handle-result args settings result)))

(defn- today-command [args]
  (let [settings (opts/resolve-settings args)
        zone (opts/resolve-zone settings)
        query {"tz" (str zone)
               "include-retroactive" (if (:no-retroactive (:opts args)) "false" "true")}
        result (opts/request! settings :get "/q/today" query nil)]
    (opts/handle-result args settings result)))

(defn- day-command [args]
  (let [settings (opts/resolve-settings args)
        dispatch (:dispatch args)
        zone (opts/resolve-zone settings)
        day (day-from-args args dispatch)
        query {"tz" (str zone)
               "include-retroactive" (if (:no-retroactive (:opts args)) "false" "true")}
        result (opts/request! settings :get (str "/q/day/" day) query nil)]
    (opts/handle-result args settings result)))

(defn- fetch-logs [args settings]
  (opts/request! settings :get "/q/logs" (logs-query args settings) nil))

(defn- logs-command [args]
  (let [settings (opts/resolve-settings args)]
    (opts/handle-result args settings (fetch-logs args settings))))

(defn- grep-command [args]
  (let [settings (opts/resolve-settings args)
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
          (opts/print-output args settings (:entries outcome))))
      (opts/handle-result args settings result))))

(defn- browse-command [args]
  (let [settings (opts/resolve-settings args)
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
          (opts/print-output args settings (:entries outcome))))
      (opts/handle-result args settings result))))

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

(def commands
  "Command descriptors for log and day operations."
  [{:cmds ["stats"]
    :doc "Show stored log and day counts"
    :fn stats-command
    :restrict true
    :restrict-args true}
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
    :spec browse-options}])
