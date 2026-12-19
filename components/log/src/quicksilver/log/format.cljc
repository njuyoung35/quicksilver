(ns quicksilver.log.format
  (:require [clojure.string :as str]
            [quicksilver.log.core :as core]))

(defn- retroactive-day [{:log/keys [at sys-at tz]}]
  (let [recorded-day (core/instant->day sys-at tz)]
    (when (not= (core/instant->day at tz) recorded-day)
      recorded-day)))

(defn retroactive? [entry]
  (some? (retroactive-day entry)))

(defn- entry->view [{:log/keys [id at kind body props tags tz] :as entry} view-zone]
  (let [recorded-day (retroactive-day entry)]
    {:log/id id
     :log/kind kind
     :log/body body
     :log/tz tz
     :log/tags (vec (sort-by str tags))
     :local-time (if (= :day (:valid/precision props)) :day (core/instant->clock at tz))
     :different-zone? (not= tz view-zone)
     :retroactive? (some? recorded-day)
     :recorded-day recorded-day}))

(defn day->view-model
  ([day entries] (day->view-model day entries {}))
  ([day entries {:keys [zone-id]}]
   (let [view-zone (or zone-id core/default-zone-id)
         groups (->> entries
                     (filter #(= day (:log/day %)))
                     core/sort-timeline
                     (group-by :log/kind))
         to-view #(entry->view % view-zone)]
     {:day day
      :zone-id view-zone
      :entries (mapv to-view (:entry groups))
      :checkpoints (mapv to-view (:checkpoint groups))})))

(defn- render-entry [{:log/keys [body tz] :keys [local-time different-zone? recorded-day]}]
  (str "- " (if (= :day local-time) "[day]" local-time) " " body
       (when different-zone? (str " (" tz ")"))
       (when recorded-day (str " (recorded " recorded-day ")"))))

(defn- render-section [heading items]
  (when (seq items)
    (str "## " heading "\n" (str/join "\n" (map render-entry items)))))

(defn render-md [{:keys [day entries checkpoints]}]
  (str (str/join "\n\n" (remove nil? [(str "# " day)
                                      (render-section "Entries" entries)
                                      (render-section "Checkpoints" checkpoints)]))
       "\n"))

(defn format-day->md
  ([day entries] (format-day->md day entries {}))
  ([day entries options] (render-md (day->view-model day entries options))))
