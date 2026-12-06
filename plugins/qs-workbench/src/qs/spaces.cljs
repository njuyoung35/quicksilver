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

(defn- manifest-entries
  "Resolves the workspace spaces manifest into registry entries. Paths are
  relative to the manifest file unless absolute."
  [file]
  (let [manifest (fs/read-edn file)
        base (path/dirname file)]
    (mapv (fn [entry]
            (let [p (:path entry)]
              (assoc entry
                     :path (if (path/isAbsolute p) p (path/resolve base p))
                     :kind (or (:kind entry) "space"))))
          (:spaces manifest))))

(defn- merge-entries
  "Merges manifest entries into the registry by name, preserving order."
  [current entries]
  (reduce (fn [acc entry]
            (let [index (first (keep-indexed
                                (fn [i existing]
                                  (when (= (:name existing) (:name entry)) i))
                                acc))]
              (if (nil? index)
                (conj acc entry)
                (assoc acc index (merge (nth acc index) entry)))))
          current
          entries))

(defn ensure!
  "Creates the registry and the default notes space, then applies the
  workspace spaces manifest (for example docs/ and monospace/)."
  [cfg]
  (let [file (registry-file cfg)]
    (when-not (node-fs/existsSync file)
      (fs/ensure-dir! (path/join (:root cfg) "spaces" "notes"))
      (fs/write-json! file {:version 1
                            :spaces [{:name "notes"
                                      :path "spaces/notes"
                                      :createdAt (js/Date.)}]}))
    (when-let [spaces-file (:spaces-file cfg)]
      (when (node-fs/existsSync spaces-file)
        (let [current (load cfg)
              updated (merge-entries current (manifest-entries spaces-file))]
          (when-not (= current updated)
            (fs/write-json! file {:version 1 :spaces updated})))))
    (load cfg)))

(defn default-space
  "The manifest default space, falling back to the first registered space."
  [cfg]
  (let [manifest (when-let [file (:spaces-file cfg)]
                   (when (node-fs/existsSync file)
                     (try (fs/read-edn file) (catch :default _ nil))))
        spaces (load cfg)
        configured (:default manifest)]
    (or (when configured
          (some (fn [space] (when (= configured (:name space)) (:name space))) spaces))
        (:name (first spaces)) "docs")))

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

(declare pages)

(defn- dirs-walk [root dir acc]
  (let [entries (.readdirSync node-fs dir #js {:withFileTypes true})]
    (reduce (fn [acc entry]
              (let [name (.-name entry)]
                (if (and (.isDirectory entry) (not (str/starts-with? name ".")))
                  (let [full (path/join dir name)
                        relative (path/relative root full)]
                    (dirs-walk root full (conj acc relative)))
                  acc)))
            acc
            entries)))

(defn folders
  "Relative directory paths in a space, including empty directories."
  [cfg name]
  (when-let [root (space-root cfg name)]
    (when (node-fs/existsSync root)
      (vec (sort (dirs-walk root root []))))))

(defn special-paths
  "Reserved, space-relative paths that have special semantics.

  `Library/` is the space library, `config.md` is the space configuration page,
  and `Library/Objects.md` is the visible object/PIM model page. These are
  returned to clients and indexed as ordinary pages where applicable."
  []
  {:library "Library"
   :config "config.md"
   :object-model "Library/Objects.md"})

(defn- folder-empty? [page-set prefix]
  (not-any? (fn [path] (or (= path prefix) (str/starts-with? path (str prefix "/")))) page-set))

(defn- tree-level [page-set pages folders prefix]
  (let [base (if (seq prefix) (str prefix "/") "")
        folders-here (->> folders
                          (keep (fn [path]
                                  (when (str/starts-with? path base)
                                    (let [rest (subs path (count base))]
                                      (when (and (seq rest) (not (str/includes? rest "/")))
                                        rest)))))
                          distinct
                          sort)
        pages-here (->> pages
                        (keep (fn [path]
                                (let [index (str/last-index-of path "/")
                                      parent (if index (subs path 0 index) "")]
                                  (when (= parent prefix)
                                    (subs path (count base))))))
                        sort)
        folder-nodes (for [name folders-here
                           :let [path (str base name)]]
                       {:type "folder"
                        :name name
                        :path path
                        :children (tree-level page-set pages folders path)
                        :empty (folder-empty? page-set path)})
        page-nodes (for [name pages-here]
                     {:type "page" :name name :path (str base name)})]
    (vec (concat folder-nodes page-nodes))))

(defn tree
  "Pages plus all directories (empty ones included), for the explorer.

  The nested `:tree` is the server-owned representation consumed by clients;
  `:pages` and `:folders` remain for compatibility/other consumers."
  [cfg name]
  (when-let [page-list (pages cfg name)]
    (let [folder-list (or (folders cfg name) [])]
      {:space name
       :special (special-paths)
       :folders folder-list
       :pages page-list
       :tree (tree-level (set page-list) page-list folder-list "")})))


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
      {:frontmatter fields :frontmatter-text (nth matched 1) :body body})
    {:frontmatter {} :body text}))

