(ns qs.discovery
  "Plugin discovery: feature packages under `plugins/` plus the static
  registry index. A plugin directory carries `package.json` (required by DSH
  and by packaging) and `plugin.edn` (the quicksilver manifest)."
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
         (sort))
    []))

(defn- safe-read [read file]
  (try
    (when (node-fs/existsSync file) (read file))
    (catch :default error
      (.error js/console (str "qs: cannot read " file ": " (.-message error)))
      nil)))

(defn- plugin-entry [plugins-dir dir-name]
  (let [dir (path/join plugins-dir dir-name)
        package (safe-read fs/read-json (path/join dir "package.json"))
        manifest (safe-read fs/read-edn (path/join dir "plugin.edn"))
        problems (cond-> []
                   (nil? package) (conj "missing or invalid package.json")
                   (nil? manifest) (conj "missing or invalid plugin.edn"))]
    {:id (:id manifest)
     :dir dir-name
     :name (:name package)
     :version (:version package)
     :description (:description package)
     :manifest manifest
     :problems problems}))

(defn plugins
  "Lists feature packages in the configured plugins directory."
  [cfg]
  (let [plugins-dir (:plugins-dir cfg)]
    (mapv (fn [dir-name] (plugin-entry plugins-dir dir-name))
          (subdirectories plugins-dir))))

(defn registry
  "Reads the static registry index."
  [cfg]
  (let [file (:registry-file cfg)]
    (if (and file (node-fs/existsSync file))
      (fs/read-json file)
      {:schemaVersion 1 :plugins []})))

(defn report
  "One payload describing what this server can serve and install."
  [cfg]
  {:root (:root cfg)
   :generatedAt (js/Date.)
   :plugins (plugins cfg)
   :registry (registry cfg)})
