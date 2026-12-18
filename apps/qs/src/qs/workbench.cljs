(ns qs.workbench
  "Assembles the workbench EDN from view containers, views and layered config.

  Layers (low to high): definition defaults, server.edn, space.edn, users.edn.
  Device/local and runtime overrides are applied by the client."
  (:require [clojure.string :as str]
            [qs.commands :as commands]
            [qs.contributions :as contributions]
            [qs.fs :as fs]
            [qs.workbench.legacy-plan :as legacy-plan]
            [qs.spaces :as spaces]
            [qs.when :as qswhen]
            ["node:fs" :as node-fs]
            ["node:path" :as path]))

(defn- read-config [file]
  (when (and file (node-fs/existsSync file))
    (try
      (let [data (fs/read-edn file)]
        (when (map? (:config data))
          (into {}
                (map (fn [[definition-id values]]
                       [(keyword (name definition-id))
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

(defn- schemas [definitions]
  (reduce (fn [acc definition]
            (let [definition-id (keyword (:id definition))
                  properties (get-in definition [:config :properties])]
              (if (map? properties)
                (update acc definition-id #(merge (or % {}) properties))
                (update acc definition-id #(or % {})))))
          {}
          definitions))

(defn- defaults [schema]
  (into {}
        (map (fn [[definition-id properties]]
               [definition-id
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
  [definitions cfg space-name]
  (let [schema (schemas definitions)
        base {:config (defaults schema) :provenance {}}
        layers (layer-configs cfg space-name)]
    (reduce
     (fn [{:keys [config provenance]} [layer-name layer]]
       (if-not (map? layer)
         {:config config :provenance provenance}
         (reduce-kv
          (fn [{:keys [config provenance]} definition-id values]
            (if-not (map? values)
              {:config config :provenance provenance}
              (reduce-kv
               (fn [{:keys [config provenance]} prop value]
                 (let [spec (get-in schema [definition-id prop])
                       old (get-in config [definition-id prop])
                       merged (merge-value (:merge spec) old value)]
                   {:config (assoc-in config [definition-id prop] merged)
                    :provenance (assoc provenance
                                       (str (name definition-id) "/" (name prop))
                                       layer-name)}))
               {:config config :provenance provenance}
               values)))
          {:config config :provenance provenance}
          layer)))
     base
     layers)))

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
        false))
    :else true))

(defn- order-key [item]
  [(or (:order item) 100)
   (or (:priority item) 0)
   (str (or (:id item) (:type item) ""))])

(defn- sort-items [items]
  (vec (sort-by order-key items)))

(defn assemble
  "Builds the workbench EDN for one space.

  `:views` holds lightweight view definitions and
  `:containers` holds resolved containers with sorted items."
  [views containers cfg space-name]
  (let [{:keys [config provenance]} (resolve-config (concat views containers) cfg space-name)
        container-index (into {}
                              (map (fn [container]
                                     [(:id container)
                                      (assoc (select-keys container [:id :region :layout :size :rules :slots])
                                             :items []
                                             :toolbar [])]))
                              containers)
        state (atom {:containers container-index :views {} :diagnostics []})]

    (doseq [view views
            :let [view-id (:id view)
                  view-config (get config (keyword view-id))
                  context {:space space-name
                           :config view-config
                           :dirty? false
                           :role :member}]]
      (when (and (not= false (:enabled view-config))
                 (when-true? (:when view) context))
        (swap! state assoc-in [:views view-id]
               (select-keys view [:id :title :type :menus :keybindings]))
        (doseq [placement (:placements view)
                :let [container-id (:container placement)
                      slot (:slot placement)]]
          (if-not (contains? (:containers @state) container-id)
            (swap! state update :diagnostics conj
                   (str "view " view-id ": unknown container " container-id))
            (let [item (merge (select-keys view [:id :title :type :when :menus :keybindings])
                              (:props view)
                              (:props placement)
                              {:source view-id
                               :order (or (:order placement) (:order view) 100)
                               :priority (or (:priority placement) 0)})]
              (swap! state update-in [:containers container-id slot]
                     (fnil conj []) item))))))

    (let [{:keys [containers views diagnostics]} @state]
      {:qs/workbench 1
       :space space-name
       :api 1
       :config (into {} (remove (fn [[_ values]] (empty? values))) config)
       :provenance {:config provenance}
       :views (into (sorted-map) views)
       :containers (into (sorted-map)
                         (map (fn [[id container]]
                                [id (-> container
                                        (update :items (fnil sort-items []))
                                        (update :toolbar (fnil sort-items [])))]))
                         containers)
       :diagnostics (vec diagnostics)})))

(defn payload
  "Assembles the workbench and attaches the command catalog."
  [cfg space]
  (let [{:keys [definition-snapshot command-runtime feature-manifests]} cfg
        snapshot definition-snapshot
        result (assemble (legacy-plan/views-of snapshot) (legacy-plan/containers-of snapshot) cfg space)]
    (qswhen/compile-deep
     (cond-> (assoc (update result :diagnostics
                            (fn [problems]
                              (into (vec (:diagnostics snapshot)) problems)))
                    :commands (->> (commands/metadata command-runtime)
                                   (filter (fn [command]
                                             (or (not (str/starts-with? (:id command) "revision/"))
                                                 (contains? (:revision-spaces cfg) space))))
                                   vec)
                    :command-namespaces (commands/namespaces command-runtime)
                    :devices (contributions/devices feature-manifests)
                    :input-prefixes (contributions/input-prefixes feature-manifests))
       (contains? (:file-observation-spaces cfg) space)
       (assoc :file-observation true)
       (contains? (:revision-spaces cfg) space)
       (assoc :revision true)))))
