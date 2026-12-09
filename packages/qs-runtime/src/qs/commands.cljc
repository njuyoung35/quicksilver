(ns qs.commands
  "Application-owned command invocation and cooperative cancellation."
  (:require [qs.cancellation :as cancellation]
            [qs.command.catalog :as catalog]
            [qs.runtime.application :as application]))

(defn create! [app definitions]
  (let [state (atom {:catalog (catalog/index definitions) :active {}})]
    (application/own! app
                      (fn []
                        (let [sources (vals (:active @state))]
                          (reset! state {:catalog {} :active {}})
                          (doseq [source sources] (cancellation/cancel! source :application-stop)))))
    {:state state :app app}))

(defn metadata [commands] (catalog/metadata (:catalog @(:state commands))))
(defn namespaces [commands] (catalog/namespaces (:catalog @(:state commands))))

(defn cancel-request! [commands request-id]
  (if-let [source (get-in @(:state commands) [:active request-id])]
    (do (cancellation/cancel! source :requested) true)
    false))

(defn- error-cancelled? [error]
  (true? (:cancelled (ex-data error))))

(defn- promise-like? [value]
  (and (some? value) (fn? (.-then value))))

(defn- failure [id error]
  {:ok false :id id :cancelled (error-cancelled? error)
   :error (or (ex-message error) (str error))})

(defn- finish-result [token id result]
  (if (and token (cancellation/cancelled? token))
    {:ok false :id id :cancelled true :error "cancelled"}
    (merge {:ok true :id id} result)))

(defn execute!
  "Executes within an existing invocation, including an optional nested command."
  [{:keys [command-runtime token] :as ctx} id args]
  (if-let [command (get-in @(:state command-runtime) [:catalog id])]
    (if (and token (cancellation/cancelled? token))
      {:ok false :id id :cancelled true :error "cancelled"}
      (try
        (let [value (if-let [handler (:handler command)] (handler ctx (or args {})) {})]
          (if (promise-like? value)
            (-> value (.then #(finish-result token id %)) (.catch #(failure id %)))
            (finish-result token id value)))
        (catch :default error (failure id error))))
    {:ok false :id id :error (str "unknown command: " id)}))

(defn invoke!
  "Starts, traces and releases a top-level invocation. Arguments/context are not traced."
  [{:keys [app state] :as commands} request-id ctx id args]
  (let [ref (if (and (string? request-id) (seq request-id)) request-id (str (random-uuid)))]
    (cond
      (not (application/running? app)) {:ok false :id id :error "application stopped"}
      (contains? (:active @state) ref) {:ok false :id id :error "request already active"}
      :else
      (let [source (cancellation/source)
            token (cancellation/token source)
            event {:invocation/id ref :command (when (string? id) id)}
            done (fn [result]
                   (swap! state update :active dissoc ref)
                   (application/record! app (assoc event :status (cond
                                                                  (:cancelled result) :cancelled
                                                                  (:ok result) :succeeded
                                                                  :else :failed)))
                   result)]
        (swap! state assoc-in [:active ref] source)
        (application/record! app (assoc event :status :running))
        (let [result (execute! (assoc ctx :command-runtime commands :token token) id args)]
          (if (promise-like? result)
            (-> result (.then done) (.catch #(done (failure id %))))
            (done result)))))))
