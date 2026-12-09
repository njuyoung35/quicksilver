(ns qs.runtime.composition
  "Resolve shipped bundle data and explicit feature choices before activation.")

(defn- reject [message details] (throw (ex-info message details)))

(defn- label-problems [value label]
  (cond-> []
    (and (contains? value label) (not (vector? (get value label))))
    (conj (str ":" label " must be a vector"))

    (and (vector? (get value label))
         (some (fn [item] (not (or (keyword? item) (string? item)))) (get value label)))
    (conj (str ":" label " items must be keywords or strings"))

    (and (vector? (get value label))
         (not= (count (get value label)) (count (distinct (get value label)))))
    (conj (str ":" label " contains duplicate values"))))

(defn- bundle-metadata-problems [id bundle]
  (map #(str "bundle " id ": " %)
       (concat (label-problems bundle :categories)
               (label-problems bundle :tags))))

(defn- bundle-metadata [id bundle]
  {:id id
   :kind (:kind bundle)
   :categories (vec (:categories bundle))
   :tags (vec (:tags bundle))})

(defn- bundle-order [bundles requested]
  (letfn [(visit [{:keys [done] :as result} path id]
            (cond
              (contains? path id) (reject "cyclic bundle dependency" {:bundle id :path path})
              (contains? done id) result
              :else
              (if-let [bundle (get bundles id)]
                (-> (reduce #(visit %1 (conj path id) %2) result (:requires bundle))
                    (update :done conj id)
                    (update :order conj id))
                (reject "missing bundle dependency" {:bundle id}))))]
    (:order (reduce #(visit %1 #{} %2) {:order [] :done #{}} requested))))

(defn resolve-profile [document profile-id disabled data-plugins]
  (when-not (= 1 (:qs/bundles document)) (reject "unsupported QS bundle version" {}))
  (let [{:keys [bundles features profiles]} document
        profile (or (get profiles profile-id) (reject "unknown QS profile" {:profile profile-id}))
        _ (when-let [problems (seq (mapcat (fn [[id bundle]] (bundle-metadata-problems id bundle)) bundles))]
            (reject "invalid bundle metadata" {:problems (vec problems)}))
        available (set (:default-features profile))
        unknown (seq (remove available disabled))
        enabled (vec (remove (set disabled) (:default-features profile)))
        _ (when unknown (reject "feature is not available in this profile" {:profile profile-id :features (vec unknown)}))
        feature-bundles (mapv #(or (get-in features [% :bundle]) (reject "missing feature definition" {:feature %})) enabled)
        order (bundle-order bundles (into (:bundles profile) feature-bundles))
        selected (mapv bundles order)
        provider-ids (vec (distinct (mapcat :providers selected)))
        browser? (some #{"browser-workbench"} provider-ids)]
    (when (and (seq data-plugins) (not browser?))
      (reject "view plugins can only bind to a browser profile" {:profile profile-id}))
    (doseq [id data-plugins]
      (when-not (and (string? id) (re-matches #"[A-Za-z][A-Za-z0-9_.-]*" id))
        (reject "invalid data plugin ID" {:plugin id})))
    {:profile profile-id :bundles order :providers provider-ids :features enabled
     :bundle-metadata (into {} (map (fn [id] [id (bundle-metadata id (get bundles id))]) order))
     :plugins (vec (distinct (concat (mapcat :plugins selected) data-plugins)))
     :trusted-features (reduce #(merge-with into %1
                                            (or (:trusted-features %2)
                                                (:trusted-modules %2)))
                               {}
                               selected)}))
