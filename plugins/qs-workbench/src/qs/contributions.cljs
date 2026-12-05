(ns qs.contributions
  "Programmatic module contributions registered from CLJC/CLJS module files.

  A code module can carry its static manifest (views/containers) and register
  commands with `qs.commands/register!` at load time."
)

(defonce ^:private modules (atom []))

(defn register!
  "Registers one module's contributions.

  Required: `:qs/module 1`, `:id`. Optional: `:title`, `:plugin-id`,
  `:views` and `:view-containers` vectors (same schema as EDN definitions)."
  [module]
  (when-not (= 1 (:qs/module module))
    (throw (ex-info "module :qs/module must be 1" {:module module})))
  (when-not (and (string? (:id module)) (seq (:id module)))
    (throw (ex-info "module :id must be a non-empty string" {:module module})))
  (swap! modules conj module)
  module)

(defn all []
  @modules)

(defn devices
  "Device layout overrides contributed by code modules."
  []
  (reduce merge {} (keep :devices (all))))

(defn views
  "Views contributed by code modules."
  []
  (vec (mapcat (fn [module] (or (:views module) [])) (all))))

(defn containers
  "View containers contributed by code modules."
  []
  (vec (mapcat (fn [module] (or (:view-containers module) [])) (all))))

(defn reset! []
  (reset! modules []))
