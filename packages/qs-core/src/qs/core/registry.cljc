(ns qs.core.registry
  "Pure snapshot validation for definitions at caller-supplied contribution points."
  (:require [clojure.string :as str]))

(defn- id? [value]
  (or (keyword? value) (and (string? value) (not (str/blank? value)))))

(defn- valid-ref? [points value]
  (and (vector? value) (= 2 (count value))
       (contains? points (first value)) (id? (second value))))

(defn- entry-ref [{:keys [point id]}] [point id])

(defn snapshot
  "Returns an ordered immutable snapshot or diagnostics. It does not call any implementation."
  [points entries]
  (let [shape-problems (keep-indexed (fn [index entry]
                                       (when-not (and (map? entry)
                                                      (valid-ref? points (entry-ref entry))
                                                      (some? (:owner entry))
                                                      (contains? entry :value)
                                                      (or (nil? (:requires entry))
                                                          (and (vector? (:requires entry))
                                                               (every? #(valid-ref? points %) (:requires entry)))))
                                         {:code :invalid-definition :index index :owner (:owner entry)}))
                                     entries)]
    (if (seq shape-problems)
      {:ok? false :problems (vec shape-problems)}
      (let [by-ref (group-by entry-ref entries)
            conflicts (for [ref (distinct (map entry-ref entries))
                            :let [matching (get by-ref ref)]
                            :when (< 1 (count matching))]
                        {:code :duplicate-definition :ref ref :owners (mapv :owner matching)})
            missing (for [entry entries ref (:requires entry) :when (not (contains? by-ref ref))]
                      {:code :missing-definition :ref ref :owner (:owner entry)
                       :required-by (entry-ref entry)})
            problems (into (vec conflicts) missing)]
        (if (seq problems)
          {:ok? false :problems problems}
          {:ok? true :entries (vec entries) :by-ref (into {} (map (juxt entry-ref identity)) entries)})))))

(defn definitions-at [snapshot point]
  (into [] (comp (filter #(= point (:point %))) (map :value)) (:entries snapshot)))
