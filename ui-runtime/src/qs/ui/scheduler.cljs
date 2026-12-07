(ns qs.ui.scheduler
  "At most one pending frame per root. An invalidation during commit schedules the next frame.")

(defn create [frame! cancel! commit!]
  (let [state (atom {:stopped? false :frame nil :commits 0})]
    {:request!
     (fn []
       (when (and (not (:stopped? @state)) (nil? (:frame @state)))
         (let [frame (frame! (fn [_]
                               (swap! state assoc :frame nil)
                               (when-not (:stopped? @state)
                                 (commit!)
                                 (swap! state update :commits inc))))]
           (swap! state assoc :frame frame))))
     :stop!
     (fn []
       (let [{:keys [frame]} @state]
         (swap! state assoc :stopped? true :frame nil)
         (when (some? frame) (cancel! frame))))
     :stats (fn [] {:commits (:commits @state) :pending-render? (some? (:frame @state))})}))
