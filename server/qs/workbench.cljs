(ns qs.workbench
  "Assembles the workbench EDN from valid modules and layered config.

  Layers (low to high): module defaults, plugin config, server.edn, space.edn,
  users.edn. Device/local and runtime overrides are applied by the client."
  (:require [clojure.string :as str]
            [qs.fs :as fs]
            [qs.spaces :as spaces]
            ["node:fs" :as node-fs]
            ["node:path" :as path]))

(defn- read-config [file]
  (when (and file (node-fs/existsSync file))
    (try
      (let [data (fs/read-edn file)]
        (when (map? (:config data))
          (into {}
                (map (fn [[module-id values]]
                       [(keyword (name module-id))
                        (when (map? values)
                          (into {}
                                (map (fn [[prop value]]
                                       [(keyword (name prop)) value])
                                     values)))]))
                (:config data))))
      (catch :default _ nil))))

(defn- deep-merge [a b]
  (merge-with (fn [x y]
                (if (and (map? x) (map? y)) (deep-merge x y) y))
              a
              b))

(defn- merge-value [strategy old new]
  (case strategy
    :append (vec (concat (or old []) (or new [])))
    :prepend (vec (concat (or new []) (or old [])))
    :deep (deep-merge (or old {}) (or new {}))
    (if (and (map? old) (map? new)) (deep-merge old new) new)))

(defn- schemas [modules]
  (reduce (fn [acc module]
            (let [module-id (keyword (:id module))
                  properties (get-in module [:config :properties])]
              (if (map? properties)
                (update acc module-id #(merge (or % {}) properties))
                (update acc module-id #(or % {})))))
          {}
          modules))

(defn- defaults [schema]
  (into {}
        (map (fn [[module-id properties]]
               [module-id
                (into {}
                      (keep (fn [[prop spec]]
                              (when (contains? spec :default)
                                [prop (:default spec)])))
                      properties)]))
        schema))

(defn- layer-configs [cfg space-name]
  (let [space-root (spaces/space-root cfg space-name)]
    [["server" (read-config (path/join (:root cfg) "server.edn"))]
     ["space" (when space-root (read-config (path/join space-root "space.edn")))]
     ["user" (read-config (path/join (:root cfg) "users.edn"))]]))

(defn resolve-config
  "Returns `{:config effective :provenance {config-path layer}}`."
  [modules cfg space-name]
  (let [schema (schemas modules)
        base {:config (defaults schema) :provenance {}}
        layers (layer-configs cfg space-name)]
    (reduce
     (fn [{:keys [config provenance]} [layer-name layer]]
       (if-not (map? layer)
         {:config config :provenance provenance}
         (reduce-kv
          (fn [{:keys [config provenance]} module-id values]
            (if-not (map? values)
              {:config config :provenance provenance}
              (reduce-kv
               (fn [{:keys [config provenance]} prop value]
                 (let [spec (get-in schema [module-id prop])
                       old (get-in config [module-id prop])
                       merged (merge-value (:merge spec) old value)]
                   {:config (assoc-in config [module-id prop] merged)
                    :provenance (assoc provenance
                                       (str (name module-id) "/" (name prop))
                                       layer-name)}))
               {:config config :provenance provenance}
               values)))
          {:config config :provenance provenance}
          layer)))
     base
     layers)))

(defn- layout-plan [modules config]
  (let [base (reduce (fn [acc module]
                       (deep-merge acc (get-in module [:contributes :workbench/layout])))
                     {}
                     modules)
        overrides (get-in config [:layout :regions])]
    (deep-merge base (or overrides {}))))

(defn- when-true? [form context]
  (cond
    (nil? form) true
    (true? form) true
    (false? form) false
    (vector? form)
    (let [[head & args] form]
      (case head
        :and (every? (fn [branch] (when-true? branch context)) args)
        :or (boolean (some (fn [branch] (when-true? branch context)) args))
        :not (not (when-true? (first args) context))
        :config (boolean (get-in context [:config (first args)]))
        :dirty? (boolean (:dirty? context))
        :space (= (:space context) (first args))
        :path-prefix (and (string? (:path context))
                          (str/starts-with? (:path context) (first args)))
        :role (= (:role context) (first args))
        true))
    :else true))

(defn- order-key [item]
  [(or (:order item) 100)
   (or (:priority item) 0)
   (str (or (:id item) (:type item) ""))])

(defn- sort-items [items]
  (vec (sort-by order-key items)))

(defn assemble
  "Builds the workbench EDN for one space."
  [modules cfg space-name]
  (let [{:keys [config provenance]} (resolve-config modules cfg space-name)
        regions (atom {})]
    (doseq [module modules
            :let [module-id (:id module)
                  module-key (keyword module-id)
                  overrides (get config module-key)
                  context {:space space-name
                           :config overrides
                           :dirty? false
                           :role :member}]]
      (when-not (= false (:enabled overrides))
        (doseq [container (get-in module [:contributes :view/containers])]
          (let [region (:region container)]
            (doseq [[kind items] (select-keys container [:items :toolbar])]
              (doseq [item items
                      :when (when-true? (:when item) context)]
                (swap! regions update-in [region kind]
                       (fnil conj [])
                       (assoc item :source module-id))))))))
    {:qs/workbench 1
     :space space-name
     :api 1
     :config (into {} (remove (fn [[_ values]] (empty? values))) config)
     :provenance {:config provenance}
     :layout (layout-plan modules config)
     :regions (into (sorted-map)
                    (map (fn [[region values]]
                           [region
                            (into {}
                                  (map (fn [[kind items]]
                                         [kind (sort-items items)])
                                       values))]))
                    @regions)}))
