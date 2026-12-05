(ns qs.commands
  "Programmatic command registry shared by server-side Clojure(Script).

  Plugins and core namespaces call `register!` at load/activate time. Command
  handlers receive `(ctx args)` and return an effect map, e.g.
  `{:effects [{:effect :store/patch :value {...}}]}`. The HTTP layer executes
  them; the client applies the returned effects."
  (:require [clojure.string :as str]))

(defonce ^:private registry (atom {}))

(defn register!
  "Registers (or replaces) a command.

  Required: :id, :title. Optional: :category, :scope, :key, :args, :handler.
  Registration is programmatic and idempotent per id."
  [command]
  (let [id (:id command)]
    (when-not (and (string? id) (seq id))
      (throw (ex-info "command :id must be a non-empty string" {:command command})))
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

(defn metadata
  "Serializable command descriptors (no handlers)."
  []
  (mapv (fn [command]
          (select-keys command [:id :title :category :scope :key :args :palette]))
        (all)))

(defn execute!
  "Executes a command handler. Returns `{:ok true :id ... :effects [...]}`
  or `{:ok false :id ... :error \"...\"}`."
  [ctx id args]
  (if-let [command (get-command id)]
    (try
      (let [handler (:handler command)
            result (if handler (handler ctx (or args {})) {})]
        (merge {:ok true :id id} result))
      (catch :default error
        {:ok false
         :id id
         :error (or (ex-message error) (str error))}))
    {:ok false
     :id id
     :error (str "unknown command: " id)}))
