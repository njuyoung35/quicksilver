(ns qs.command.catalog
  "Namespaced command IDs and pure palette/transport metadata."
  (:require [clojure.string :as str]))

(defn index [definitions]
  (reduce (fn [entries {:keys [id] :as command}]
            (when-not (and (string? id) (re-matches #"[A-Za-z0-9_.-]+[:/][A-Za-z0-9_.:-]+" id))
              (throw (ex-info "command :id must be a namespaced string" {:id id :owner (:owner command)})))
            (when (contains? entries id)
              (throw (ex-info "duplicate command ID"
                              {:id id :owners [(:owner (get entries id)) (:owner command)]})))
            (assoc entries id command))
          {} definitions))

(defn- ordered [catalog]
  (sort-by (juxt :category :title :id) (vals catalog)))

(defn- normalize-args [args]
  (if (map? args)
    (into {}
          (map (fn [[key value]]
                 [key (if (map? value) value
                          {:type (if (keyword? value) (name value) (str value)) :required true})]))
          args)
    args))

(defn namespaces [catalog]
  (->> (keys catalog)
       (map #(first (str/split % #"[/:]" 2)))
       frequencies
       (map (fn [[name count]] {:name name :count count}))
       (sort-by :name)
       vec))

(defn metadata [catalog]
  (mapv (fn [command]
          (cond-> (select-keys command [:id :title :category :scope :key :args :form :palette :confirm :icon :cancelable :context])
            (:args command) (update :args normalize-args)))
        (ordered catalog)))
