(ns qs.ui.props
  "Vanilla-normalized Zag props to Replicant attrs. This initial profile is
   for non-input Collapsible parts, not a general form property normalizer."
  (:require [clojure.string :as str]
            [qs.ui.catalog :as catalog]))

(defn- css-key [k]
  (keyword (if (str/starts-with? k "--") k
               (str/replace k #"[A-Z]" #(str "-" (str/lower-case %))))))

(defn- style-map [style]
  (when (string? style) (catalog/reject! :unsupported-style-string {}))
  (into {} (keep (fn [key]
                   (let [v (aget style key)]
                     (when (some? v) [(css-key key) v]))))
        (js/Object.keys style)))

(defn to-attrs [js-props current?]
  (reduce
   (fn [attrs k]
     (let [v (aget js-props k)]
       (cond
         (nil? v) attrs
         (and (str/starts-with? k "on") (fn? v))
         (assoc-in attrs [:on (keyword (subs k 2))]
                   (fn [event] (when (current?) (v event))))
         (fn? v) (catalog/reject! :unsupported-function-prop {:key k})
         (= k "style") (assoc attrs :style (style-map v))
         (str/starts-with? k "aria-") (assoc attrs (keyword k) (str v))
         (or (string? v) (boolean? v) (number? v)) (assoc attrs (keyword k) v)
         :else (catalog/reject! :unsupported-dom-prop {:key k}))))
   {} (js/Object.keys js-props)))

(defn- class-items [v]
  (cond
    (string? v) (remove str/blank? (str/split v #"\s+"))
    (sequential? v) (mapcat class-items v)
    (keyword? v) [(name v)]
    :else []))

(defn merge-part
  "One listener owner for each event on a bound part. A local semantic event
   must use a separate control or a machine callback, not silently override Zag."
  [declared bound]
  (let [events (keys (:on bound))]
    (when-let [key (some #(when (contains? (:on declared) %) %) events)]
      (catalog/reject! :part-event-conflict {:event key}))
    (doseq [k (keys bound) :when (and (contains? declared k)
                                      (or (#{:id :role :data-scope :data-part} k)
                                          (str/starts-with? (name k) "aria-")))]
      (when-not (= (get declared k) (get bound k))
        (catalog/reject! :part-attr-conflict {:key k})))
    (cond-> (merge declared bound)
      (or (:class declared) (:class bound))
      (assoc :class (vec (distinct (concat (class-items (:class declared)) (class-items (:class bound))))))
      (or (:style declared) (:style bound)) (assoc :style (merge (:style declared) (:style bound)))
      (or (:on declared) (:on bound)) (assoc :on (merge (:on declared) (:on bound))))))
