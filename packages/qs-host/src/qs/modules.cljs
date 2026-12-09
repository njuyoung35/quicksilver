(ns qs.modules
  "Loads plugin definitions on disk.

  A plugin directory holds `plugin.edn` and lists:
  - `:view-containers` — layout regions and their sizes/rules
  - `:views` — views and their placements into containers
  - `:modules` — feature modules; code modules use `*.mod.cljc` and are
    loaded at boot (self-contained manifest), EDN module definitions remain data.

  Broken definitions are reported as diagnostics instead of failing the server."
  (:require [clojure.string :as str]
            [qs.fs :as fs]
            [qs.plugin-paths :as plugin-paths]
            ["node:fs" :as node-fs]
            ["node:path" :as path]))

(defn- read-edn-safe [file]
  (try
    (fs/read-edn file)
    (catch :default error
      {:qs/error (.-message error)})))

(defn- placement-problems [placement]
  (cond-> []
    (not (map? placement)) (conj "placement must be a map")
    (and (map? placement) (not (string? (:container placement))))
    (conj "placement :container must be a string")
    (and (map? placement) (not (contains? #{:items :toolbar} (:slot placement))))
    (conj "placement :slot must be :items or :toolbar")))

(defn- container-problems [definition]
  (cond-> []
    (not= 1 (:qs/container definition))
    (conj "missing or invalid :qs/container (expected 1)")
    (not (and (string? (:id definition)) (seq (:id definition))))
    (conj "missing :id")
    (not (keyword? (:region definition)))
    (conj "missing :region keyword")
    (not (keyword? (:layout definition)))
    (conj "missing :layout keyword")
    (and (contains? definition :size) (not (map? (:size definition))))
    (conj ":size must be a map")
    (and (contains? definition :rules) (not (map? (:rules definition))))
    (conj ":rules must be a map")))

(defn- view-problems [definition]
  (let [placements (:placements definition)]
    (cond-> []
      (not= 1 (:qs/view definition))
      (conj "missing or invalid :qs/view (expected 1)")
      (not (and (string? (:id definition)) (seq (:id definition))))
      (conj "missing :id")
      (not (and (string? (:title definition)) (seq (:title definition))))
      (conj "missing :title")
      (not (keyword? (:type definition)))
      (conj "missing :type keyword")
      (not (vector? placements))
      (conj "missing :placements vector")
      (and (vector? placements) (some (fn [p] (seq (placement-problems p))) placements))
      (conj "invalid placement"))))

(defn- module-problems [definition]
  (cond-> []
    (not= 1 (:qs/module definition)) (conj "missing or invalid :qs/module (expected 1)")
    (not (and (string? (:id definition)) (seq (:id definition)))) (conj "missing :id")
    (not (and (string? (:title definition)) (seq (:title definition)))) (conj "missing :title")
    (not (string? (:version definition))) (conj "missing :version")
    (not (integer? (:api definition))) (conj "missing :api")))

(defn- definition-problems [kind definition]
  (case kind
    :view (view-problems definition)
    :container (container-problems definition)
    :module (module-problems definition)))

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

(defn- metadata-problems [manifest]
  (into [] (concat (label-problems manifest :categories)
                   (label-problems manifest :tags))))

(defn- load-definition [plugin-dir rel kind]
  (let [root (path/resolve plugin-dir)
        file (path/resolve root rel)
        inside? (str/starts-with? file (str root path/sep))]
    (cond
      (not inside?)
      {:path rel :definition nil :problems [(str "definition path escapes plugin: " rel)]}

      (not (node-fs/existsSync file))
      {:path rel :definition nil :problems [(str "definition file missing: " rel)]}

      :else
      (let [definition (if (str/starts-with? (node-fs/realpathSync file) (str (node-fs/realpathSync root) path/sep))
                         (read-edn-safe file)
                         {:qs/error "definition path escapes plugin"})]
        (if (contains? definition :qs/error)
          {:path rel :definition nil :problems [(str "cannot read " rel ": " (:qs/error definition))]}
          {:path rel :definition definition :problems (definition-problems kind definition)})))))

(defn- code-module? [rel]
  (some (fn [extension] (str/ends-with? (str/lower-case rel) extension))
        [".clj" ".cljc" ".cljs"]))

(defn- load-list [plugin-dir manifest key kind]
  (let [rels (get manifest key)]
    (if (vector? rels)
      (mapv (fn [rel]
              (if-not (string? rel)
                {:path (str rel) :definition nil
                 :problems ["definition path must be a string"]}
                (if (code-module? rel)
                  {:path rel :definition nil :problems [] :code true}
                  (load-definition plugin-dir rel kind))))
            rels)
      [])))

(defn- feature-spec-problems [id spec]
  (cond-> []
    (not (or (keyword? id) (string? id))) (conj "feature id must be a string or keyword")
    (not (map? spec)) (conj "feature spec must be a map")
    (and (map? spec) (not (string? (:source spec)))) (conj "feature :source must be a string")
    (and (map? spec) (contains? spec :default) (not (boolean? (:default spec))))
    (conj "feature :default must be boolean")))

(defn- feature-entries [plugin-dir id rel definition]
  (let [root (path/resolve plugin-dir)
        file (path/resolve root rel)
        inside? (str/starts-with? file (str root path/sep))
        feature (if inside? (read-edn-safe file) {:qs/error "feature path escapes plugin"})]
    (if (contains? feature :qs/error)
      {:views [] :containers [] :problems [(str "cannot read feature " id ": " (:qs/error feature))]}
      (let [views (get-in feature [:contributes :views] [])
            containers (get-in feature [:contributes :view-containers] [])
            problems (cond-> []
                       (not= 1 (:qs/feature feature)) (conj "missing or invalid :qs/feature (expected 1)")
                       (not (vector? views)) (conj "feature :views must be a vector")
                       (not (vector? containers)) (conj "feature :view-containers must be a vector"))
            view-entries (mapv (fn [view]
                                {:path rel :definition view
                                 :problems (if (map? view) (view-problems view) ["view must be a map"])})
                              views)
            container-entries (mapv (fn [container]
                                     {:path rel :definition container
                                      :problems (if (map? container) (container-problems container) ["container must be a map"])})
                                   containers)]
        {:views view-entries :containers container-entries :problems problems}))))

(defn- load-features [plugin-dir features]
  (let [loaded (atom [])
        problems (atom [])]
    (doseq [[raw-id spec] (sort-by (comp str key) features)
            :let [id (name raw-id)
                  problems-for (feature-spec-problems raw-id spec)]]
      (if (seq problems-for)
        (swap! problems into (map #(str "feature " id ": " %) problems-for))
        (if (false? (:default spec))
          nil
          (let [rel (:source spec)
                code? (code-module? rel)
                entry (if code?
                        {:path rel :definition nil :problems [] :code true}
                        (feature-entries plugin-dir id rel nil))]
            (if code?
              (swap! loaded conj {:kind :code :id id :spec spec :entry entry})
              (do
                (swap! problems into (map #(str "feature " id ": " %) (:problems entry)))
                (swap! loaded conj {:kind :data :id id :spec spec
                                    :views (:views entry) :containers (:containers entry)})))))))
    (let [loaded-ids (set (map :id @loaded))
          missing (for [feature @loaded
                        requirement (or (get-in feature [:spec :requires]) [])
                        :when (not (contains? loaded-ids (name requirement)))]
                    (str "feature " (:id feature) ": missing required feature " requirement))]
      {:features @loaded :problems (into @problems missing)})))



(defn- load-plugin [plugins-dir dir-name]
  (let [dir (path/join plugins-dir dir-name)
        manifest-file (path/join dir "plugin.edn")]
    (if-not (node-fs/existsSync manifest-file)
      {:id dir-name :dir dir :manifest nil
       :views [] :containers [] :modules []
       :problems ["plugin.edn missing"]}
      (let [manifest (read-edn-safe manifest-file)]
        (if (contains? manifest :qs/error)
          {:id dir-name :dir dir :manifest nil
           :views [] :containers [] :modules []
           :problems [(str "cannot read plugin.edn: " (:qs/error manifest))]}
          (let [lists [:views :view-containers :modules]
                features (:features manifest)
                feature-specs? (map? features)
                problems (cond-> []
                           (not= 1 (:qs/plugin manifest))
                           (conj "missing or invalid :qs/plugin (expected 1)")

                           (not (and (string? (:id manifest)) (seq (:id manifest))))
                           (conj "missing :id")

                           (and (contains? manifest :features) (not (map? features)))
                           (conj ":features must be a map")

                           (and (not feature-specs?) (not-any? #(contains? manifest %) lists))
                           (conj "missing :views, :view-containers, :modules or :features")

                           (and (contains? manifest :views) (not (vector? (:views manifest))))
                           (conj ":views must be a vector")

                           (and (contains? manifest :view-containers)
                                (not (vector? (:view-containers manifest))))
                           (conj ":view-containers must be a vector")

                           (and (contains? manifest :modules) (not (vector? (:modules manifest))))
                           (conj ":modules must be a vector"))
                problems (into problems (metadata-problems manifest))
                feature-data (if feature-specs? (load-features dir features)
                                 {:features [] :problems []})
                feature-views (mapcat (fn [feature] (or (:views feature) [])) (:features feature-data))
                feature-containers (mapcat (fn [feature] (or (:containers feature) [])) (:features feature-data))
                feature-modules (map (fn [feature] (:entry feature))
                                     (filter #(= :code (:kind %)) (:features feature-data)))]
            {:id (:id manifest) :dir dir :manifest manifest
             :categories (:categories manifest)
             :tags (:tags manifest)
             :features (:features feature-data)
             :views (into (load-list dir manifest :views :view) feature-views)
             :containers (into (load-list dir manifest :view-containers :container) feature-containers)
             :modules (into (load-list dir manifest :modules :module) feature-modules)
             :problems (into problems (:problems feature-data))}))))))

(defn load-all
  "Loads every plugin directory under `plugins-dir`."
  [plugins-dir]
  (if (and plugins-dir (node-fs/existsSync plugins-dir))
    (mapv (fn [dir-name] (load-plugin plugins-dir dir-name)) (plugin-paths/directories plugins-dir))
    []))

(defn load-selected
  "Reads only explicitly selected legacy directories; a missing or mismatched ID is a diagnostic."
  [plugins-dir plugin-ids]
  (let [available (set (plugin-paths/directories plugins-dir))]
    (mapv (fn [id]
            (if (contains? available id)
              (let [plugin (load-plugin plugins-dir id)]
                (if (= id (:id plugin)) plugin
                    (update plugin :problems conj (str "expected legacy manifest ID " id))))
              {:id id :problems ["selected plugin directory missing"]}))
          (sort plugin-ids))))

(defn- valid-definitions [plugins key]
  (mapcat (fn [plugin]
            (when (empty? (:problems plugin))
              (keep (fn [entry]
                      (when (and (:definition entry) (empty? (:problems entry)))
                        (assoc (:definition entry)
                               :plugin-id (:id plugin)
                               :definition-path (:path entry))))
                    (get plugin key))))
          plugins))

(defn valid-views [plugins] (valid-definitions plugins :views))
(defn valid-containers [plugins] (valid-definitions plugins :containers))
(defn valid-modules [plugins] (valid-definitions plugins :modules))

(defn diagnostics
  "Human-readable loader problems."
  [plugins]
  (mapcat (fn [plugin]
            (concat
             (map (fn [problem] (str (:id plugin) ": " problem)) (:problems plugin))
             (for [[kind entries] [[:view (:views plugin)]
                                   [:container (:containers plugin)]
                                   [:module (:modules plugin)]
                                   [:feature (get plugin :features [])]]
                   entry entries
                   problem (if (= kind :feature) [] (:problems entry))]
               (str (:id plugin) "/" (:path entry) " (" (name kind) "): " problem))))
          plugins))
