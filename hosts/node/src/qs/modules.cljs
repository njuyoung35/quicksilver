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
                problems (cond-> []
                           (not= 1 (:qs/plugin manifest))
                           (conj "missing or invalid :qs/plugin (expected 1)")

                           (not (and (string? (:id manifest)) (seq (:id manifest))))
                           (conj "missing :id")

                           (not-any? #(contains? manifest %) lists)
                           (conj "missing :views, :view-containers or :modules")

                           (and (contains? manifest :views) (not (vector? (:views manifest))))
                           (conj ":views must be a vector")

                           (and (contains? manifest :view-containers)
                                (not (vector? (:view-containers manifest))))
                           (conj ":view-containers must be a vector")

                           (and (contains? manifest :modules) (not (vector? (:modules manifest))))
                           (conj ":modules must be a vector"))]
            {:id (:id manifest) :dir dir :manifest manifest
             :views (load-list dir manifest :views :view)
             :containers (load-list dir manifest :view-containers :container)
             :modules (load-list dir manifest :modules :module)
             :problems problems}))))))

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
                                   [:module (:modules plugin)]]
                   entry entries
                   problem (:problems entry)]
               (str (:id plugin) "/" (:path entry) " (" (name kind) "): " problem))))
          plugins))
