(ns qs.main
  "Server composition: configuration, root initialization, routes, listener."
  (:require [qs.config :as config]
            [qs.discovery :as discovery]
            [qs.api :as api]
            [qs.commands :as commands]
            [qs.commands.builtin]
            [qs.commands.file]
            [qs.commands.ui]
            [qs.fs :as fs]
            [qs.http :as http]
            [qs.pages :as pages]
            [qs.spaces :as spaces]
            [qs.static :as static]
            [qs.workbench :as workbench]
            ["node:fs" :as node-fs]
            ["node:path" :as path]))

(defn- ensure-file! [file content]
  (when-not (node-fs/existsSync file)
    (fs/write-json! file content)))

(defn- ensure-root!
  "Creates the server-owned root layout; existing files are never rewritten."
  [cfg]
  (fs/ensure-dir! (:root cfg))
  (fs/ensure-dir! (path/join (:root cfg) "spaces"))
  (fs/ensure-dir! (path/join (:root cfg) "search" "indexes"))
  (ensure-file! (path/join (:root cfg) "server.json") {:version 1 :createdAt (js/Date.)})
  (ensure-file! (path/join (:root cfg) "users.json") {:version 1 :users []})
  (ensure-file! (path/join (:root cfg) "update-check.json") {:version 1})
  (spaces/ensure! cfg))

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

(defn- routes [cfg]
  (into (api/routes cfg)
        [["GET" "/release/qs-cli.tgz"
          (fn [_req _params] (or (cli-tarball cfg) (http/not-found)))]
         ["GET" "/release/qs-cli-0.1.0.tgz"
          (fn [_req _params] (or (cli-tarball cfg) (http/not-found)))]
         ["GET" "/api/health"
    (fn [_req _params]
      (http/json {:ok true
                  :name "quicksilver"
                  :version "0.4.0"
                  :root (:root cfg)}))]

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
        (if-let [page (and rel (spaces/read-page cfg name rel))]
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
                             token (commands/begin! request-id)
                             result (commands/execute! {:cfg cfg
                                                        :client context
                                                        :token token} id args)
                             respond (fn [value]
                                       (commands/finish! request-id)
                                       (http/json (json-friendly value)))
                             failed (fn [error]
                                      (commands/finish! request-id)
                                      (http/json-error 500 (or (ex-message error) (str error))))]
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
                       (http/json {:ok (commands/cancel-request! request-id)})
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

   ;; The declarative runtime build uses root-level `lab.css` and `js/`
   ;; instead of the legacy `/assets/*` bundle. In legacy mode these are
   ;; simply missing files and return 404.
   ["GET" "/lab.css"
    (fn [_req _params]
      (or (static/serve (:client-dir cfg) "lab.css")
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
    (fn [_req _params]
      (client-index cfg))]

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
      (if-let [page (spaces/read-page cfg name path)]
        (http/html (pages/doc-page name page))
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
        (http/not-found)))]]))

(defn start
  "Initializes the root, binds the listener, and resolves with a JS handle."
  [raw-config]
  (let [cfg (config/normalize raw-config)
        _ (ensure-root! cfg)
        server (http/create-server (routes cfg))]
    (js/Promise.
     (fn [resolve reject]
       (.once server "error" reject)
       (.listen server (:port cfg) (:host cfg)
                (fn []
                  (resolve #js {:host (:host cfg)
                                :port (.-port (.address server))
                                :root (:root cfg)
                                :stop (fn [] (http/stop! server))})))))))
