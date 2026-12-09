(ns qs.main
  "Headless application entry. The browser host contributes routes explicitly."
  (:require [qs.api :as api]
            [qs.config :as config]
            [qs.fs :as fs]
            [qs.http :as http]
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

(defn- health-route [cfg]
  ["GET" "/api/health"
   (fn [_req _params]
     (http/json {:ok true :name "quicksilver" :version "0.4.0" :root (:root cfg)}))])

(defn start
  "Initializes the root, binds the listener, and resolves with a JS handle."
  [raw-config browser-routes]
  (let [cfg (config/normalize raw-config)
        _ (ensure-root! cfg)
        routes (conj (api/routes cfg) (health-route cfg))
        routes (if browser-routes (into routes (browser-routes cfg)) routes)
        server (http/create-server routes)]
    (js/Promise.
     (fn [resolve reject]
       (.once server "error" reject)
       (.listen server (:port cfg) (:host cfg)
                (fn []
                  (resolve #js {:host (:host cfg)
                                :port (.-port (.address server))
                                :root (:root cfg)
                                :stop (fn [] (http/stop! server))})))))))
