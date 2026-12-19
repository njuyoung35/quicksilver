(ns quicksilver.log.core
  (:require [quicksilver.log.id :as id]
            [quicksilver.log.schema :as schema])
  #?(:clj (:import [java.time Instant ZoneId]
                   [java.time.format DateTimeFormatter]
                   [java.util Date Locale])))

(def default-zone-id "Asia/Seoul")

(defn valid-zone-id? [zone-id]
  (if-not (string? zone-id)
    false
    #?(:clj (contains? (ZoneId/getAvailableZoneIds) zone-id)
       :cljs (if (re-matches #"[A-Za-z][A-Za-z0-9_+.\-]*(?:/[A-Za-z0-9_+.\-]+)*" zone-id)
               (try
                 (js/Intl.DateTimeFormat. "en-GB" #js {:timeZone zone-id})
                 true
                 (catch :default _ false))
               false))))

(defn- ->date [instant]
  #?(:clj (Date. (inst-ms instant))
     :cljs (js/Date. (inst-ms instant))))

(defn- host-now []
  #?(:clj (Date.) :cljs (js/Date.)))

#?(:clj
   (do
     (def ^:private clock-formatter (DateTimeFormatter/ofPattern "HH:mm" Locale/ROOT))

     (defn- zoned-time [instant zone-id]
       (.atZone (Instant/ofEpochMilli (inst-ms instant)) (ZoneId/of zone-id))))
   :cljs
   (defn- local-parts [instant zone-id]
     (let [formatter (js/Intl.DateTimeFormat.
                      "en-GB" #js {:timeZone zone-id :calendar "iso8601" :numberingSystem "latn"
                                    :year "numeric" :month "2-digit" :day "2-digit"
                                    :hour "2-digit" :minute "2-digit" :hourCycle "h23"})
           parts (.formatToParts formatter (->date instant))]
       (into {} (map (fn [part] [(.-type part) (.-value part)])) (array-seq parts)))))

(defn instant->day [instant zone-id]
  #?(:clj (str (.toLocalDate (zoned-time instant zone-id)))
     :cljs (let [{:strs [year month day]} (local-parts instant zone-id)]
             (str (.padStart year 4 "0") "-" month "-" day))))

(defn instant->clock [instant zone-id]
  #?(:clj (.format clock-formatter (zoned-time instant zone-id))
     :cljs (let [{:strs [hour minute]} (local-parts instant zone-id)]
             (str hour ":" minute))))

(defn- invalid-input [message details]
  {:ok false :error {:code :qs/invalid-input :message message :details details}})

(defn normalize-entry
  ([entry] (normalize-entry entry {}))
  ([entry {:keys [now zone-id preserve-sys-at?] :as options}]
   (if-not (schema/validate-input entry)
     (invalid-input "Invalid log entry" {:validation (schema/explain-input entry)})
     (let [entry-zone (or (:log/tz entry) (if (some? zone-id) zone-id default-zone-id))
           current-time (if (contains? options :now) now (host-now))]
       (cond
         (not (valid-zone-id? entry-zone))
         (invalid-input "Invalid IANA time zone" {:field :log/tz :value entry-zone})

         (not (schema/valid-instant? current-time))
         (invalid-input "Invalid normalization time" {:field :now})

         :else
         (let [at (->date (or (:log/at entry) current-time))
               sys-at (->date (or (when preserve-sys-at? (:log/sys-at entry)) current-time))
               day (instant->day at entry-zone)]
           (cond
             (not (re-matches #"^\d{4}-\d{2}-\d{2}$" day))
             (invalid-input "Event date is outside the supported year range" {:field :log/at})

             (and (contains? entry :log/day) (not= day (:log/day entry)))
             (invalid-input "Log day does not match event time in the recorded zone"
                            {:field :log/day :expected day :value (:log/day entry)})

             :else
             {:ok true
              :data (assoc entry
                           :log/id (or (:log/id entry) (id/uuid-v7))
                           :log/at at
                           :log/sys-at sys-at
                           :log/tz entry-zone
                           :log/day day
                           :log/kind (or (:log/kind entry) :entry))})))))))

(defn sort-timeline [entries]
  (vec (sort-by (fn [entry]
                  [(inst-ms (:log/at entry))
                   (inst-ms (:log/sys-at entry))
                   (str (:log/id entry))])
                entries)))

(defn- prop-type [value]
  (cond
    (nil? value) :nil
    (boolean? value) :boolean
    (string? value) :string
    (keyword? value) :keyword
    (symbol? value) :symbol
    (uuid? value) :uuid
    (inst? value) :instant
    (integer? value) :integer
    (number? value) :number
    (map? value) :map
    (vector? value) :vector
    (set? value) :set
    (sequential? value) :sequential
    :else :other))

(defn summarize-prop-keys [entries]
  (reduce (fn [summary entry]
            (reduce-kv (fn [acc prop-key value]
                         (-> acc
                             (update-in [prop-key :count] (fnil inc 0))
                             (update-in [prop-key :types (prop-type value)] (fnil inc 0))))
                       summary
                       (or (:log/props entry) {})))
          {} entries))
