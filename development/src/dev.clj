(ns dev
  "Development workbench for the local Quicksilver server."
  (:require [clojure.java.io :as io]
            [integrant.repl :as ig-repl]
            [integrant.repl.state :as state]
            [portal.api :as portal]
            [quicksilver.log.api :as log]
            [quicksilver.server.system :as system]
            [quicksilver.store.api :as store])
  (:import [java.util Date]))

(def ^:dynamic *server-overrides* {})

(def ^:private nrepl-port-file ".nrepl-port")

(defn- env-string [env-name default]
  (or (System/getenv env-name) default))

(defn- env-port [env-name default]
  (if-let [value (System/getenv env-name)]
    (try
      (Long/parseLong value)
      (catch NumberFormatException _
        (throw (ex-info (str env-name " must be an integer")
                        {:variable env-name :value value}))))
    default))

(defn- default-server-overrides [overrides]
  (cond-> overrides
    (and (nil? (System/getenv "QS_PORT"))
         (not (contains? overrides :port)))
    (assoc :port 18081)))

;; build-config reads QS_* environment variables; integrant-config adds the
;; :qs.server/* component graph expected by Integrant.
(defn- prep-config []
  (system/integrant-config
   (system/build-config (default-server-overrides *server-overrides*))))

(ig-repl/set-prep! prep-config)

(defn go
  "Prepare and start the Integrant system."
  []
  (ig-repl/go))

(defn halt
  "Halt the running Integrant system."
  []
  (ig-repl/halt))

(defn reset
  "Reload changed namespaces and resume the Integrant system."
  []
  (ig-repl/reset))

(defn reset-all
  "Reload all loaded namespaces and resume the Integrant system."
  []
  (ig-repl/reset-all))

(defn system-status
  "Summarize the running server port and store stats."
  []
  (if-let [running state/system]
    {:running? true
     :port (system/bound-port running)
     :stats (select-keys (store/stats (:qs.server/store running))
                         [:logs :days :tx-id])}
    {:running? false}))

(defn- current-conn []
  (or (:qs.server/store state/system)
      (throw (ex-info "No running system; call (dev/go) first." {}))))

(defn- tap-inspect! [value]
  (tap> value)
  value)

(defn portal-open!
  "Open Portal and subscribe it to tap>."
  []
  (portal/open)
  (add-tap #'portal/submit)
  nil)

(defn portal-close!
  "Close Portal windows and unsubscribe from tap>."
  []
  (remove-tap #'portal/submit)
  (portal/close)
  nil)

(defn- local-host [host]
  (if (= host "0.0.0.0") "127.0.0.1" host))

(defn- portal-url [host port session-id]
  (str "http://" host ":" port "?" session-id))

(defn portal-headless!
  "Start Portal without opening a browser and subscribe it to tap>."
  ([] (portal-headless! {}))
  ([{:keys [host port]}]
   (let [host (or host (env-string "QS_PORTAL_HOST" "127.0.0.1"))
         port (or port (env-port "QS_PORTAL_PORT" 8002))
         server (portal/start {:host host :port port})
         session (portal/open {:host host :port (:port server) :launcher false})
         session-id (:session-id session)
         url (portal-url host (:port server) session-id)]
     (add-tap #'portal/submit)
     {:session session
      :url url
      :local-url (portal-url (local-host host) (:port server) session-id)})))

(defn inspect-stats!
  "Send navigable store stats to tap>."
  []
  (let [conn (current-conn)]
    (tap-inspect! (store/navigable conn (store/stats conn)))))

(defn inspect-day!
  "Send a navigable day view for day to tap>."
  [day]
  (let [conn (current-conn)]
    (tap-inspect! (store/navigable conn (store/get-day-view conn day)))))

(defn inspect-today!
  "Send today's navigable day view (Asia/Seoul) to tap>."
  []
  (inspect-day! (log/instant->day (Date.) "Asia/Seoul")))

(defn inspect-props!
  "Send the navigable property summary to tap>."
  []
  (let [conn (current-conn)]
    (tap-inspect! (store/navigable conn (store/inspect-props conn)))))

(defn- ignore-error! [label f]
  (try
    (f)
    (catch Exception e
      (binding [*out* *err*]
        (println (str "dev shutdown: " label " failed: " (ex-message e)))))))

(defn- delete-nrepl-port! []
  (io/delete-file nrepl-port-file true))

(defn- write-nrepl-port! [port]
  (spit nrepl-port-file (str port)))

(defn- start-nrepl! [host port]
  (let [start-server (requiring-resolve 'nrepl.server/start-server)]
    (start-server :port port :bind host)))

(defn- stop-nrepl! [nrepl-server]
  (when-let [server @nrepl-server]
    (when-let [stop-server (requiring-resolve 'nrepl.server/stop-server)]
      (stop-server server))))

(defn- stop-dev-stack! [nrepl-server stopped?]
  (when (compare-and-set! stopped? false true)
    (ignore-error! "Portal tap" #(remove-tap #'portal/submit))
    (ignore-error! "Portal windows" portal/close)
    (ignore-error! "Portal server" portal/stop)
    (ignore-error! "nREPL server" #(stop-nrepl! nrepl-server))
    (ignore-error! "nREPL port file" delete-nrepl-port!)
    (ignore-error! "Integrant system" halt)))

(defn start-dev-stack!
  "Start HTTP, nREPL, and headless Portal in one JVM and wait for shutdown."
  ([] (start-dev-stack! {}))
  ([opts]
   (let [server-overrides (select-keys opts [:db-path :host :port])
         nrepl-host (or (:nrepl-host opts) (env-string "QS_NREPL_HOST" "127.0.0.1"))
         nrepl-port (or (:nrepl-port opts) (env-port "QS_NREPL_PORT" 8001))
         portal-options (cond-> {}
                          (contains? opts :portal-host) (assoc :host (:portal-host opts))
                          (contains? opts :portal-port) (assoc :port (:portal-port opts)))
         nrepl-server (atom nil)
         stopped? (atom false)
         runtime (Runtime/getRuntime)
         shutdown-hook (Thread. (fn [] (stop-dev-stack! nrepl-server stopped?)))]
     (binding [*server-overrides* server-overrides]
       (go))
     (try
       (Runtime/.addShutdownHook runtime shutdown-hook)
       (let [nrepl (start-nrepl! nrepl-host nrepl-port)]
         (reset! nrepl-server nrepl)
         (write-nrepl-port! (:port nrepl))
         (let [portal-info (portal-headless! portal-options)
               running state/system
               http-host (get-in running [:qs.server/http :host])
               http-port (system/bound-port running)]
           (println (str "HTTP: http://" (local-host http-host) ":" http-port))
           (println (str "nREPL: " (local-host nrepl-host) ":" (:port nrepl)))
           (println (str "Portal: " (:local-url portal-info)))
           (flush)
           @(promise)))
       (catch Exception e
         (stop-dev-stack! nrepl-server stopped?)
         (ignore-error! "shutdown hook removal" #(Runtime/.removeShutdownHook runtime shutdown-hook))
         (throw e))))))
