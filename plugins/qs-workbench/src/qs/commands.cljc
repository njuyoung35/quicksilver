(ns qs.commands
  "Programmatic command registry shared by server-side Clojure(Script).

  Plugins and core namespaces call `register!` at load/activate time. Command
  handlers receive `(ctx args)` and return an effect map, e.g.
  `{:effects [{:effect :store/patch :value {...}}]}`. The HTTP layer executes
  them; the client applies the returned effects."
  (:require [clojure.string :as str]
            [qs.cancellation :as cancellation]))

(defonce ^:private registry (atom {}))

(defn register!
  "Registers (or replaces) a command.

  Required: :id, :title. Optional: :category, :scope, :key, :args, :handler.
  Registration is programmatic and idempotent per id."
  [command]
  (let [id (:id command)]
    (when-not (and (string? id) (seq id))
      (throw (ex-info "command :id must be a non-empty string" {:command command})))
    (when-not (re-matches #"[A-Za-z0-9_.-]+[:/][A-Za-z0-9_.:-]+" id)
      (throw (ex-info "command :id must be namespaced (e.g. editor/save or view:toggle-panel)" {:command command})))
    (swap! registry assoc id (assoc command :id id))
    command))

(defn unregister!
  "Removes one command by id."
  [id]
  (swap! registry dissoc id))

(defn get-command [id]
  (get @registry id))

(defn all
  "All registered commands, in deterministic order."
  []
  (->> @registry
       vals
       (sort-by (fn [command]
                  (str (:category command) "/" (:title command) "/" (:id command))))
       vec))

(defn command-namespace [id]
  (first (str/split (str id) #"[/:]" 2)))

(defn normalize-args
  "Canonical argument descriptors for the client. Legacy shorthand values such
  as `:string` become `{:type \"string\" :required true}`."
  [args]
  (if (map? args)
    (into {}
          (map (fn [[key value]]
                 [key (if (map? value)
                        value
                        {:type (if (keyword? value) (name value) (str value))
                         :required true})]))
          args)
    args))

(defn namespaces
  "Command namespaces and counts for palette prefix completion."
  []
  (->> (all)
       (map (fn [command] (command-namespace (:id command))))
       frequencies
       (map (fn [[name count]] {:name name :count count}))
       (sort-by :name)
       vec))

(defn metadata
  "Serializable command descriptors (no handlers)."
  []
  (mapv (fn [command]
          (cond-> (select-keys command [:id :title :category :scope :key :args :form :palette :confirm :icon :cancelable :context])
            (:args command) (update :args normalize-args)))
        (all)))

(defonce ^:private active (atom {}))

(defn begin!
  "Creates and tracks a cancellation token for a request id.
  Returns the token, or nil when the request has no id."
  [request-id]
  (when (string? request-id)
    (let [source (cancellation/source)]
      (swap! active assoc request-id source)
      (cancellation/token source))))

(defn finish! [request-id]
  (when (string? request-id)
    (swap! active dissoc request-id))
  nil)

(defn cancel-request!
  "Cancels an in-flight command by request id. Returns true when found."
  [request-id]
  (if-let [source (get @active request-id)]
    (do (cancellation/cancel! source) true)
    false))

(defn- error-cancelled? [error]
  (try
    (true? (:cancelled (ex-data error)))
    (catch :default _ false)))

(defn- promise-like? [value]
  (and (some? value) (fn? (.-then value))))

(defn- finish-result [ctx id result]
  (if (and (:token ctx) (cancellation/cancelled? (:token ctx)))
    {:ok false :id id :cancelled true :error "cancelled"}
    (merge {:ok true :id id} result)))

(defn execute!
  "Executes a command handler. Returns `{:ok true :id ... :effects [...]}`
  or `{:ok false :id ... :error ...}`. May return a promise when the
  handler returns one. The token is available at `(:token ctx)` and is
  checked before/after the handler."
  [ctx id args]
  (if-let [command (get-command id)]
    (let [token (:token ctx)]
      (if (and token (cancellation/cancelled? token))
        {:ok false :id id :cancelled true :error "cancelled"}
        (try
          (let [handler (:handler command)
                result (if handler (handler ctx (or args {})) {})]
            (if (promise-like? result)
              (-> result
                  (.then (fn [value] (finish-result ctx id value)))
                  (.catch (fn [error]
                            {:ok false
                             :id id
                             :cancelled (error-cancelled? error)
                             :error (or (ex-message error) (str error))})))
              (finish-result ctx id result)))
          (catch :default error
            {:ok false
             :id id
             :cancelled (error-cancelled? error)
             :error (or (ex-message error) (str error))}))))
    {:ok false
     :id id
     :error (str "unknown command: " id)}))
