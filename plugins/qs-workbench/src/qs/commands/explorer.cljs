(ns qs.commands.explorer
  "Explorer file operations. Mutations run on the server and return generic
  effects; the explorer view supplies names through inline editing."
  (:require [clojure.string :as str]
            [qs.commands :as commands]
            [qs.spaces :as spaces]))

(defn- arg-or-client [ctx args key]
  (or (get args key) (get-in ctx [:client key])))

(defn- page-url [space path]
  (str "/s/" (js/encodeURIComponent space) "/"
       (str/join "/" (map js/encodeURIComponent (str/split path #"/")))))

(defn- space-url [space]
  (str "/s/" (js/encodeURIComponent space)))

(defn- under? [path prefix]
  (or (= path prefix)
      (and (string? path) (string? prefix)
           (str/starts-with? path (str prefix "/")))))

(defn- page-state [space path page]
  {"space" space
   "currentPath" path
   "pageMeta" {:path path :frontmatter (or (:frontmatter page) {})}
   "text" (:body page)
   "savedText" (:body page)
   "dirty" false
   "savedAt" nil
   "error" nil
   "loading" false})

(defn- empty-page-state [space]
  {"space" space
   "currentPath" nil
   "pageMeta" nil
   "text" ""
   "savedText" ""
   "dirty" false
   "savedAt" nil
   "error" nil
   "loading" false})

(defn- tree-state [cfg space]
  (let [{:keys [pages folders]} (spaces/tree cfg space)]
    {"space" space
     "pages" (or pages [])
     "folders" (or folders [])
     "overview" (spaces/overview cfg space)}))

(defn- history [kind space path]
  {:effect kind
   :url (if (and (string? path) (seq path)) (page-url space path) (space-url space))})

(defn- notify [message]
  {:effect "notify" :level "info" :message message})

(defn- fail [message]
  {:ok false :error message})

(defn- target-parent [args]
  (or (:parent args)
      (when (= "folder" (:kind args)) (:path args))
      ""))

(defn- current-path [ctx]
  (get-in ctx [:client :path]))

(defn- tree-effects [cfg space extra]
  (let [value (merge (tree-state cfg space) (dissoc extra :history :notify-message))]
    {:effects (cond-> [{:effect "store/patch" :value value}]
                (:history extra) (conj (:history extra))
                (:notify-message extra) (conj (notify (:notify-message extra))))}))

(defn- fresh-tree [cfg space]
  (spaces/tree cfg space))

(defn- find-page [cfg space path]
  (when (string? path) (spaces/read-page cfg space path)))

(defn- fallback-page [cfg space removed]
  (let [{:keys [pages]} (spaces/tree cfg space)
        candidates (remove #(= % removed) (or pages []))]
    (or (when (some #{"index.md"} candidates) "index.md")
        (first candidates))))

(defn- edit-effect [mode space data]
  {:effects [(merge {:effect "explorer/edit"
                     :mode mode
                     :view "explorer"
                     :space space}
                    data)]})

(defn- create-page [ctx args]
  (let [cfg (:cfg ctx)
        space (arg-or-client ctx args :space)
        parent (target-parent args)
        name (:name args)]
    (cond
      (not (spaces/find-space cfg space)) (fail (str "unknown space: " space))
      (not (and (string? name) (seq name))) (edit-effect "create-page" space {:parent parent})
      :else
      (let [created (spaces/create-page! cfg space parent name)]
        (if-not (:ok created)
          (fail (:error created))
          (let [path (:path created)
                tree (fresh-tree cfg space)
                page (find-page cfg space path)]
            (tree-effects cfg space
                          (merge (page-state space path page)
                                 {:pages (or (:pages tree) [])
                                  :folders (or (:folders tree) [])
                                  :overview (spaces/overview cfg space)
                                  :history (history "history/push" space path)
                                  :notify-message (str "created " space "/" path)}))))))))

(defn- create-folder [ctx args]
  (let [cfg (:cfg ctx)
        space (arg-or-client ctx args :space)
        parent (target-parent args)
        name (:name args)]
    (cond
      (not (spaces/find-space cfg space)) (fail (str "unknown space: " space))
      (not (and (string? name) (seq name))) (edit-effect "create-folder" space {:parent parent})
      :else
      (let [created (spaces/create-folder! cfg space parent name)]
        (if-not (:ok created)
          (fail (:error created))
          (tree-effects cfg space
                        (merge (tree-state cfg space)
                               {:history nil
                                :notify-message (str "created folder " (:path created))})))))))

(defn- rename-item [ctx args]
  (let [cfg (:cfg ctx)
        space (arg-or-client ctx args :space)
        path (:path args)
        name (:name args)
        kind (:kind args)]
    (cond
      (not (spaces/find-space cfg space)) (fail (str "unknown space: " space))
      (not (and (string? path) (seq path))) (fail "rename target missing")
      (not (and (string? name) (seq name))) (edit-effect "rename" space {:path path :kind kind})
      :else
      (let [renamed (spaces/rename! cfg space path name)]
        (if-not (:ok renamed)
          (fail (:error renamed))
          (let [new-path (:path renamed)
                current (current-path ctx)
                affected (and current (under? current path))]
            (if affected
              (let [suffix (subs current (count path))
                    next-path (str new-path suffix)
                    page (find-page cfg space next-path)]
                (if-not page
                  (fail (str "renamed, but page not found: " next-path))
                  (tree-effects cfg space
                                (merge (page-state space next-path page)
                                       {:history (history "history/replace" space next-path)
                                        :notify-message (str "renamed to " new-path)}))))
              (tree-effects cfg space
                            (merge (tree-state cfg space)
                                   {:history nil
                                    :notify-message (str "renamed to " new-path)})))))))))

(defn- delete-item [ctx args]
  (let [cfg (:cfg ctx)
        space (arg-or-client ctx args :space)
        path (:path args)
        current (current-path ctx)]
    (cond
      (not (spaces/find-space cfg space)) (fail (str "unknown space: " space))
      (not (and (string? path) (seq path))) (fail "delete target missing")
      :else
      (let [trashed (spaces/trash! cfg space path)]
        (if-not (:ok trashed)
          (fail (:error trashed))
          (let [affected (and current (under? current path))
                next-path (when affected (fallback-page cfg space path))
                page (when next-path (find-page cfg space next-path))]
            (tree-effects cfg space
                          (merge (if affected
                                   (if page
                                     (page-state space next-path page)
                                     (empty-page-state space))
                                   (tree-state cfg space))
                                 {:history (when affected (history "history/replace" space next-path))
                                  :notify-message (str "moved to trash: " path)}))))))))

(defn- move-page [ctx args]
  (let [cfg (:cfg ctx)
        space (arg-or-client ctx args :space)
        path (:path args)
        target-dir (:targetDir args)
        current (current-path ctx)]
    (cond
      (not (spaces/find-space cfg space)) (fail (str "unknown space: " space))
      (not (and (string? path) (seq path))) (fail "move target missing")
      (nil? target-dir)
      {:effects [{:effect "explorer/move-mode" :view "explorer" :space space :path path}]}
      :else
      (let [moved (spaces/move-page! cfg space path target-dir)]
        (if-not (:ok moved)
          (fail (:error moved))
          (let [new-path (:path moved)
                affected (= current path)
                page (when affected (find-page cfg space new-path))]
            (tree-effects cfg space
                          (merge (if affected
                                   (page-state space new-path page)
                                   (tree-state cfg space))
                                 {:history (when affected (history "history/replace" space new-path))
                                  :notify-message (str "moved to " new-path)}))))))))

(commands/register!
 {:id "explorer:new-page"
  :title "New page"
  :icon "file-plus"
  :category "Explorer"
  :scope "global"
  :palette true
  :context ["space" "path"]
  :args {:space :string :parent :string :name :string}
  :handler create-page})

(commands/register!
 {:id "explorer:new-folder"
  :title "New folder"
  :icon "folder-plus"
  :category "Explorer"
  :scope "global"
  :palette true
  :context ["space" "path"]
  :args {:space :string :parent :string :name :string}
  :handler create-folder})

(commands/register!
 {:id "explorer:rename"
  :title "Rename"
  :icon "pencil"
  :category "Explorer"
  :scope "global"
  :palette false
  :context ["space" "path"]
  :args {:space :string :path :string :name :string}
  :handler rename-item})

(commands/register!
 {:id "explorer:delete"
  :title "Move to trash"
  :icon "trash-2"
  :category "Explorer"
  :scope "global"
  :palette false
  :confirm "Move this item to .trash?"
  :context ["space" "path"]
  :args {:space :string :path :string}
  :handler delete-item})

(commands/register!
 {:id "explorer:move-page"
  :title "Move to…"
  :icon "folder-input"
  :category "Explorer"
  :scope "global"
  :palette false
  :context ["space" "path"]
  :args {:space :string :path :string :targetDir :string}
  :handler move-page})
