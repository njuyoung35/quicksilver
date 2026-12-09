(ns qs.workbench.host
  "Optional browser routes and legacy JSON effects for the workbench."
  (:require [qs.commands :as commands]
            [qs.commands.builtin :as builtin]
            [qs.commands.file :as files]
            [qs.commands.ui :as ui]
            [qs.contributions :as contributions]
            [qs.http :as http]
            [qs.pages :as pages]
            [qs.spaces :as spaces]
            [qs.static :as static]
            [qs.workbench :as workbench]
            [qs.workbench.legacy-plan :as legacy-plan]
            ["node:fs" :as node-fs]
            ["node:path" :as path]))

(defn- client-index
  "The workbench shell; falls back to a build hint when client/dist is absent."
  [cfg]
  (or (static/serve (:client-dir cfg) "index.html")
      {:status 200
       :headers {"content-type" "text/html; charset=utf-8"}
       :body (str "<!doctype html><html lang=\"ko\"><head><meta charset=\"utf-8\">"
                  "<title>quicksilver</title></head><body style=\"font-family:system-ui;padding:40px\">"
                  "<h1>quicksilver</h1><p>클라이언트 번들이 아직 없습니다. <code>just client</code>로 빌드하세요.</p>"
                  "</body></html>")}))

(defn- lab-profile? [cfg]
  (and (= "declarative" (:ui-mode cfg)) (seq (:lab-dir cfg))))

(defn- root-index [cfg req]
  (if (and (= "declarative" (:ui-mode cfg)) (= "lab" (http/query req "surface")))
    (or (when (lab-profile? cfg) (static/serve (:lab-dir cfg) "index.html"))
        (http/not-found))
    (client-index cfg)))

(defn- json-friendly
  "Converts keyword values to their full name (e.g. :view/texteditor ->
  \"view/texteditor\") before JSON serialization, which would otherwise drop
  the namespace."
  [value]
  (cond
    (keyword? value) (subs (str value) 1)
    (map? value) (into {}
                       (map (fn [[key item]]
                              [(if (keyword? key) (subs (str key) 1) (str key))
                               (json-friendly item)]))
                       value)
    (vector? value) (mapv json-friendly value)
    (seq? value) (mapv json-friendly value)
    :else value))

(defn- cli-tarball [cfg]
  (let [file (path/join (:plugins-dir cfg) ".." "packages" "qs" "release" "njuyoung35-qs-0.1.0.tgz")]
    (when (node-fs/existsSync file)
      {:status 200
       :headers {"content-type" "application/octet-stream"
                 "content-disposition" "attachment; filename=\"njuyoung35-qs-0.1.0.tgz\""
                 "cache-control" "public, max-age=3600"}
       :body (node-fs/readFileSync file)})))

(declare routes)

(defn bind-routes [render-markdown plan bindings]
  (let [modules (mapv (fn [{:keys [value owner]}] (contributions/module value owner)) bindings)
        manifests (mapv :manifest modules)
        snapshot (legacy-plan/with-trusted-contributions plan manifests)
        definitions (into (mapv #(assoc % :owner {:plugin "qs-workbench"})
                                (concat builtin/definitions files/definitions ui/definitions))
                          (mapcat :commands modules))]
    (when-not (:ok? snapshot)
      (throw (ex-info "invalid trusted browser contributions" {:diagnostics (:diagnostics snapshot)})))
    (fn [cfg]
      (routes (assoc cfg :definition-snapshot snapshot :module-manifests manifests
                     :command-runtime (commands/create! (:application cfg) definitions))
              render-markdown))))

