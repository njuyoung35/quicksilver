(ns quicksilver.server.main
  (:require [malli.core :as m]
            [quicksilver.server.auth :as auth]
            [quicksilver.server.system :as system]))

(defn- warn-if-auth-disabled! [config]
  (when (nil? (:auth config))
    (binding [*out* *err*]
      (println (str "WARN: Quicksilver authentication is disabled. "
                    "Set QS_AUTH_TOKENS_FILE or QS_AUTH_TOKENS_EDN; "
                    "do not expose this server beyond loopback.")))))

(m/=> -main [:=> [:cat [:seqable :string]] :nil])
(defn -main [& _args]
  (try
    (let [overrides (cond-> {}
                      (nil? (System/getenv "QS_PORT")) (assoc :port 18081))
          config (system/build-config overrides)
          _ (warn-if-auth-disabled! config)
          started (system/start! config)
          stopped (atom false)]
      (Runtime/.addShutdownHook (Runtime/getRuntime)
                                (Thread. (fn []
                                           (when (compare-and-set! stopped false true)
                                             (system/stop! started)
                                             (println "Quicksilver server stopped")
                                             (flush)))))
      (println (str "Quicksilver server listening on http://"
                    (:host config) ":" (system/bound-port started)
                    " (db: " (:db-path config) ")"))
      (flush)
      nil)
    (catch Exception exception
      (if (auth/auth-config-error? exception)
        (do
          (binding [*out* *err*]
            (println (str "Error: " (ex-message exception))))
          (flush)
          (System/exit 1))
        (throw exception)))))
