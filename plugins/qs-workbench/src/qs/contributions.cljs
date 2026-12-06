(ns qs.contributions
  "Programmatic module contributions registered from CLJC/CLJS module files.

  A code module carries a self-contained manifest (`:qs/module`, `:id`,
  `:version`, `:api`) plus optional views/containers/devices/input-prefixes.
  Commands are registered with `qs.commands/register!` at load time."
)

(defonce ^:private modules (atom []))

(defn register!
  "Registers one module's contributions.

  Required: `:qs/module 1`, `:id`, `:version`, `:api`. Optional: `:title`,
  `:plugin-id`, `:views`, `:view-containers`, `:devices` and `:input-prefixes`."
  [module]
  (when-not (= 1 (:qs/module module))
    (throw (ex-info "module :qs/module must be 1" {:module module})))
  (when-not (and (string? (:id module)) (seq (:id module)))
    (throw (ex-info "module :id must be a non-empty string" {:module module})))
  (when-not (and (string? (:version module)) (seq (:version module)))
    (throw (ex-info "module :version must be a non-empty string" {:module module})))
  (when-not (integer? (:api module))
    (throw (ex-info "module :api must be an integer" {:module module})))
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

(defn input-prefixes
  "Input prefixes contributed by code modules."
  []
  (vec (mapcat (fn [module] (or (:input-prefixes module) [])) (all))))

(defn reset! []
  (reset! modules []))