(defn write-page!
  "Atomically writes a Markdown page; false when the target is invalid."
  [cfg name rel text]
  (when (and (string? rel) (or (str/ends-with? rel ".md") (str/ends-with? rel ".markdown")))
    (when-let [root (space-root cfg name)]
      (when-let [file (safe-page-path root rel)]
        (try
          (let [tmp (str file ".tmp-" (.-pid js/process) "-" (.getTime (js/Date.)))]
            (node-fs/writeFileSync tmp text)
            (node-fs/renameSync tmp file)
            true)
          (catch :default error
            (.error js/console (str "qs: cannot write " rel ": " (.-message error)))
            false))))))

(declare read-page)

(defn overview
  "Aggregate counts for the dock: pages, tasks, wiki links, top tags."
  [cfg name]
  (when-let [page-list (pages cfg name)]
    (let [bodies (keep (fn [rel]
                         (try (:body (read-page cfg name rel))
                              (catch :default _ nil)))
                       page-list)
          joined (str/join "\n" bodies)
          open-tasks (count (re-seq #"(?m)^\s*[-*]\s*\[ \]" joined))
          done-tasks (count (re-seq #"(?m)^\s*[-*]\s*\[[xX]\]" joined))
          links (count (re-seq #"\[\[[^\]]+\]\]" joined))
          tags (->> (re-seq #"(?:^|\s)#([A-Za-z0-9_/-]+)" joined)
                    (map second)
                    frequencies
                    (sort-by second >)
                    (take 12)
                    (mapv (fn [[tag n]] {:tag tag :count n})))]
      {:space name
       :pages (count page-list)
       :tasks {:open open-tasks :done done-tasks}
       :links links
       :tags tags})))

(defn read-page
  "Reads one Markdown page from a space; nil when absent or outside the space."
  [cfg name rel]
  (when-let [root (space-root cfg name)]
    (when-let [file (safe-page-path root rel)]
      (when (and (node-fs/existsSync file) (.isFile (node-fs/statSync file)))
        (let [text (node-fs/readFileSync file "utf8")]
          (merge {:path rel} (parse-frontmatter text)))))))

;; --- Explorer file operations -------------------------------------------------

(defn- safe-rel-path
  "Resolves a relative path (empty means the space root) inside `root`."
  [root rel]
  (when (string? rel)
    (let [root (path/resolve root)
          target (path/resolve root rel)]
      (when (or (= target root) (str/starts-with? target (str root path/sep)))
        target))))

(defn- valid-name?
  "Rejects path separators, traversal names and hidden dot names."
  [name]
  (and (string? name)
       (not (str/blank? name))
       (not (contains? #{"." ".."} name))
       (not (re-find #"[/\\\u0000]" name))
       (not (str/starts-with? name "."))))

(defn- page-filename [name]
  (cond
    (markdown? name) name
    (str/includes? name ".") nil
    :else (str name ".md")))

(defn- result-error [message]
  {:ok false :error message})

(defn- unique-target
  "Appends a numeric suffix until `target` does not exist."
  [target]
  (if-not (node-fs/existsSync target)
    target
    (let [dir (path/dirname target)
          ext (path/extname target)
          base (path/basename target ext)]
      (loop [n 2]
        (let [candidate (path/join dir (str base "-" n ext))]
          (if (node-fs/existsSync candidate)
            (recur (inc n))
            candidate))))))

(defn create-page!
  "Creates an empty Markdown page under `parent`; returns {:ok path}."
  [cfg space parent name]
  (if-let [root (space-root cfg space)]
    (let [parent (or parent "")
          parent-dir (safe-rel-path root parent)
          filename (page-filename (or name "untitled"))]
      (cond
        (not parent-dir) (result-error "invalid parent path")
        (not (and (node-fs/existsSync parent-dir)
                  (.isDirectory (node-fs/statSync parent-dir))))
        (result-error "parent folder not found")
        (not filename) (result-error "page name must end in .md or .markdown")
        (not (valid-name? filename)) (result-error "invalid page name")
        :else
        (let [target (path/join parent-dir filename)]
          (if (node-fs/existsSync target)
            (result-error (str "already exists: " (path/relative root target)))
            (try
              (node-fs/writeFileSync target "")
              {:ok true :path (path/relative root target)}
              (catch :default error
                (result-error (.-message error))))))))
    (result-error "unknown space")))

(defn create-folder!
  "Creates a directory under `parent`; returns {:ok path}."
  [cfg space parent name]
  (if-let [root (space-root cfg space)]
    (let [parent (or parent "")
          parent-dir (safe-rel-path root parent)]
      (cond
        (not parent-dir) (result-error "invalid parent path")
        (not (and (node-fs/existsSync parent-dir)
                  (.isDirectory (node-fs/statSync parent-dir))))
        (result-error "parent folder not found")
        (not (valid-name? name)) (result-error "invalid folder name")
        :else
        (let [target (path/join parent-dir name)]
          (if (node-fs/existsSync target)
            (result-error (str "already exists: " (path/relative root target)))
            (try
              (node-fs/mkdirSync target)
              {:ok true :path (path/relative root target)}
              (catch :default error
                (result-error (.-message error))))))))
    (result-error "unknown space")))

(defn rename!
  "Renames a page/folder in place; returns {:ok path}. Pages keep their extension."
  [cfg space rel name]
  (if-let [root (space-root cfg space)]
    (let [source (safe-rel-path root rel)]
      (cond
        (or (not source) (= source (path/resolve root))) (result-error "invalid source path")
        (not (node-fs/existsSync source)) (result-error "path not found")
        (not (valid-name? name)) (result-error "invalid name")
        :else
        (let [file? (.isFile (node-fs/statSync source))
              target-name (if file?
                            (if (str/includes? name ".")
                              name
                              (str name (path/extname source)))
                            name)
              _ (when (and file? (not (markdown? target-name)))
                  (throw (ex-info "page name must end in .md or .markdown" {})))
              target (path/join (path/dirname source) target-name)]
          (cond
            (node-fs/existsSync target) (result-error (str "already exists: " (path/relative root target)))
            :else
            (try
              (node-fs/renameSync source target)
              {:ok true :path (path/relative root target)}
              (catch :default error
                (result-error (.-message error))))))))
    (result-error "unknown space")))

(defn move-page!
  "Moves a page into another directory; returns {:ok path}."
  [cfg space rel target-dir]
  (if-let [root (space-root cfg space)]
    (let [source (safe-rel-path root rel)
          target-dir (safe-rel-path root (or target-dir ""))]
      (cond
        (or (not source) (= source (path/resolve root))) (result-error "invalid source path")
        (not (node-fs/existsSync source)) (result-error "page not found")
        (not (and target-dir (node-fs/existsSync target-dir)
                  (.isDirectory (node-fs/statSync target-dir))))
        (result-error "target folder not found")
        :else
        (let [target (path/join target-dir (path/basename source))]
          (cond
            (not (.isFile (node-fs/statSync source))) (result-error "only pages can be moved")
            (= source target) (result-error "page is already in that folder")
            (node-fs/existsSync target) (result-error (str "already exists: " (path/relative root target)))
            :else
            (try
              (node-fs/renameSync source target)
              {:ok true :path (path/relative root target)}
              (catch :default error
                (result-error (.-message error))))))))
    (result-error "unknown space")))

(defn trash!
  "Moves a page/folder into the hidden .trash directory; returns {:ok path}."
  [cfg space rel]
  (if-let [root (space-root cfg space)]
    (let [source (safe-rel-path root rel)]
      (cond
        (or (not source) (= source (path/resolve root))) (result-error "invalid source path")
        (not (node-fs/existsSync source)) (result-error "path not found")
        :else
        (try
          (let [trash (path/join root ".trash")
                _ (node-fs/mkdirSync trash #js {:recursive true})
                stamp (.toISOString (js/Date.))
                safe-stamp (str/replace stamp #"[:.]" "-")
                target (unique-target (path/join trash (str safe-stamp "-" (path/basename source))))]
            (node-fs/renameSync source target)
            {:ok true :path (path/relative root target)})
          (catch :default error
            (result-error (.-message error))))))
    (result-error "unknown space")))
