(ns qs.revision.model
  "Small pure revision shapes. These are not a storage schema.")

(def statuses #{:added :modified :deleted :renamed})

(defn status? [value]
  (contains? statuses value))

(defn tree-changes
  "Diff two path -> blob-id maps. Renames are intentionally add + delete;
  Git itself may detect a rename when a commit is read back."
  [old-tree new-tree]
  (let [old-tree (or old-tree {})
        new-tree (or new-tree {})
        paths (sort (set (concat (keys old-tree) (keys new-tree))))]
    (->> paths
         (keep (fn [path]
                 (let [before (get old-tree path)
                       after (get new-tree path)]
                   (cond
                     (nil? before) {:path path :status :added :sha after}
                     (nil? after) {:path path :status :deleted :sha before}
                     (not= before after) {:path path :status :modified :sha after}
                     :else nil))))
         vec)))

(defn commit-summary
  "Project a parsed commit to the stable API fields."
  [commit]
  (select-keys commit [:rev :parents :author :created-at :message :changes :operation-id]))
