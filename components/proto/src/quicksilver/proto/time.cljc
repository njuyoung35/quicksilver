(ns quicksilver.proto.time
  #?(:clj (:import [java.time Instant ZoneId]
                   [java.time.format DateTimeFormatter]
                   [java.util Date Locale])))

(defn iana-tz? [zone-id]
  (if-not (string? zone-id)
    false
    #?(:clj (contains? (ZoneId/getAvailableZoneIds) zone-id)
       :cljs (if (re-matches #"[A-Za-z][A-Za-z0-9_+.\-]*(?:/[A-Za-z0-9_+.\-]+)*" zone-id)
               (try
                 (js/Intl.DateTimeFormat. "en-GB" #js {:timeZone zone-id})
                 true
                 (catch :default _ false))
               false))))

(defn valid-instant? [value]
  (and (inst? value)
       #?(:clj (try
                 (integer? (inst-ms value))
                 (catch ArithmeticException _ false))
          :cljs (js/Number.isFinite (inst-ms value)))))

(defn ->date [instant]
  #?(:clj (Date. (inst-ms instant))
     :cljs (js/Date. (inst-ms instant))))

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

(defn zoned-day [instant zone-id]
  #?(:clj (str (.toLocalDate (zoned-time instant zone-id)))
     :cljs (let [{:strs [year month day]} (local-parts instant zone-id)]
             (str (.padStart year 4 "0") "-" month "-" day))))

(defn local-hm [instant zone-id]
  #?(:clj (.format clock-formatter (zoned-time instant zone-id))
     :cljs (let [{:strs [hour minute]} (local-parts instant zone-id)]
             (str hour ":" minute))))
