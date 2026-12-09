(ns qs.workbench.legacy-plan
  "Normalizes v1 manifests into a validated Workbench definition snapshot."
  (:require [qs.core.registry :as registry]
            [qs.modules :as modules]))

(def ^:private points #{:plugin :view :container :data-module :code-feature})

(defn- entry [point id value owner requires]
  {:point point :id id :value value :owner owner :requires requires})

(defn- containers [definitions owner]
  (mapv #(entry :container (:id %) % (merge owner (select-keys % [:definition-path])) []) definitions))

(defn- views [definitions owner]
  (mapv (fn [definition]
          (entry :view (:id definition) definition (merge owner (select-keys definition [:definition-path]))
                 (mapv #(vector :container (:container %)) (:placements definition))))
        definitions))

(defn- describe [{:keys [code ref owner owners required-by index]}]
  (case code
    :duplicate-definition (str "duplicate " (pr-str ref) " from " (pr-str owners))
    :missing-definition (str "unknown " (pr-str ref) " referenced by " (pr-str required-by) " from " (pr-str owner))
    :invalid-definition (str "invalid definition #" index " from " (pr-str owner))
    (str code)))

(defn- validate [entries diagnostics]
  (let [result (registry/snapshot points entries)]
    (assoc result :diagnostics (into (vec diagnostics) (map describe) (:problems result)))))

(defn read-plan
  "Reads declarations only. Source references are not loaded or evaluated."
  ([plugins-dir] (read-plan plugins-dir nil))
  ([plugins-dir plugin-ids]
   (let [plugins (if (nil? plugin-ids) (modules/load-all plugins-dir) (modules/load-selected plugins-dir plugin-ids))
        entries (mapcat (fn [{:keys [id dir manifest] :as plugin}]
                          (when (empty? (:problems plugin))
                            (let [owner {:plugin id}
                                  data-modules (modules/valid-modules [plugin])]
                              (concat [(entry :plugin id manifest (assoc owner :definition-path "plugin.edn") [])]
                                      (containers (modules/valid-containers [plugin]) owner)
                                      (views (modules/valid-views [plugin]) owner)
                                      (map #(entry :data-module (str id "/" (:id %)) %
                                                   (assoc owner :definition-path (:definition-path %)) [])
                                           data-modules)
                                      (for [{:keys [code path problems]} (:modules plugin)
                                            :when (and code (empty? problems))]
                                        (entry :code-feature (str id "/" path) {:dir dir :path path :plugin id}
                                               (assoc owner :definition-path path) []))))))
                        plugins)]
     (validate entries (modules/diagnostics plugins)))))

(defn code-features [plan]
  (registry/definitions-at plan :code-feature))

(defn code-modules
  "Deprecated alias for code-features; retained for old call sites."
  [plan]
  (code-features plan))

(defn with-trusted-contributions
  "Combines the loaded first-party module declarations before a listener is mounted."
  [plan modules]
  (let [additional (mapcat (fn [module]
                             (let [owner {:plugin (or (:plugin-id module) (:id module)) :module (:id module)}]
                               (concat (containers (:view-containers module) owner)
                                       (views (:views module) owner))))
                           modules)]
    (validate (into (:entries plan) additional) (:diagnostics plan))))

(defn views-of [plan] (registry/definitions-at plan :view))
(defn containers-of [plan] (registry/definitions-at plan :container))
