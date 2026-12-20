(ns quicksilver.store.nav
  (:require [quicksilver.store.db :as db]))

(def ^:private nav-key 'clojure.core.protocols/nav)

(defn- stats-map? [value]
  (and (integer? (:logs value))
       (integer? (:days value))
       (integer? (:tx-id value))))

(defn- day-view-map? [value]
  (and (string? (:day value))
       (string? (:zone-id value))
       (contains? value :entries)
       (contains? value :checkpoints)
       (contains? value :retroactive-recorded)))

(defn- log-entry-map? [value]
  (uuid? (:log/id value)))

(declare navigable)

(defn- wrap-entries [conn-or-db entries]
  (mapv #(navigable conn-or-db %) entries))

(defn- enrich-day-view [conn-or-db view]
  (-> view
      (update :entries (partial wrap-entries conn-or-db))
      (update :checkpoints (partial wrap-entries conn-or-db))
      (update :retroactive-recorded (partial wrap-entries conn-or-db))))

(defn- tag-views [conn-or-db tags]
  (into {}
        (map (fn [tag]
               [tag (wrap-entries conn-or-db
                                  (db/query-logs conn-or-db {:tags #{tag}}))]))
        (sort (or tags #{}))))

(defn- prop-views [conn-or-db prop-key]
  (wrap-entries conn-or-db
                (db/query-logs conn-or-db
                               {:prop-filter (fn [props] (contains? props prop-key))})))

(defn- navigate [conn-or-db coll k v]
  (cond
    (day-view-map? coll)
    (if (contains? #{:entries :checkpoints :retroactive-recorded} k)
      (wrap-entries conn-or-db (or v []))
      v)

    (stats-map? coll)
    (if (= :logs k)
      (wrap-entries conn-or-db (db/query-logs conn-or-db))
      v)

    (log-entry-map? coll)
    (case k
      :log/day (navigable conn-or-db (db/get-day-view conn-or-db (or v (:log/day coll))))
      :log/tags (tag-views conn-or-db (or v (:log/tags coll)))
      v)

    :else
    (if (contains? coll k)
      (prop-views conn-or-db k)
      v)))

(defn navigable
  "Return value with clojure.core.protocols/nav metadata for store drilldowns."
  [conn-or-db value]
  (let [value (if (day-view-map? value)
                (enrich-day-view conn-or-db value)
                value)]
    (vary-meta value assoc nav-key
               (fn [coll k v]
                 (navigate conn-or-db coll k v)))))
