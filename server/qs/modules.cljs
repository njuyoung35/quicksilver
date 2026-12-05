(ns qs.modules
  "Loads qs modules from plugins on disk.

  A plugin directory holds `plugin.edn` (composition) and its `modules/*.edn`.
  A module is self-contained EDN; the loader validates the required fields and
  reports diagnostics instead of failing the server."
  (:require [clojure.string :as str]
            [qs.fs :as fs]
            ["node:fs" :as node-fs]
            ["node:path" :as path]))

(defn- subdirectories [dir]
  (if (node-fs/existsSync dir)
    (->> (.readdirSync node-fs dir #js {:withFileTypes true})
         (filter (fn [entry] (.isDirectory entry)))
         (map (fn [entry] (.-name entry)))
         (filter (fn [name] (not (str/starts-with? name "_"))))
         (filter (fn [name] (not (str/starts-with? name "."))))
         sort)
    []))

(defn- read-edn-safe [file]
  (try
    (fs/read-edn file)
    (catch :default error
      {:qs/error (.-message error)})))

(defn- module-problems [module]
  (cond-> []
    (not= 1 (:qs/module module)) (conj "missing or invalid :qs/module (expected 1)")
    (not (and (string? (:id module)) (seq (:id module)))) (conj "missing :id")
    (not (and (string? (:title module)) (seq (:title module)))) (conj "missing :title")
    (not (string? (:version module))) (conj "missing :version")
    (not (integer? (:api module))) (conj "missing :api")))

(defn- load-module [plugin-dir rel]
  (let [root (path/resolve plugin-dir)
        file (path/resolve root rel)
        inside? (str/starts-with? file (str root path/sep))]
    (cond
      (not inside?)
      {:path rel :module nil :problems [(str "module path escapes plugin: " rel)]}

      (not (node-fs/existsSync file))
      {:path rel :module nil :problems [(str "module file missing: " rel)]}

      :else
      (let [module (read-edn-safe file)]
        (if (contains? module :qs/error)
          {:path rel :module nil :problems [(str "cannot read " rel ": " (:qs/error module))]}
          {:path rel :module module :problems (module-problems module)})))))

(defn- load-plugin [plugins-dir dir-name]
  (let [dir (path/join plugins-dir dir-name)
        manifest-file (path/join dir "plugin.edn")]
    (if-not (node-fs/existsSync manifest-file)
      {:id dir-name :dir dir :manifest nil :modules [] :problems ["plugin.edn missing"]}
      (let [manifest (read-edn-safe manifest-file)]
        (if (contains? manifest :qs/error)
          {:id dir-name :dir dir :manifest nil :modules []
           :problems [(str "cannot read plugin.edn: " (:qs/error manifest))]}
          (let [problems (cond-> []
                           (not= 1 (:qs/plugin manifest))
                           (conj "missing or invalid :qs/plugin (expected 1)")

                           (not (and (string? (:id manifest)) (seq (:id manifest))))
                           (conj "missing :id")

                           (not (vector? (:modules manifest)))
                           (conj "missing :modules vector"))

                modules (if (vector? (:modules manifest))
                          (mapv (fn [rel] (load-module dir rel)) (:modules manifest))
                          [])]
            {:id (:id manifest) :dir dir :manifest manifest :modules modules :problems problems}))))))

(defn load-all
  "Loads every plugin directory under `plugins-dir`."
  [plugins-dir]
  (if (and plugins-dir (node-fs/existsSync plugins-dir))
    (mapv (fn [dir-name] (load-plugin plugins-dir dir-name)) (subdirectories plugins-dir))
    []))

(defn valid-modules
  "Modules whose plugin and module validation both passed."
  [plugins]
  (mapcat (fn [plugin]
            (when (empty? (:problems plugin))
              (keep (fn [entry]
                      (when (and (:module entry) (empty? (:problems entry)))
                        (assoc (:module entry)
                               :plugin-id (:id plugin)
                               :module-path (:path entry))))
                    (:modules plugin))))
          plugins))

(defn diagnostics
  "Human-readable loader problems."
  [plugins]
  (mapcat (fn [plugin]
            (concat
             (map (fn [problem] (str (:id plugin) ": " problem)) (:problems plugin))
             (mapcat (fn [entry]
                       (map (fn [problem]
                              (str (:id plugin) "/" (:path entry) ": " problem))
                            (:problems entry)))
                     (:modules plugin))))
          plugins))
