(ns dev
  "Development workbench for the local Quicksilver server."
  (:require [integrant.repl :as ig-repl]
            [integrant.repl.state :as state]
            [portal.api :as portal]
            [quicksilver.log.api :as log]
            [quicksilver.server.system :as system]
            [quicksilver.store.api :as store])
  (:import [java.util Date]))

;; build-config reads QS_* environment variables; integrant-config adds the
;; :qs.server/* component graph expected by Integrant.
(defn- prep-config []
  (system/integrant-config (system/build-config)))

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
