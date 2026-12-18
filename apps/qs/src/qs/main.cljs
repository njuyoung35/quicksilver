(ns qs.main
  "Headless application entry. The browser host contributes routes explicitly."
  (:require [qs.api :as api]
            [qs.config :as config]
            [qs.fs :as fs]
            [qs.host.file-observation :as file-observation]
            [qs.host.revision.api :as revision-api]
            [qs.host.revision.service :as revision-service]
            [qs.http :as http]
            [qs.runtime.application :as application]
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
  "Initializes root and bindings, then mounts the transport for one application."
  [raw-config browser-routes]
  (let [cfg (config/normalize raw-config)
        {:keys [app configuration]}
        (application/compose!
         (fn [app]
           (ensure-root! cfg)
           (revision-service/start! cfg)
           (let [routes (into (conj (api/routes cfg) (health-route cfg))
                              (concat (file-observation/routes cfg)
                                      (revision-api/routes cfg)))]
             (if browser-routes
               (into routes (browser-routes (assoc cfg :application app)))
               routes))))
        server (http/create-server configuration)]
    (js/Promise.
     (fn [resolve reject]
       (let [failed (fn [error]
                      (revision-service/stop!)
                      (application/stop! app)
                      (reject error))]
         (.once server "error" failed)
         (.listen server (:port cfg) (:host cfg)
                  (fn []
                    (.off server "error" failed)
                    (resolve #js {:host (:host cfg)
                                  :port (.-port (.address server))
                                  :root (:root cfg)
                                  :inspect (fn [] (clj->js (application/inspect app)))
                                  :stop (fn []
                                          (revision-service/stop!)
                                          (application/stop! app)
                                          (http/stop! server))}))))))))
