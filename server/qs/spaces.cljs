(ns qs.spaces
  "Spaces are directories of Markdown pages. The registry lives in
  `<root>/spaces.json`; a space's `:path` is relative to the server root unless
  it is absolute (a space hosted in place, such as this repository's docs/)."
  (:require [clojure.string :as str]
            [qs.fs :as fs]
            ["node:fs" :as node-fs]
            ["node:path" :as path]))

(defn registry-file [cfg]
  (path/join (:root cfg) "spaces.json"))

(defn load
  "Reads the space registry; an absent or unreadable file is an empty list."
  [cfg]
  (let [file (registry-file cfg)]
    (if (node-fs/existsSync file)
      (or (:spaces (fs/read-json file)) [])
      [])))

(defn- resolved-path [cfg space]
  (let [p (:path space)]
    (if (path/isAbsolute p) p (path/join (:root cfg) p))))

(defn ensure!
  "Creates the registry, the default notes space, and the docs space entry.
  Existing registry entries are preserved; the docs entry follows the
  configured docs directory if it moved."
  [cfg]
  (let [file (registry-file cfg)]
    (when-not (node-fs/existsSync file)
      (fs/ensure-dir! (path/join (:root cfg) "spaces" "notes"))
      (fs/write-json! file {:version 1
                            :spaces [{:name "notes"
                                      :path "spaces/notes"
                                      :createdAt (js/Date.)}]}))
    (when-let [docs (:docs-dir cfg)]
      (when (node-fs/existsSync docs)
        (let [current (load cfg)
              resolved (path/resolve docs)
              entry (first (filter (fn [space] (= "docs" (:name space))) current))
              updated (cond
                        (nil? entry)
                        (conj current {:name "docs" :path resolved :kind "docs"})
                        (not= resolved (:path entry))
                        (mapv (fn [space]
                                (if (= "docs" (:name space))
                                  (assoc space :path resolved :kind "docs")
                                  space))
                              current)
                        :else current)]
          (when-not (= current updated)
            (fs/write-json! file {:version 1 :spaces updated})))))
    (load cfg)))

(defn find-space [cfg name]
  (first (filter (fn [space] (= name (:name space))) (load cfg))))

(defn list-spaces
  "Registry entries with their resolved server-side paths."
  [cfg]
  (mapv (fn [space] (assoc space :resolvedPath (resolved-path cfg space))) (load cfg)))

(defn space-root [cfg name]
  (when-let [space (find-space cfg name)]
    (resolved-path cfg space)))

(defn- markdown? [name]
  (boolean (re-find #"\.(md|markdown)$" name)))

(defn- walk [root dir acc]
  (let [entries (.readdirSync node-fs dir #js {:withFileTypes true})]
    (reduce (fn [acc entry]
              (let [name (.-name entry)
                    full (path/join dir name)]
                (cond
                  (.isDirectory entry)
                  (if (str/starts-with? name ".") acc (walk root full acc))

                  (and (.isFile entry) (markdown? name))
                  (conj acc (path/relative root full))

                  :else acc)))
            acc entries)))

(defn pages
  "Relative Markdown page paths in a space, sorted."
  [cfg name]
  (when-let [root (space-root cfg name)]
    (when (node-fs/existsSync root)
      (vec (sort (walk root root []))))))

(defn- safe-page-path
  "Resolves `rel` inside `root`; nil for paths that leave the space."
  [root rel]
  (when (string? rel)
    (let [root (path/resolve root)
          target (path/resolve root rel)
          prefix (str root path/sep)]
      (when (str/starts-with? target prefix)
        target))))

(defn parse-frontmatter
  "Splits an optional leading YAML-ish `---` block into simple key/value pairs."
  [text]
  (if-let [matched (re-matches #"(?s)^---\r?\n(.*?)\r?\n---\r?\n?(.*)$" text)]
    (let [head (nth matched 1)
          body (nth matched 2)
          fields (into {}
                       (keep (fn [line]
                               (when-let [kv (re-matches #"^\s*([A-Za-z0-9_-]+)\s*:\s*(.*)$" line)]
                                 [(keyword (nth kv 1)) (nth kv 2)]))
                             (str/split-lines head)))]
      {:frontmatter fields :body body})
    {:frontmatter {} :body text}))

(defn read-page
  "Reads one Markdown page from a space; nil when absent or outside the space."
  [cfg name rel]
  (when-let [root (space-root cfg name)]
    (when-let [file (safe-page-path root rel)]
      (when (and (node-fs/existsSync file) (.isFile (node-fs/statSync file)))
        (let [text (node-fs/readFileSync file "utf8")]
          (merge {:path rel} (parse-frontmatter text)))))))
