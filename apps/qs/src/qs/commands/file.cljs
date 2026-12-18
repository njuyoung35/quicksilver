(ns qs.commands.file
  "File mutations. These commands own filesystem semantics only; the explorer,
  palette and forms are consumers that supply explicit arguments."
  (:require [clojure.string :as str]
            [qs.host.revision.service :as revision-service]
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
     "tree" (or (:tree (spaces/tree cfg space)) [])
     "special" (spaces/special-paths)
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
    {:effects (cond-> [{:effect "store/patch" :value value}
                       {:effect "overlay/close"}]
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

(defn- create-page [ctx args]
  (let [cfg (:cfg ctx)
        space (arg-or-client ctx args :space)
        parent (target-parent args)
        name (:name args)]
    (cond
      (not (spaces/find-space cfg space)) (fail (str "unknown space: " space))
      (not (and (string? name) (seq name))) (fail "file name is required")
      :else
      (let [created (spaces/create-page! cfg space parent name)]
        (if-not (:ok created)
          (fail (:error created))
          (let [path (:path created)
                _ (revision-service/record-write! space path)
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
      (not (and (string? name) (seq name))) (fail "folder name is required")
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
        name (:name args)]
    (cond
      (not (spaces/find-space cfg space)) (fail (str "unknown space: " space))
      (not (and (string? path) (seq path))) (fail "rename target missing")
      (not (and (string? name) (seq name))) (fail "new name is required")
      :else
      (let [renamed (spaces/rename! cfg space path name)]
        (if-not (:ok renamed)
          (fail (:error renamed))
          (let [new-path (:path renamed)
                _ (do (revision-service/record-write! space path)
                      (revision-service/record-write! space new-path))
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
        confirm (:confirm args)
        current (current-path ctx)]
    (cond
      (not (spaces/find-space cfg space)) (fail (str "unknown space: " space))
      (not (and (string? path) (seq path))) (fail "delete target missing")
      (not (true? confirm)) (fail "delete confirmation required")
      :else
      (let [trashed (spaces/trash! cfg space path)]
        (if-not (:ok trashed)
          (fail (:error trashed))
          (let [_ (revision-service/record-write! space path)
                affected (and current (under? current path))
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
      (nil? target-dir) (fail "target folder is required")
      :else
      (let [moved (spaces/move-page! cfg space path target-dir)]
        (if-not (:ok moved)
          (fail (:error moved))
          (let [new-path (:path moved)
                _ (do (revision-service/record-write! space path)
                      (revision-service/record-write! space new-path))
                affected (= current path)
                page (when affected (find-page cfg space new-path))]
            (tree-effects cfg space
                          (merge (if affected
                                   (page-state space new-path page)
                                   (tree-state cfg space))
                                 {:history (when affected (history "history/replace" space new-path))
                                  :notify-message (str "moved to " new-path)}))))))))

(def definitions
  [{:id "file:new-file"
   :title "New file"
   :icon "file-plus"
   :category "File"
   :scope "global"
   :palette true
   :context ["space" "path"]
   :args {:space {:type :string :source :context :hidden true :required true}
          :parent {:type :folder :label "Folder" :source :context
                   :default :current-dir :required true :allow-empty true}
          :name {:type :string :label "Name" :widget :text
                 :required true :non-empty true :placeholder "untitled"}}
   :form {:title "New file" :submit "Create"}
   :handler create-page}

   {:id "file:new-folder"
   :title "New folder"
   :icon "folder-plus"
   :category "File"
   :scope "global"
   :palette true
   :context ["space" "path"]
   :args {:space {:type :string :source :context :hidden true :required true}
          :parent {:type :folder :label "Folder" :source :context
                   :default :current-dir :required true :allow-empty true}
          :name {:type :string :label "Name" :widget :text
                 :required true :non-empty true :placeholder "untitled"}}
   :form {:title "New folder" :submit "Create"}
   :handler create-folder}

   {:id "file:rename"
   :title "Rename"
   :icon "pencil"
   :category "File"
   :scope "global"
   :palette true
   :context ["space" "path"]
   :args {:space {:type :string :source :context :hidden true :required true}
          :path {:type :path :label "Item" :source :current-page
                 :required true :widget :file-picker}
          :name {:type :string :label "New name" :widget :text
                 :required true :non-empty true :initial :current-name}}
   :form {:title "Rename" :submit "Rename"}
   :handler rename-item}

   {:id "file:delete"
   :title "Move to trash"
   :icon "trash-2"
   :category "File"
   :scope "global"
   :palette true
   :context ["space" "path"]
   :args {:space {:type :string :source :context :hidden true :required true}
          :path {:type :path :label "Item" :source :current-page
                 :required true :widget :file-picker}
          :confirm {:type :boolean :label "Move to trash?" :widget :confirm
                    :required true}}
   :form {:title "Move to trash" :submit "Move to trash"}
   :handler delete-item}

   {:id "file:move"
   :title "Move to…"
   :icon "folder-input"
   :category "File"
   :scope "global"
   :palette true
   :context ["space" "path"]
   :args {:space {:type :string :source :context :hidden true :required true}
          :path {:type :path :label "Page" :source :current-page
                 :required true :widget :file-picker}
          :targetDir {:type :folder :label "Destination" :widget :folder-picker
                      :required true :allow-empty true}}
   :form {:title "Move page" :submit "Move"}
   :handler move-page}])
