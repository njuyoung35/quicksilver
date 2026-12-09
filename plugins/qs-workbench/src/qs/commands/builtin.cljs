(ns qs.commands.builtin
  "Core commands registered programmatically at boot.

  Handlers run on the server and return effects; the client applies them
  generically (store patch, overlay, history, dock, theme, notify)."
  (:require [clojure.string :as str]
            [qs.cancellation :as cancellation]
            [qs.commands :as commands]
            [qs.spaces :as spaces]
            [qs.workbench :as workbench]))

(defn- arg-or-client [ctx args key]
  (or (get args key) (get-in ctx [:client key])))

(defn- check! [ctx]
  (when-let [token (:token ctx)]
    (cancellation/throw-if-cancelled! token)))

(defn- page-url [space path]
  (str "/s/" (js/encodeURIComponent space) "/"
       (str/join "/" (map js/encodeURIComponent (str/split path #"/")))))

(defn- space-url [space]
  (str "/s/" (js/encodeURIComponent space)))

(defn- push? [ctx args]
  (let [value (if (contains? args :push)
                (:push args)
                (get-in ctx [:client :push]))]
    (if (nil? value) true (boolean value))))

(defn- history-effects [ctx args space path]
  (let [url (if (and (string? path) (seq path))
              (page-url space path)
              (space-url space))]
    [{:effect (if (push? ctx args) "history/push" "history/replace")
      :url url}]))

(defn- page-value [space path page]
  {"space" space
   "currentPath" path
   "pageMeta" {:path path :frontmatter (or (:frontmatter page) {})}
   "text" (:body page)
   "savedText" (:body page)
   "dirty" false
   "savedAt" nil
   "error" nil
   "loading" false})

(defn- open-page [ctx args]
  (check! ctx)
  (let [cfg (:cfg ctx)
        space (arg-or-client ctx args :space)
        path (arg-or-client ctx args :path)]
    (if-let [page (spaces/read-page-ref cfg {:space space :path path})]
      (do
        (check! ctx)
        {:effects (into [{:effect "store/patch"
                          :value (page-value space path page)}
                         {:effect "overlay/close"}]
                        (history-effects ctx args space path))})
      {:ok false :error (str "page not found: " space "/" path)})))

(defn- switch-space [ctx args]
  (check! ctx)
  (let [cfg (:cfg ctx)
        space (or (:space args) (get-in ctx [:client :space]) (spaces/default-space cfg))]
    (if-not (spaces/find-space cfg space)
      {:ok false :error (str "unknown space: " space)}
      (let [payload (do (check! ctx) (workbench/payload cfg space))
            tree (spaces/tree cfg space)
            pages (or (:pages tree) [])
            requested (not-empty (:path args))
            path (or requested
                     (when (some #{"index.md"} pages) "index.md")
                     (first pages))
            _ (check! ctx)
            page (when path (spaces/read-page cfg space path))]
        (check! ctx)
        (cond
          (and requested (not page))
          {:ok false :error (str "page not found: " space "/" requested)}

          :else
          (let [value (merge {"space" space
                              "workbench" payload
                              "pages" pages
                              "folders" (or (:folders tree) [])
                              "tree" (or (:tree tree) [])
                              "special" (spaces/special-paths)
                              "overview" (spaces/overview cfg space)
                              "error" nil
                              "loading" false}
                             (if page
                               {"currentPath" path
                                "pageMeta" {:path path :frontmatter (or (:frontmatter page) {})}
                                "text" (:body page)
                                "savedText" (:body page)
                                "dirty" false
                                "savedAt" nil}
                               {"currentPath" nil
                                "text" ""
                                "savedText" ""
                                "dirty" false}))]
            {:effects (into [{:effect "store/patch" :value value}
                             {:effect "overlay/close"}]
                            (history-effects ctx args space (when page path)))}))))))

(defn- save-page [ctx args]
  (check! ctx)
  (let [cfg (:cfg ctx)
        space (arg-or-client ctx args :space)
        path (arg-or-client ctx args :path)
        text (if (contains? args :text) (:text args) (get-in ctx [:client :text]))]
    (cond
      (or (nil? space) (not (and (string? path) (seq path))) (nil? text))
      {:ok true :noop true :effects [{:effect "overlay/close"}]}

      (and (string? space) (string? path) (string? text)
           (do
             (check! ctx)
             (let [existing (spaces/read-page cfg space path)
                   content (if (and existing (contains? existing :frontmatter-text))
                             (str "---\n" (:frontmatter-text existing) "\n---\n" text)
                             text)]
               (spaces/write-page! cfg space path content))))
      {:effects [{:effect "save/applied"
                  :space space
                  :path path
                  :text text
                  :savedAt (.toISOString (js/Date.))}
                 {:effect "notify"
                  :level "info"
                  :message (str "saved " space "/" path)}
                 {:effect "overlay/close"}]}

      :else
      {:ok false :error (str "cannot save page: " space "/" path)})))

(commands/register!
 {:id "navigation/switch-space"
  :title "Switch space"
  :category "Navigation"
  :scope "global"
  :palette false
  :cancelable true
  :context ["space" "path"]
  :args {:space :string :path :string}
  :handler switch-space})

(commands/register!
 {:id "navigation/open-page"
  :title "Open page"
  :category "Navigation"
  :icon "file-text"
  :scope "navigation"
  :palette false
  :cancelable true
  :context ["space" "path"]
  :args {:space :string :path :string}
  :handler open-page})

(commands/register!
 {:id "editor/save"
  :title "Save page"
  :category "Editor"
  :icon "save"
  :scope "editor"
  :key "Mod-S"
  :cancelable true
  :context ["space" "path" "text"]
  :args {:space :string :path :string :text :string}
  :handler save-page})
