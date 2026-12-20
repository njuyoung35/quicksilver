(ns quicksilver.server.main
  (:require [malli.core :as m]
            [quicksilver.server.system :as system]))

(m/=> -main [:=> [:cat [:seqable :string]] :nil])
(defn -main [& _args]
  (let [config (system/build-config)
        started (system/start! config)
        stopped (atom false)]
    (Runtime/.addShutdownHook (Runtime/getRuntime)
                              (Thread. (fn []
                                         (when (compare-and-set! stopped false true)
                                           (system/stop! started)))))
    (println (str "Quicksilver server listening on http://"
                  (:host config) ":" (system/bound-port started)
                  " (db: " (:db-path config) ")"))
    (flush)
    nil))
