(ns quicksilver.log.core
  (:require [quicksilver.log.id :as id]
            [quicksilver.log.schema :as schema]
            [quicksilver.proto.api :as proto])
  #?(:clj (:import [java.util Date])))

(def default-zone-id "Asia/Seoul")

(defn valid-zone-id? [zone-id]
  (proto/iana-tz? zone-id))

(defn instant->day [instant zone-id]
  (proto/zoned-day instant zone-id))

(defn instant->clock [instant zone-id]
  (proto/local-hm instant zone-id))

(defn- host-now []
  #?(:clj (Date.) :cljs (js/Date.)))

(defn- invalid-input [message details]
  (proto/err :qs/invalid-input message details))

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
         (let [at (proto/->date (or (:log/at entry) current-time))
               sys-at (proto/->date (or (when preserve-sys-at? (:log/sys-at entry)) current-time))
               day (instant->day at entry-zone)]
           (cond
             (not (schema/valid-day? day))
             (invalid-input "Event date is outside the supported year range" {:field :log/at})

             (and (contains? entry :log/day) (not= day (:log/day entry)))
             (invalid-input "Log day does not match event time in the recorded zone"
                            {:field :log/day :expected day :value (:log/day entry)})

             :else
             (proto/ok (assoc entry
                              :log/id (or (:log/id entry) (id/uuid-v7))
                              :log/at at
                              :log/sys-at sys-at
                              :log/tz entry-zone
                              :log/day day
                              :log/kind (or (:log/kind entry) :entry))))))))))

(defn sort-timeline [entries]
  (vec (sort-by (fn [entry]
                  [(inst-ms (:log/at entry))
                   (inst-ms (:log/sys-at entry))
                   (str (:log/id entry))])
                entries)))

(defn summarize-prop-keys [entries]
  (proto/summarize-props (map :log/props entries)))
