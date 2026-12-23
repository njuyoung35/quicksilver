(ns quicksilver.cli.format
  "Pure output formatters for the Quicksilver CLI."
  (:require [clojure.string :as str]
            [quicksilver.cli.config :as config])
  (:import [java.time Instant ZoneId ZonedDateTime]
           [java.time.format DateTimeFormatter]
           [java.util Date Locale]))

(def ^:private clock-formatter
  (DateTimeFormatter/ofPattern "HH:mm" Locale/ROOT))

(defn- keyword-name [value]
  (if (keyword? value)
    (subs (str value) 1)
    (str value)))

(defn- ->instant [value]
  (cond
    (instance? Instant value) value
    (instance? Date value) (Instant/ofEpochMilli (inst-ms value))
    (string? value) (Instant/parse value)
    :else (throw (ex-info "Unsupported instant value" {:value value}))))

(defn- local-zone [tz]
  (if (str/blank? tz)
    (ZoneId/systemDefault)
    (ZoneId/of (str tz))))

(defn- zoned-time [instant tz]
  (Instant/.atZone (->instant instant) (local-zone tz)))

(defn- local-day [instant tz]
  (str (ZonedDateTime/.toLocalDate (zoned-time instant tz))))

(defn- local-clock [instant tz]
  (DateTimeFormatter/.format clock-formatter (zoned-time instant tz)))

(defn- epoch-ms [instant]
  (when instant
    (Instant/.toEpochMilli (->instant instant))))

(defn- timeline-key [entry]
  [(or (epoch-ms (:log/at entry)) 0)
   (or (epoch-ms (:log/sys-at entry)) 0)
   (str (:log/id entry))])

(defn- sort-by-timeline [entries]
  (sort-by timeline-key entries))

(defn- sorted-tags [tags]
  (sort-by keyword-name tags))

