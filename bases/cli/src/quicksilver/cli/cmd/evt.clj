(ns quicksilver.cli.cmd.evt
  "Aux event append, lookup, pin, and GC commands over HTTP."
  (:require [clojure.string :as str]
            [quicksilver.cli.opts :as opts]))

(defn- pretty-or-edn-settings [args]
  (let [settings (opts/resolve-settings args)]
    (when-not (#{:pretty :edn} (opts/output-format settings))
      (opts/usage-error "This command supports only pretty and edn formats" (:dispatch args)))
    settings))

(defn- keyword-text [value]
  (str/replace (str value) #"^:" ""))

(defn- parse-kind [value dispatch]
  (let [kind (keyword (str/replace (str value) #"^:" ""))]
    (if (and (some? (namespace kind)) (not (str/blank? (name kind))))
      kind
      (opts/usage-error "Invalid --kind: expected a namespace-qualified keyword" dispatch))))

(defn- parse-uuid-option [value flag dispatch]
  (when (some? value)
    (or (opts/try-uuid value)
        (opts/usage-error (str "Invalid " flag ": expected a UUID") dispatch))))

(defn- parse-required-rfc3339 [value flag dispatch]
  (when-not (nil? value)
    (opts/parse-rfc3339 value flag dispatch)))

(defn- direct-uuid-guidance! []
  (binding [*out* *err*]
    (println "Provide an anchor UUID directly with --ref <uuid> for an append-only token.")))

(defn- resolve-ref! [settings sign]
  (if-let [id (opts/try-uuid sign)]
    id
    (let [result (opts/request! settings :get "/q/resolve" {"sign" sign} nil)]
      (if-not (:ok result)
        (do
          (opts/print-server-error settings result)
          (direct-uuid-guidance!)
          (opts/halt! 1))
        (let [resolution (:data result)
              anchor-id (get-in resolution [:anchor :anchor/id])]
          (if (and (opts/resolution-successful? resolution) (uuid? anchor-id))
            anchor-id
            (do
              (binding [*out* *err*]
                (println (str "Error: could not resolve " (pr-str (str sign)) ": "
                              (case (:status resolution)
                                :not-found "not found"
                                :ambiguous "ambiguous designation"
                                (str "unexpected resolution status "
                                     (pr-str (:status resolution)))))))
              (direct-uuid-guidance!)
              (opts/halt! 1))))))))

(defn- add-command [{:keys [opts dispatch] :as args}]
  (let [settings (opts/resolve-settings args)
        kind (parse-kind (opts/required-value args :kind "An event kind is required" dispatch)
                         dispatch)
        source (opts/required-value args :source "An event source is required" dispatch)
        summary (opts/required-value args :summary "An event summary is required" dispatch)
        at (parse-required-rfc3339 (:at opts) "--at" dispatch)
        dedupe-key (when (contains? opts :dedupe-key)
                     (let [value (str (:dedupe-key opts))]
                       (when (str/blank? value)
                         (opts/usage-error "--dedupe-key must not be blank" dispatch))
                       value))
        refs (cond
               (nil? (:ref opts)) []
               (coll? (:ref opts)) (:ref opts)
               :else [(:ref opts)])
        resolved-refs (mapv #(resolve-ref! settings %) refs)
        run (parse-uuid-option (:run opts) "--run" dispatch)
        props (when (contains? opts :props) (opts/parse-props (:props opts)))
        body (cond-> {:evt/kind kind
                      :evt/source source
                      :evt/summary summary}
               at (assoc :evt/at at)
               dedupe-key (assoc :evt/dedupe-key dedupe-key)
               (seq resolved-refs) (assoc :evt/refs (set resolved-refs))
               run (assoc :evt/run run)
               (:pinned opts) (assoc :evt/pinned? true)
               (some? props) (assoc :evt/props props))]
    (opts/handle-result args settings (opts/request! settings :post "/cmd/evt" nil body))))

(defn- ls-command [{:keys [opts dispatch] :as args}]
  (let [settings (opts/resolve-settings args)
        kind (when (some? (:kind opts))
               (parse-kind (:kind opts) dispatch))
        kind-ns (when (some? (:kind-ns opts))
                  (let [value (keyword (str/replace (str (:kind-ns opts)) #"^:" ""))]
                    (when (str/blank? (name value))
                      (opts/usage-error "Invalid --kind-ns" dispatch))
                    value))
        ref-id (when (some? (:ref opts))
                 (resolve-ref! settings (:ref opts)))
        pinned (opts/parse-boolean-option (:pinned opts) "--pinned" dispatch)
        from (parse-required-rfc3339 (:from opts) "--from" dispatch)
        to (parse-required-rfc3339 (:to opts) "--to" dispatch)
        limit (when (contains? opts :limit) (opts/parse-limit (:limit opts) dispatch))
        run (parse-uuid-option (:run opts) "--run" dispatch)
        query (opts/compact-query
               {"kind" (some-> kind keyword-text)
                "kind-ns" (some-> kind-ns keyword-text)
                "source" (:source opts)
                "ref" (some-> ref-id str)
                "run" (some-> run str)
                "pinned" (some-> pinned str)
                "from" from
                "to" to
                "limit" (some-> limit str)})]
    (opts/handle-result args settings (opts/request! settings :get "/q/evts" query nil))))

(defn- show-command [args]
  (let [settings (pretty-or-edn-settings args)
        dispatch (:dispatch args)
        id (or (opts/try-uuid (opts/required-value args :id "An event UUID is required" dispatch))
               (opts/usage-error "Invalid event UUID" dispatch))]
    (opts/handle-result args settings (opts/request! settings :get (str "/q/evts/" id) nil nil))))

(defn- pin-command [args pinned?]
  (let [settings (pretty-or-edn-settings args)
        dispatch (:dispatch args)
        id (or (opts/try-uuid (opts/required-value args :id "An event UUID is required" dispatch))
               (opts/usage-error "Invalid event UUID" dispatch))]
    (opts/handle-result args settings
                        (opts/request! settings :post "/cmd/evt/pin" nil
                                       {:evt/id id :pinned? pinned?}))))

(defn- pin [args] (pin-command args true))
(defn- unpin [args] (pin-command args false))

(defn- gc-command [{:keys [opts dispatch] :as args}]
  (let [settings (pretty-or-edn-settings args)
        as-of (when (some? (:as-of opts))
                (opts/parse-rfc3339 (:as-of opts) "--as-of" dispatch))
        body (cond-> {:dry-run? (not (true? (:apply opts)))}
               (:purge-archived opts) (assoc :allow-purge-archived? true)
               as-of (assoc :as-of as-of))]
    (opts/handle-result args settings (opts/request! settings :post "/sys/evt/gc" nil body))))

(def ^:private id-arg
  {:id {:positional true :coerce :string :desc "Event UUID" :ref "<evt-uuid>"}})

(def ^:private kind-options
  {:kind {:coerce :string :desc "Event kind filter" :ref "<ns/name>"}
   :kind-ns {:coerce :string :desc "Event kind namespace filter" :ref "<ns>"}})

(def ^:private ref-options
  {:ref {:coerce [] :desc "Anchor UUID or sign reference (repeatable)" :ref "<sign-or-id>"}})

(def ^:private query-ref-options
  {:ref {:coerce :string :desc "Anchor UUID or sign reference" :ref "<sign-or-id>"}})

(def ^:private query-options
  (merge kind-options query-ref-options
         {:source {:coerce :string :desc "Event source filter" :ref "<src>"}
          :run {:coerce :string :desc "Run UUID filter" :ref "<uuid>"}
          :pinned {:coerce :string :desc "Pinned filter (true|false)" :ref "<true|false>"}
          :from {:coerce :string :desc "Lower event-time bound" :ref "<RFC3339>"}
          :to {:coerce :string :desc "Upper event-time bound" :ref "<RFC3339>"}
          :limit {:coerce :string :desc "Maximum number of events" :ref "<n>"}}))

(defn- command [cmds doc run spec & [args->opts extra]]
  (cond-> {:cmds cmds :doc doc :fn run :spec spec :restrict true :restrict-args true}
    args->opts (assoc :args->opts args->opts)
    extra (merge extra)))

(def commands
  [(command ["evt" "add"] "Append one immutable Aux event (append)" add-command
            (merge {:kind {:coerce :string :desc "Event kind" :ref "<ns/name>"}
                    :source {:coerce :string :desc "Event source" :ref "<src>"}
                    :summary {:coerce :string :desc "Event summary" :ref "<text>"}}
                   ref-options
                   {:at {:coerce :string :desc "Event time" :ref "<RFC3339>"}
                    :dedupe-key {:coerce :string :desc "Deterministic UUIDv5 dedupe key" :ref "<key>"}
                    :run {:coerce :string :desc "Run UUID" :ref "<uuid>"}
                    :pinned {:coerce :boolean :desc "Pin the event"}
                    :props {:coerce :string :desc "EDN properties map" :ref "<edn-map>"}})
            nil {:repeated-opts true})
   (command ["evt" "ls"] "List Aux events (read)" ls-command query-options)
   (command ["evt" "show"] "Show one Aux event (read)" show-command id-arg [:id])
   (command ["evt" "pin"] "Pin one Aux event (admin)" pin id-arg [:id])
   (command ["evt" "unpin"] "Unpin one Aux event (admin)" unpin id-arg [:id])
   (command ["evt" "gc"] "Preview event GC; commit only with --apply (admin)" gc-command
            {:apply {:coerce :boolean :desc "Apply the GC plan"}
             :purge-archived {:coerce :boolean
                              :desc "Allow deleting expired :zst archive-required events"}
             :as-of {:coerce :string :desc "Explicit as-of instant" :ref "<RFC3339>"}})])
