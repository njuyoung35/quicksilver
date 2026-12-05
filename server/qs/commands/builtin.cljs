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

(defn- page-value [space path page]
  {"space" space
   "currentPath" path
   "pageMeta" {:path path :frontmatter (or (:frontmatter page) {})}
   "text" (:body page)
   "savedText" (:body page)
   "dirty" false
   "savedAt" nil
   "overlay" nil
   "error" nil
   "loading" false})

(defn- open-page [ctx args]
  (check! ctx)
  (let [cfg (:cfg ctx)
        space (arg-or-client ctx args :space)
        path (arg-or-client ctx args :path)]
    (if-let [page (and space path (spaces/read-page cfg space path))]
      (do
        (check! ctx)
        {:effects [{:effect "store/patch" :value (page-value space path page)}
                 {:effect "history/push" :url (page-url space path)}]})
      {:ok false :error (str "page not found: " space "/" path)})))

(defn- switch-space [ctx args]
  (check! ctx)
  (let [cfg (:cfg ctx)
        space (or (:space args) (get-in ctx [:client :space]) "docs")]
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
                              "overview" (spaces/overview cfg space)
                              "overlay" nil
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
            {:effects (cond-> [{:effect "store/patch" :value value}]
                        page (conj {:effect "history/push"
                                    :url (page-url space path)}))}))))))

(defn- save-page [ctx args]
  (check! ctx)
  (let [cfg (:cfg ctx)
        space (arg-or-client ctx args :space)
        path (arg-or-client ctx args :path)
        text (if (contains? args :text) (:text args) (get-in ctx [:client :text]))]
    (if (and (string? space) (string? path) (string? text)
             (do (check! ctx) (spaces/write-page! cfg space path text)))
      {:effects [{:effect "store/patch"
                  :value {"savedText" text
                          "dirty" false
                          "savedAt" (.toISOString (js/Date.))}}
                 {:effect "notify"
                  :level "info"
                  :message (str "saved " space "/" path)}]}
      {:ok false :error (str "cannot save page: " space "/" path)})))

(commands/register!
 {:id "space/switch"
  :title "Switch space"
  :category "Navigation"
  :scope "global"
  :palette false
  :args {:space :string :path :string}
  :handler switch-space})

(commands/register!
 {:id "page/open"
  :title "Open page"
  :category "Navigation"
  :scope "navigation"
  :palette false
  :args {:space :string :path :string}
  :handler open-page})

(commands/register!
 {:id "page/save"
  :title "Save page"
  :category "Page"
  :scope "editor"
  :key "Mod-S"
  :cancelable true
  :args {:space :string :path :string :text :string}
  :handler save-page})
