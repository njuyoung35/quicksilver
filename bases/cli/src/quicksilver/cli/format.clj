(ns quicksilver.cli.format
  "Pure output formatters for the Quicksilver CLI."
  (:require [clojure.math :as math]
            [clojure.string :as str]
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

(defn- single-line [body]
  (str/replace (str body) #"\r\n|\r|\n|\t" " "))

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

(defn- anchor? [data]
  (and (map? data)
       (contains? data :anchor/id)
       (contains? data :anchor/status)))

(defn- desig? [data]
  (and (map? data)
       (contains? data :desig/id)
       (contains? data :desig/scheme)))

(defn- anchor-detail? [data]
  (and (map? data)
       (anchor? (:anchor data))
       (contains? data :desigs)))

(defn- anchor-list-map? [data]
  (and (map? data)
       (contains? data :anchors)
       (vector? (:anchors data))
       (every? anchor? (:anchors data))))

(defn- anchor-list-vector? [data]
  (and (vector? data)
       (seq data)
       (every? anchor? data)))

(defn- refs-data? [data]
  (and (map? data)
       (contains? data :logs)
       (contains? data :resolution)))

(defn- resolution? [data]
  (and (map? data)
       (contains? data :status)
       (contains? data :anchor)
       (contains? data :via)
       (contains? data :redirect-chain)))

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

(defn- ttt-record? [data]
  (and (map? data)
       (contains? data :ttt/target)
       (contains? data :ttt/state)))

(defn- horizon-data? [data]
  (and (map? data)
       (contains? data :lens)
       (contains? data :summary)
       (vector? (:items data))))

(defn- ttt-queue-data? [data]
  (and (map? data)
       (contains? data :as-of)
       (contains? data :count)
       (vector? (:items data))))

(defn- ttt-tick-data? [data]
  (and (map? data)
       (contains? data :mode)
       (contains? data :checked)
       (contains? data :transitioned)
       (contains? data :extended)
       (vector? (:items data))))

(defn- recompute-data? [data]
  (and (map? data)
       (contains? data :scanned)
       (contains? data :updated)))

(defn- evt-record? [data]
  (and (map? data)
       (contains? data :evt/id)
       (contains? data :evt/kind)))

(defn- evt-list? [data]
  (and (map? data)
       (contains? data :events)
       (vector? (:events data))
       (contains? data :count)))

(defn- evt-append? [data]
  (and (map? data)
       (contains? data :inserted)
       (contains? data :skipped)
       (contains? data :events)))

(defn- evt-gc? [data]
  (and (map? data)
       (contains? data :mode)
       (contains? data :scanned)
       (contains? data :delete-ids)))

(defn- fixed-2 [value]
  (String/format Locale/ROOT "%.2f" (object-array [(double value)])))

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

(defn- redirect-via? [via]
  (contains? #{"retired-desig" "merged-anchor"} (keyword-name via)))

(defn- redirect-banner [resolution]
  (when (redirect-via? (:via resolution))
    (str "Redirected via " (keyword-name (:via resolution))
         " to anchor " (get-in resolution [:anchor :anchor/id]))))

(defn- desig-line [desig]
  (str (keyword-name (:desig/scheme desig))
       " " (:desig/value desig)
       (when (:desig/primary? desig) " [primary]")
       (when (:desig/retired-at desig) " [retired]")
       " (" (:desig/id desig) ")"))

(defn- pretty-anchor-line [anchor]
  (str "[" (keyword-name (:anchor/status anchor)) "] "
       (:anchor/id anchor)
       (pretty-tags (:anchor/tags anchor))
       (when-let [target (:anchor/merged-into anchor)]
         (str " -> " target))))

(defn- pretty-anchor-list [anchors]
  (if (seq anchors)
    (str/join "\n" (map pretty-anchor-line anchors))
    "no anchors"))

(defn- pretty-anchor [anchor]
  (str/join "\n"
            (remove nil?
                    [(str "Anchor: " (:anchor/id anchor))
                     (str "Status: " (keyword-name (:anchor/status anchor)))
                     (when-let [target (:anchor/merged-into anchor)]
                       (str "Merged into: " target))
                     (when (seq (:anchor/tags anchor))
                       (str "Tags:" (pretty-tags (:anchor/tags anchor))))
                     (when-let [created-at (:anchor/created-at anchor)]
                       (str "Created: " (->instant created-at)))
                     (when-let [updated-at (:anchor/updated-at anchor)]
                       (str "Updated: " (->instant updated-at)))])))

(defn- desig-section [title desigs]
  (str title ":\n"
       (if (seq desigs)
         (str/join "\n" (map #(str "  " (desig-line %)) desigs))
         "  none")))

(defn- pretty-anchor-detail [{:keys [anchor desigs absorbed-desigs]}]
  (str/join "\n"
            [(pretty-anchor anchor)
             (desig-section "Designations" desigs)
             (desig-section "Absorbed designations" absorbed-desigs)]))

(defn- pretty-desig [desig]
  (str "Designation: " (:desig/id desig)
       "\nTarget: " (:desig/target desig)
       "\n" (desig-line desig)))

(defn- pretty-resolution [resolution]
  (str/join "\n"
            (remove nil?
                    [(redirect-banner resolution)
                     (str "Resolution: " (keyword-name (:status resolution)))
                     (when-let [anchor-id (get-in resolution [:anchor :anchor/id])]
                       (str "Anchor: " anchor-id))
                     (when-let [via (:via resolution)]
                       (str "Via: " (keyword-name via)))
                     (when-let [desig (:matched-desig resolution)]
                       (str "Matched designation: " (desig-line desig)))
                     (when (seq (:redirect-chain resolution))
                       (str "Redirect chain: "
                            (str/join " -> " (:redirect-chain resolution))))])))

(defn- refs-resolution [data]
  (let [resolution (:resolution data)]
    (cond
      (map? resolution) resolution
      (resolution? data) data
      :else nil)))

(defn- pretty-refs [data]
  (let [banner (redirect-banner (refs-resolution data))
        logs (pretty-logs (:logs data))]
    (if banner
      (str banner "\n" logs)
      logs)))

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

(defn- instant-text [value]
  (when value (str (->instant value))))

(defn- number-text [value]
  (cond
    (nil? value) "-"
    (integer? value) (str value)
    (number? value) (let [number (double value)]
                      (if (== number (math/rint number))
                        (str (long number))
                        (fixed-2 number)))
    :else (str value)))

(defn- flag-texts [flags]
  (sort (map keyword-name flags)))

(defn- horizon-item-pretty
  [{:keys [tier idle-days due-in-days flags] :ttt/keys [state]
    :facts/keys [display-sign] :entity/keys [id]}]
  (str "[" (keyword-name tier) "] "
       (or (not-empty display-sign) (str id))
       " " (keyword-name state)
       " idle " (number-text idle-days) "d"
       " due " (if (nil? due-in-days) "-" (str (number-text due-in-days) "d"))
       (when (seq flags)
         (str " " (str/join " " (map #(str "!" %) (flag-texts flags)))))))

(defn- pretty-horizon
  [{:keys [as-of summary items] :as data}]
  (let [{:keys [lens-id total visible focus-wip wip-max wip-overflow? flagged-count]} summary
        lens-name (or lens-id (get data :lens/id))
        lens-name (if (keyword? lens-name) (name lens-name)
                      (last (str/split (str lens-name) #"/")))
        header (str "Lens: " lens-name
                    " | visible " (or visible 0) "/" (or total 0)
                    " | focus WIP: " (or focus-wip 0) "/"
                    (if (nil? wip-max) "-" wip-max)
                    (when wip-overflow? " [OVERFLOW]")
                    " | flagged: " (or flagged-count 0))
        body (if (seq items)
               (str/join "\n" (map horizon-item-pretty items))
               "no horizon items")]
    (str header
         (when as-of (str "\nAs of: " (instant-text as-of)))
         "\n" body)))

(defn- ttt-rule-name [record]
  (keyword-name (or (:ttt/rule record) "-")))

(defn- ttt-record-line
  [{:ttt/keys [target state rule touched-at until due-at props]}]
  (str target
       " " (keyword-name state)
       " " (keyword-name rule)
       " idle since " (or (instant-text touched-at) "-")
       " due " (or (instant-text due-at) "-")
       (when until (str " until " (instant-text until)))
       (when props (str " props " (pr-str props)))))

(defn- pretty-ttt-record [record]
  (str/join "\n"
            (remove nil?
                    [(str "Target: " (:ttt/target record))
                     (str "State: " (keyword-name (:ttt/state record)))
                     (str "Rule: " (ttt-rule-name record))
                     (when-let [entered (:ttt/entered-at record)]
                       (str "Entered: " (instant-text entered)))
                     (when-let [touched (:ttt/touched-at record)]
                       (str "Touched: " (instant-text touched)))
                     (when-let [until (:ttt/until record)]
                       (str "Until: " (instant-text until)))
                     (when-let [due (:ttt/due-at record)]
                       (str "Due: " (instant-text due)))
                     (when (contains? record :ttt/props)
                       (str "Props: " (pr-str (:ttt/props record))))])))

(defn- pretty-ttt-queue [{:keys [as-of items] total :count}]
  (str "As of: " (or (instant-text as-of) "-")
       " | due: " (or total 0)
       "\n"
       (if (seq items)
         (str/join "\n" (map ttt-record-line items))
         "no due records")))

(defn- pretty-ttt-tick
  [{:keys [mode now checked transitioned extended items]}]
  (let [banner (str "[" (if (= :apply mode) "APPLY" "DRY-RUN") "]"
                    " checked " checked
                    ", transitioned " transitioned
                    ", extended " extended)
        detail (map (fn [{:keys [action reason from to next-record]}]
                      (let [{:ttt/keys [target touched-at due-at]} next-record]
                        (if (= :extend action)
                          (str "  extend " target " touched "
                               (or (instant-text touched-at) "-")
                               " due " (or (instant-text due-at) "-")
                               " (" (keyword-name reason) ")")
                          (str "  transition " target " "
                               (keyword-name from) " -> " (keyword-name to)
                               " due " (or (instant-text due-at) "-")
                               " (" (keyword-name reason) ")"))))
                    items)]
    (str banner
         "\nNow: " (or (instant-text now) "-")
         (when (seq detail) (str "\n" (str/join "\n" detail))))))

(defn- pretty-recompute [{:keys [scanned updated]}]
  (str "scanned " (or scanned 0) ", updated " (or updated 0)))

(defn- evt-ref-text [refs]
  (when (seq refs)
    (str/join ", " (sort-by str refs))))

(defn- pretty-evt
  [{:evt/keys [id at kind source summary refs run pinned? props]}]
  (str/join "\n"
            (remove nil?
                    [(str "Event: " id)
                     (str "At: " (or (instant-text at) "-"))
                     (str "Kind: " (keyword-name kind))
                     (str "Source: " source)
                     (str "Summary: " (single-line summary))
                     (when (seq refs) (str "Refs: " (evt-ref-text refs)))
                     (when run (str "Run: " run))
                     (str "Pinned: " (if pinned? "true" "false"))
                     (when props (str "Props: " (pr-str props)))])))

(defn- evt-line
  [{:evt/keys [id at kind source summary pinned?]}]
  (str "[" (or (instant-text at) "-") "] "
       (keyword-name kind) " " id
       (when pinned? " [pinned]")
       "  " source " | " (single-line summary)))

(defn- pretty-evt-list [{:keys [events]}]
  (if (seq events)
    (str/join "\n" (map evt-line events))
    "no events"))

(defn- pretty-evt-append [{:keys [inserted skipped events]}]
  (str "inserted " (or inserted 0) ", skipped " (or skipped 0)
       (when (seq events)
         (str "\n" (str/join "\n" (map #(str "  " (evt-line %)) events))))))

(defn- pretty-evt-gc
  [{:keys [mode now scanned keep-count protected-by-pin protected-by-ref
           archive-required delete-ids deleted]}]
  (str "[" (if (= :apply mode) "APPLY" "DRY-RUN") "]"
       " scanned " scanned
       ", keep " keep-count
       ", protected-pin " protected-by-pin
       ", protected-ref " protected-by-ref
       ", archive-required " archive-required
       ", delete " (count delete-ids)
       (when (= :apply mode) (str ", deleted " deleted))
       (when now (str "\nNow: " (instant-text now)))))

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
    (evt-gc? data) (pretty-evt-gc data)
    (evt-append? data) (pretty-evt-append data)
    (evt-list? data) (pretty-evt-list data)
    (evt-record? data) (pretty-evt data)
    (day-view? data) (pretty-day-view data)
    (sync-data? data) (pretty-sync data)
    (spool-status? data) (pretty-spool-status data)
    (append-data? data) (pretty-append data)
    (refs-data? data) (pretty-refs data)
    (horizon-data? data) (pretty-horizon data)
    (ttt-tick-data? data) (pretty-ttt-tick data)
    (ttt-queue-data? data) (pretty-ttt-queue data)
    (ttt-record? data) (pretty-ttt-record data)
    (recompute-data? data) (pretty-recompute data)
    (anchor-detail? data) (pretty-anchor-detail data)
    (anchor-list-map? data) (pretty-anchor-list (:anchors data))
    (anchor? data) (pretty-anchor data)
    (desig? data) (pretty-desig data)
    (resolution? data) (pretty-resolution data)
    (anchor-list-vector? data) (pretty-anchor-list data)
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

(defn- anchor-tsv-row [anchor]
  (str/join "\t"
            [(str (:anchor/id anchor))
             (keyword-name (:anchor/status anchor))
             (tsv-tags (:anchor/tags anchor))
             (str (or (:anchor/merged-into anchor) ""))]))

(defn- tsv-anchors [anchors]
  (str/join "\n" (map anchor-tsv-row anchors)))

(defn- desig-tsv-row [desig]
  (str/join "\t"
            [(str (:desig/id desig))
             (str (:desig/target desig))
             (keyword-name (:desig/scheme desig))
             (str (:desig/value desig))
             (if (:desig/primary? desig) "true" "false")
             (str (or (:desig/retired-at desig) ""))]))

(defn- resolution-tsv-row [resolution]
  (let [desig (:matched-desig resolution)]
    (str/join "\t"
              [(keyword-name (:status resolution))
               (keyword-name (:via resolution))
               (str (or (get-in resolution [:anchor :anchor/id]) ""))
               (if desig
                 (str (keyword-name (:desig/scheme desig)) " " (:desig/value desig))
                 "")])))

(defn- horizon-tsv-row
  [{:keys [tier idle-days due-in-days flags] :ttt/keys [state]
    :facts/keys [display-sign] :entity/keys [id]}]
  (str/join "\t"
            [(keyword-name tier)
             (or (not-empty display-sign) (str id))
             (keyword-name state)
             (str idle-days)
             (if (nil? due-in-days) "-" (fixed-2 due-in-days))
             (str/join "," (flag-texts flags))
             (str id)]))

(defn- evt-tsv-row
  [{:evt/keys [at kind source summary id pinned?]}]
  (str/join "\t"
            [(or (instant-text at) "-")
             (keyword-name kind)
             (str source)
             (if pinned? "true" "false")
             (single-line summary)
             (str id)]))

(defn- evt-tsv [events]
  (str/join "\n" (map evt-tsv-row events)))

(defn- ttt-tsv-row
  [{:ttt/keys [target state rule entered-at touched-at until due-at]}]
  (str/join "\t"
            [(str target)
             (keyword-name state)
             (keyword-name rule)
             (or (instant-text entered-at) "-")
             (or (instant-text touched-at) "-")
             (or (instant-text until) "-")
             (or (instant-text due-at) "-")]))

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

    (or (evt-append? data) (evt-list? data))
    (evt-tsv (:events data))

    (evt-record? data)
    (evt-tsv-row data)

    (append-data? data)
    (tsv-entries (:entries data))

    (refs-data? data)
    (tsv-entries (:logs data))

    (horizon-data? data)
    (str/join "\n" (map horizon-tsv-row (:items data)))

    (ttt-queue-data? data)
    (str/join "\n" (map ttt-tsv-row (:items data)))

    (ttt-record? data)
    (ttt-tsv-row data)

    (anchor-list-map? data)
    (tsv-anchors (:anchors data))

    (anchor-list-vector? data)
    (tsv-anchors data)

    (anchor-detail? data)
    (anchor-tsv-row (:anchor data))

    (anchor? data)
    (anchor-tsv-row data)

    (desig? data)
    (desig-tsv-row data)

    (resolution? data)
    (resolution-tsv-row data)

    (log-list? data)
    (tsv-entries data)

    (log-entry? data)
    (tsv-row data)

    :else nil))