(defn routes
  "Browser transport and assets. Only composed into a UI profile."
  [cfg render-markdown]
  [["GET" "/release/qs-cli.tgz"
    (fn [_req _params] (or (cli-tarball cfg) (http/not-found)))]
   ["GET" "/release/qs-cli-0.1.0.tgz"
    (fn [_req _params] (or (cli-tarball cfg) (http/not-found)))]

   ["GET" "/api/spaces"
    (fn [_req _params]
      (http/json {:spaces (spaces/list-spaces cfg)
                      :default (spaces/default-space cfg)}))]

   ["GET" "/api/spaces/:name/pages"
    (fn [_req {:keys [name]}]
      (if-let [list (spaces/pages cfg name)]
        (http/json {:space name :count (count list) :pages list})
        (http/json-error 404 (str "unknown space: " name))))]

   ["GET" "/api/spaces/:name/tree"
    (fn [_req {:keys [name]}]
      (if-let [explorer (spaces/tree cfg name)]
        (http/json explorer)
        (http/json-error 404 (str "unknown space: " name))))]

   ["GET" "/api/spaces/:name/page"
    (fn [req {:keys [name]}]
      (let [rel (http/query req "path")]
        (if-let [page (spaces/read-page-ref cfg {:space name :path rel})]
          (http/json page)
          (http/json-error 404 "page not found"))))]

   ["PUT" "/api/spaces/:name/page"
    (fn [req {:keys [name]}]
      (let [rel (http/query req "path")]
        (cond
          (nil? rel) (http/json-error 400 "missing path")
          :else (-> (http/read-body req)
                    (.then (fn [body]
                             (if (> (.-length body) (* 1024 1024))
                               (http/json-error 413 "page too large")
                               (if (spaces/write-page! cfg name rel body)
                                 (http/json {:ok true :space name :path rel})
                                 (http/json-error 400 "cannot write page")))))))))]

   ["GET" "/api/workbench"
    (fn [req _params]
      (let [space (or (http/query req "space") (spaces/default-space cfg))]
        (if-not (spaces/find-space cfg space)
          (http/json-error 404 (str "unknown space: " space))
          {:status 200
           :headers {"content-type" "application/edn; charset=utf-8"}
           :body (pr-str (workbench/payload cfg space))})))]

   ["POST" "/api/commands"
    (fn [req _params]
      (-> (http/read-body req)
          (.then (fn [body]
                   (let [payload (try (js/JSON.parse body) (catch :default _ nil))]
                     (if-not payload
                       (http/json-error 400 "invalid JSON")
                       (let [id (aget payload "id")
                             args (js->clj (or (aget payload "args") #js {}) :keywordize-keys true)
                             context (js->clj (or (aget payload "context") #js {}) :keywordize-keys true)
                             request-id (aget payload "requestId")
                              result (commands/invoke! (:command-runtime cfg) request-id
                                                       {:cfg cfg :client context} id args)
                              respond (fn [value] (http/json (json-friendly value)))
                              failed (fn [error] (http/json-error 500 (or (ex-message error) (str error))))]
                         (if (and result (fn? (.-then result)))
                           (-> result
                               (.then respond)
                               (.catch failed))
                           (respond result)))))))))]

   ["POST" "/api/commands/cancel"
    (fn [req _params]
      (-> (http/read-body req)
          (.then (fn [body]
                   (let [payload (try (js/JSON.parse body) (catch :default _ nil))]
                     (if-let [request-id (and payload (aget payload "requestId"))]
                       (http/json {:ok (commands/cancel-request! (:command-runtime cfg) request-id)})
                       (http/json-error 400 "missing requestId")))))))]

   ["GET" "/api/spaces/:name/overview"
    (fn [_req {:keys [name]}]
      (if-let [stats (spaces/overview cfg name)]
        (http/json stats)
        (http/json-error 404 (str "unknown space: " name))))]

   ["GET" "/manifest.webmanifest"
    (fn [_req _params]
      (or (static/serve (:client-dir cfg) "manifest.webmanifest")
          (http/not-found)))]

   ["GET" "/sw.js"
    (fn [_req _params]
      (if-let [response (static/serve (:client-dir cfg) "sw.js")]
        (update response :headers assoc
                "Service-Worker-Allowed" "/"
                "cache-control" "no-cache")
        (http/not-found)))]

   ["GET" "/assets/*path"
    (fn [_req {:keys [path]}]
      (or (static/serve (:client-dir cfg) path)
          (http/not-found)))]

   ;; The lab has a separate root and is not served by a packaged product.
   ["GET" "/lab/*path"
    (fn [_req {:keys [path]}]
      (or (when (lab-profile? cfg)
            (static/serve (:lab-dir cfg) (str "lab/" path)))
          (http/not-found)))]

   ["GET" "/ui-base.css"
    (fn [_req _params]
      (or (static/serve (:client-dir cfg) "ui-base.css")
          (http/not-found)))]

   ["GET" "/workbench.css"
    (fn [_req _params]
      (or (static/serve (:client-dir cfg) "workbench.css")
          (http/not-found)))]

   ["GET" "/js/*path"
    (fn [_req {:keys [path]}]
      (or (static/serve (:client-dir cfg) (str "js/" path))
          (http/not-found)))]

   ["GET" "/favicon.ico"
    (fn [_req _params]
      {:status 204 :headers {} :body ""})]

   ["GET" "/"
    (fn [req _params]
      (root-index cfg req))]

   ["GET" "/s/qs-cli.tgz"
    (fn [_req _params] (or (cli-tarball cfg) (http/not-found)))]

   ["GET" "/s/release/qs-cli.tgz"
    (fn [_req _params] (or (cli-tarball cfg) (http/not-found)))]

   ["GET" "/s/*path"
    (fn [_req _params]
      (client-index cfg))]

   ["GET" "/spaces/:name"
    (fn [_req {:keys [name]}]
      (if-let [space (spaces/find-space cfg name)]
        (http/html (pages/space-index space (or (spaces/pages cfg name) [])))
        (http/not-found)))]

   ["GET" "/spaces/:name/*path"
    (fn [_req {:keys [name path]}]
      (if-let [page (spaces/read-page-ref cfg {:space name :path (http/decode-file-path path)})]
        (http/html (pages/doc-page name page render-markdown))
        (http/not-found)))]

   ;; Clean workbench URL: /{space}/{path}. /s/{space}/... remains canonical
   ;; for history and backwards compatibility.
   ["GET" "/:space"
    (fn [_req {:keys [space]}]
      (if (spaces/find-space cfg space)
        (client-index cfg)
        (http/not-found)))]

   ["GET" "/:space/*path"
    (fn [_req {:keys [space]}]
      (if (spaces/find-space cfg space)
        (client-index cfg)
        (http/not-found)))]])
