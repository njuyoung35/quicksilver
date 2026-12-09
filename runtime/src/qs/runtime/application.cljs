(ns qs.runtime.application
  "Process-local application ownership: acquire/dispose resources and inspect small data traces.")

(defn create []
  (atom {:running? true :disposers [] :trace []}))

(defn running? [app] (:running? @app))

(defn record! [app event]
  (swap! app (fn [state]
               (if (:running? state)
                 (update state :trace #(vec (take-last 64 (conj % event))))
                 state))))

(defn inspect [app]
  (let [{:keys [running? trace disposers]} @app]
    {:running? running? :resources (count disposers) :trace trace}))

(defn own!
  "Owns an acquired resource's synchronous disposer. If already stopped, releases it immediately."
  [app dispose]
  (if (running? app)
    (swap! app update :disposers conj dispose)
    (dispose))
  nil)

(defn stop! [app]
  (when (running? app)
    (let [resources (:disposers @app)]
      (swap! app assoc :running? false :disposers [] :trace [])
      (doseq [dispose (rseq resources)]
        (try (dispose)
             (catch :default error
               (.error js/console "quicksilver: resource cleanup failed" (ex-message error))))))))

(defn compose!
  "Init borrows an instance while acquiring resources. On failure it is unwound in reverse order."
  [init]
  (let [app (create)]
    (try
      {:app app :configuration (init app)}
      (catch :default error
        (stop! app)
        (throw error)))))
