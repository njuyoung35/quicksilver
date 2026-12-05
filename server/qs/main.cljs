(ns qs.main
  "Server composition: configuration, root initialization, routes, listener."
  (:require [qs.config :as config]
            [qs.discovery :as discovery]
            [qs.fs :as fs]
            [qs.http :as http]
            [qs.pages :as pages]
            [qs.spaces :as spaces]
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

(defn- routes [cfg]
  [["GET" "/api/health"
    (fn [_req _params]
      (http/json {:ok true
                  :name "quicksilver"
                  :version "0.3.0"
                  :root (:root cfg)}))]

   ["GET" "/api/spaces"
    (fn [_req _params]
      (http/json {:spaces (spaces/list-spaces cfg)}))]

   ["GET" "/api/spaces/:name/pages"
    (fn [_req {:keys [name]}]
      (if-let [list (spaces/pages cfg name)]
        (http/json {:space name :count (count list) :pages list})
        (http/json-error 404 (str "unknown space: " name))))]

   ["GET" "/api/spaces/:name/page"
    (fn [req {:keys [name]}]
      (let [rel (http/query req "path")]
        (if-let [page (and rel (spaces/read-page cfg name rel))]
          (http/json page)
          (http/json-error 404 "page not found"))))]

   ["GET" "/"
    (fn [_req _params]
      (http/html (pages/home cfg (spaces/list-spaces cfg))))]

   ["GET" "/spaces/:name"
    (fn [_req {:keys [name]}]
      (if-let [space (spaces/find-space cfg name)]
        (http/html (pages/space-index space (or (spaces/pages cfg name) [])))
        (http/not-found)))]

   ["GET" "/spaces/:name/*path"
    (fn [_req {:keys [name path]}]
      (if-let [page (spaces/read-page cfg name path)]
        (http/html (pages/doc-page name page))
        (http/not-found)))]])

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
