(ns qs.cancellation
  "Cooperative cancellation tokens, modeled after VS Code's CancellationToken.

  Command handlers receive `(:token ctx)` and are expected to cooperate:
  - call `cancelled?` at safe points
  - call `throw-if-cancelled!` before expensive work
  - optionally use `on-cancel!` to abort I/O

  Cancellation is cooperative; it never forcibly interrupts a handler."
)

(defprotocol CancellationToken
  (cancelled? [token])
  (on-cancel! [token callback] "Registers a callback; returns a disposer.")
  (throw-if-cancelled! [token]))

(defprotocol CancellationTokenSource
  (token [source])
  (cancel! [source] [source reason]))

(defn source
  "Creates a CancellationTokenSource; `(token source)` is its token."
  []
  (let [cancelled (atom false)
        reason (atom nil)
        callbacks (atom [])
        cancel!* (fn [why]
                   (when-not @cancelled
                     (reset! cancelled true)
                     (reset! reason why)
                     (let [entries @callbacks]
                       (reset! callbacks [])
                       (doseq [{:keys [callback]} entries]
                         (try (callback why) (catch :default _ nil))))))
        tok (reify CancellationToken
              (cancelled? [_] @cancelled)
              (on-cancel! [_ callback]
                (if @cancelled
                  (do
                    (try (callback @reason) (catch :default _ nil))
                    (fn [] nil))
                  (let [entry {:callback callback}]
                    (swap! callbacks conj entry)
                    (fn []
                      (swap! callbacks
                             (fn [entries]
                               (filterv (fn [item] (not (identical? item entry))) entries)))))))
              (throw-if-cancelled! [_]
                (when @cancelled
                  (throw (ex-info "cancelled" {:cancelled true :reason @reason})))))]
    (reify CancellationTokenSource
      (token [_] tok)
      (cancel! [_] (cancel!* nil))
      (cancel! [_ why] (cancel!* why)))))