(defn- pretty-tags [tags]
  (when (seq tags)
    (str " "
         (str/join " " (map #(str "#" (keyword-name %)) (sorted-tags tags))))))

(defn- retroactive-day [{:log/keys [at sys-at tz]}]
  (when (and at sys-at tz)
    (let [recorded (local-day sys-at tz)]
      (when (not= (local-day at tz) recorded)
        recorded))))

(defn- log-line
  [{:log/keys [at body kind tags tz] :as entry}
   {:keys [view-zone include-day?]}]
  (let [clock (local-clock at tz)
        display-time (if include-day? (str (local-day at tz) " " clock) clock)
        different-zone? (and view-zone (not= tz view-zone))
        kind-marker (when (= :checkpoint kind) "[checkpoint] ")
        recorded-day (retroactive-day entry)]
    (str "["
         display-time
         "] "
         (when kind-marker kind-marker)
         body
         (pretty-tags tags)
         (when different-zone? (str " (" tz ")"))
         (when recorded-day (str " (recorded " recorded-day ")")))))

(defn- section [title entries options]
  (when (seq entries)
    (str title ":\n"
         (str/join "\n" (map #(str "  " (log-line % options)) entries)))))

(defn- day-view? [data]
  (and (map? data)
       (contains? data :entries)
       (contains? data :checkpoints)))

(defn- append-data? [data]
  (and (map? data)
       (contains? data :inserted)
       (contains? data :skipped)))

(defn- health-data? [data]
  (and (map? data) (contains? data :status)))

(defn- stats-data? [data]
  (and (map? data)
       (contains? data :logs)
       (contains? data :days)))

(defn- sync-data? [data]
  (and (map? data)
       (contains? data :inserted)
       (contains? data :skipped)
       (contains? data :pending)))

(defn- spool-status? [data]
  (and (map? data)
       (contains? data :path)
       (contains? data :pending)))

(defn- log-entry? [data]
  (and (map? data)
       (contains? data :log/body)
       (contains? data :log/kind)))

(defn- log-list? [data]
  (and (vector? data) (every? log-entry? data)))

(defn- day-focus? [data]
  (and (map? data) (contains? data :day/key)))

(defn- props-data? [data]
  (and (map? data)
       (every? (fn [[k v]]
                 (and (keyword? k)
                      (map? v)
                      (contains? v :count)
                      (contains? v :types)))
               data)))

(defn- whoami-data? [data]
  (and (map? data)
       (contains? data :auth/mode)
       (contains? data :token/id)
       (contains? data :token/role)))

(defn- resolved-config? [data]
  (and (map? data)
       (contains? data :path)
       (contains? data :exists?)
       (map? (:settings data))))

(defn- pretty-day-view [{:keys [day zone-id focus entries checkpoints retroactive-recorded]}]
  (let [view-zone (or zone-id (str (ZoneId/systemDefault)))
        options {:view-zone view-zone}]
    (str/join "\n"
              (remove nil?
                      [(str "Day: " day (when zone-id (str " (" zone-id ")")))
                       (str "Focus: " (if (str/blank? focus) "-" focus))
                       (section "Entries" entries options)
                       (section "Checkpoints"
                                checkpoints
                                (assoc options :view-zone view-zone))
                       (section "Retroactive recorded"
                                retroactive-recorded
                                (assoc options :include-day? true))]))))

(defn- pretty-logs [entries]
  (if (seq entries)
    (str/join "\n" (map #(log-line % {:include-day? true}) entries))
    "no logs"))

(defn- pretty-append [{:keys [inserted skipped entries]}]
  (let [summary (str "inserted " (or inserted 0) ", skipped " (or skipped 0))
        detail (map (fn [entry]
                      (str "  " (log-line entry {:include-day? true})
                           "\n  id: " (:log/id entry)))
                    entries)]
    (str/join "\n" (concat [summary] detail))))

(defn- pretty-health [{:keys [status]}]
  (str "health: " (if (nil? status) "unknown" (keyword-name status))))

(defn- pretty-stats [{:keys [logs days]}]
  (str "logs: " (or logs 0) ", days: " (or days 0)))

(defn- pretty-sync [{:keys [inserted skipped pending]}]
  (str "inserted " (or inserted 0)
       ", skipped " (or skipped 0)
       ", pending " (or pending 0)))

(defn- pretty-spool-status [{:keys [path pending]}]
  (str "spool: " path "\n"
       "pending: " (or pending 0)))

(defn- pretty-props [data]
  (if (empty? data)
    "props: none"
    (str/join "\n"
              (map (fn [[prop-key prop-value]]
                     (let [types (when (seq (:types prop-value))
                                   (str " types={"
                                        (str/join ", "
                                                  (map (fn [[type-key amount]]
                                                         (str (keyword-name type-key) "=" amount))
                                                       (sort-by (comp keyword-name key) (:types prop-value))))
                                        "}"))]
                       (str (keyword-name prop-key)
                            " count=" (:count prop-value)
                            types)))
                   (sort-by (comp keyword-name key) data)))))

(defn- pretty-focus [data]
  (let [day (get data :day/key)
        focus (get data :day/focus)
        tz (get data :day/tz)
        suffix (str " (day " day (when tz (str ", tz " tz)) ")")]
    (if (or (not (contains? data :day/focus)) (str/blank? focus))
      (str "focus cleared" suffix)
      (str "focus: " focus suffix))))

(defn- pretty-whoami [data]
  (let [mode (:auth/mode data)
        token-id (:token/id data)
        role (:token/role data)]
    (str "auth: " (keyword-name mode)
         ", token id: " (if (nil? token-id) "nil" (str token-id))
         ", role: " (if (nil? role) "nil" (keyword-name role)))))

(defn- config-value-text [setting value]
  (case setting
    :format (if (keyword? value) (name value) (str value))
    :limit (if (nil? value) "none" (str value))
    :token (if (nil? value) "nil" (str value))
    :url (str value)
    :tz (str value)))

(defn format-config-pretty
  "Render resolved CLI configuration with the token masked."
  [resolved]
  (let [resolved (config/mask-settings resolved)
        settings-map (:settings resolved)
        file-line (str "Config file: " (:path resolved)
                       " (" (if (:exists? resolved) "exists" "missing") ")")
        setting-lines (map (fn [setting]
                             (let [item (get settings-map setting)
                                   item-value (:value item)
                                   item-source (:source item)]
                               (str (name setting) ": "
                                    (config-value-text setting item-value)
                                    " [" (name item-source) "]")))
                           config/setting-keys)]
    (str/join "\n" (cons file-line setting-lines))))

(defn format-config-edn
  "Render resolved CLI configuration as EDN with the token masked."
  [resolved]
  (pr-str (config/mask-settings resolved)))

(defn format-pretty
  "Render data as human-friendly text."
  [data]
  (cond
    (resolved-config? data) (format-config-pretty data)
    (whoami-data? data) (pretty-whoami data)
    (day-view? data) (pretty-day-view data)
    (sync-data? data) (pretty-sync data)
    (spool-status? data) (pretty-spool-status data)
    (append-data? data) (pretty-append data)
    (health-data? data) (pretty-health data)
    (stats-data? data) (pretty-stats data)
    (props-data? data) (pretty-props data)
    (day-focus? data) (pretty-focus data)
    (log-list? data) (pretty-logs data)
    (log-entry? data) (log-line data {:include-day? true})
    :else (pr-str data)))

(defn format-edn
  "Render data as EDN for scripts."
  [data]
  (pr-str data))

(defn format-snapshot
  "Render the complete v1 snapshot as EDN with a terminating newline."
  [data]
  (when-not (and (map? data)
                 (= 1 (:version data))
                 (inst? (:exported-at data))
                 (vector? (:logs data))
                 (vector? (:days data)))
    (throw (ex-info "Invalid /sys/export response: expected a v1 snapshot map" {})))
  (binding [*print-length* nil
            *print-level* nil
            *print-meta* false
            *print-dup* false
            *print-readably* true]
    (str (format-edn data) "\n")))

(defn- single-line [body]
  (str/replace (str body) #"\r\n|\r|\n|\t" " "))

(defn- tsv-tags [tags]
  (str/join "," (map keyword-name (sorted-tags tags))))

(defn- tsv-row [{:log/keys [day at kind tags body id tz]}]
  (str/join "\t"
            [(or day (local-day at tz))
             (local-clock at tz)
             (keyword-name kind)
             (tsv-tags tags)
             (single-line body)
             (str id)]))

(defn- tsv-entries [entries]
  (str/join "\n" (map tsv-row entries)))

(defn format-tsv
  "Render log records as tab-separated rows.

  Returns nil when the response is not log-shaped."
  [data]
  (cond
    (day-view? data)
    (tsv-entries (sort-by-timeline
                  (concat (:entries data)
                          (:checkpoints data)
                          (:retroactive-recorded data))))

    (append-data? data)
    (tsv-entries (:entries data))

    (log-list? data)
    (tsv-entries data)

    (log-entry? data)
    (tsv-row data)

    :else nil))
