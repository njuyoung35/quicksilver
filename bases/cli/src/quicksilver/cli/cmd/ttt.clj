(ns quicksilver.cli.cmd.ttt
  "Horizon, schedule transitions, and explicit Janitor commands over HTTP."
  (:require [clojure.string :as str]
            [quicksilver.cli.opts :as opts]))

(defn- pretty-or-edn-settings [args]
  (let [settings (opts/resolve-settings args)]
    (when-not (#{:pretty :edn} (opts/output-format settings))
      (opts/usage-error "This command supports only pretty and edn formats" (:dispatch args)))
    settings))

(defn- target-id! [args settings]
  (opts/resolve-anchor-id! settings
                           (opts/required-value args :sign "An anchor sign or UUID is required"
                                                (:dispatch args))))

(defn- post-target! [args settings path payload]
  (let [target (target-id! args settings)
        result (opts/request! settings :post path nil (assoc payload :ttt/target target))]
    (opts/handle-result args settings result)))

(defn- parse-state [value dispatch]
  (case (str/lower-case (str/replace (str value) #"^:" ""))
    "inbox" :inbox
    "active" :active
    "snoozed" :snoozed
    "sealed" :sealed
    "archived" :archived
    (opts/usage-error "Expected a TTT state: inbox, active, snoozed, sealed, or archived" dispatch)))

(defn- parse-lens [value dispatch]
  (when (some? value)
    (if (#{"work" "review" "all"} value)
      value
      (opts/usage-error "Invalid --lens: expected work, review, or all" dispatch))))

(defn- until-option [args settings state]
  (let [text (get-in args [:opts :until])
        dispatch (:dispatch args)]
    (when (and (= :snoozed state) (nil? text))
      (opts/usage-error "Snoozing requires --until" dispatch))
    (when (some? text)
      (opts/parse-until text (opts/resolve-zone settings) dispatch))))

(defn- horizon-command [{:keys [opts dispatch] :as args}]
  (let [settings (opts/resolve-settings args)
        lens (parse-lens (:lens opts) dispatch)
        as-of (opts/parse-rfc3339 (:as-of opts) "--as-of" dispatch)
        archived (opts/parse-boolean-option (:include-archived opts) "--include-archived" dispatch)
        query (opts/compact-query {"lens" lens
                                   "include-hidden" (when (:all opts) "true")
                                   "include-archived" (some-> archived str)
                                   "as-of" as-of})]
    (opts/handle-result args settings (opts/request! settings :get "/q/horizon" query nil))))

(defn- queue-command [{:keys [opts dispatch] :as args}]
  (let [settings (opts/resolve-settings args)
        query (opts/compact-query {"as-of" (opts/parse-rfc3339 (:as-of opts) "--as-of" dispatch)
                                   "limit" (some-> (opts/parse-limit (:limit opts) dispatch) str)})]
    (opts/handle-result args settings (opts/request! settings :get "/q/ttt/queue" query nil))))

(defn- show-command [args]
  (let [settings (pretty-or-edn-settings args)
        target (target-id! args settings)]
    (opts/handle-result args settings (opts/request! settings :get (str "/q/ttt/" target) nil nil))))

(defn- set-command [{:keys [opts dispatch] :as args}]
  (let [settings (pretty-or-edn-settings args)
        state (parse-state (:state opts) dispatch)
        rule (opts/parse-rule (:rule opts) dispatch)
        until (until-option args settings state)
        payload (cond-> {:ttt/state state}
                  rule (assoc :ttt/rule rule)
                  until (assoc :ttt/until until))]
    (post-target! args settings "/cmd/ttt/set" payload)))

(defn- move-command [{:keys [opts dispatch] :as args}]
  (let [settings (pretty-or-edn-settings args)
        state (parse-state (:state opts) dispatch)
        rule (opts/parse-rule (:rule opts) dispatch)
        until (until-option args settings state)
        payload (cond-> {:to state}
                  rule (assoc :rule rule)
                  until (assoc :until until)
                  (:unseal opts) (assoc :unseal? true))]
    (post-target! args settings "/cmd/ttt/transition" payload)))

(defn- touch-command [args]
  (post-target! args (pretty-or-edn-settings args) "/cmd/ttt/touch" {}))

(defn- snooze-command [args]
  (let [settings (pretty-or-edn-settings args)
        until (until-option args settings :snoozed)]
    (post-target! args settings "/cmd/ttt/transition" {:to :snoozed :until until})))

(defn- seal-command [args]
  (post-target! args (pretty-or-edn-settings args) "/cmd/ttt/transition" {:to :sealed}))

(defn- unseal-command [{:keys [opts dispatch] :as args}]
  (let [settings (pretty-or-edn-settings args)
        to (case (:to opts)
             (nil "active") :active
             "inbox" :inbox
             (opts/usage-error "Invalid --to for unseal: expected active or inbox" dispatch))]
    (post-target! args settings "/cmd/ttt/transition" {:to to :unseal? true})))

(defn- tick-command [{:keys [opts dispatch] :as args}]
  (let [settings (pretty-or-edn-settings args)
        as-of (opts/parse-rfc3339 (:as-of opts) "--as-of" dispatch)
        limit (opts/parse-limit (:limit opts) dispatch)
        body (cond-> {:dry-run? (not (true? (:apply opts)))}
               as-of (assoc :as-of as-of)
               limit (assoc :limit limit))]
    (opts/handle-result args settings (opts/request! settings :post "/sys/ttt/tick" nil body))))

(defn- recompute-command [args]
  (let [settings (pretty-or-edn-settings args)]
    (opts/handle-result args settings (opts/request! settings :post "/sys/ttt/recompute" nil nil))))

(def ^:private sign-arg
  {:sign {:positional true :coerce :string :desc "Anchor sign or UUID" :ref "<sign-or-id>"}})

(def ^:private state-option
  {:coerce :string :desc "TTT state" :ref "<inbox|active|snoozed|sealed|archived>"})

(def ^:private until-options
  {:until {:coerce :string :desc "Local midnight on a date, or an RFC3339 instant"
           :ref "<YYYY-MM-DD|RFC3339>"}})

(def ^:private rule-options
  {:rule {:coerce :string :desc "TTT rule (e.g. effort or rule/manual)" :ref "<rule>"}})

(def ^:private as-of-options
  {:as-of {:coerce :string :desc "Explicit as-of instant (otherwise server time)" :ref "<RFC3339>"}})

(def ^:private queue-options
  (assoc as-of-options :limit {:coerce :string :desc "Maximum number of due records" :ref "<n>"}))

(defn- command [cmds doc run spec & [args->opts]]
  (cond-> {:cmds cmds :doc doc :fn run :spec spec :restrict true :restrict-args true}
    args->opts (assoc :args->opts args->opts)))

(def commands
  [(command ["horizon"] "Project the current view of anchored work" horizon-command
            (assoc as-of-options
                   :lens {:coerce :string :desc "Horizon lens (defaults to work)" :ref "<work|review|all>"}
                   :all {:coerce :boolean :desc "Include hidden rows"}
                   :include-archived {:coerce :string :desc "Include archived anchors (defaults to true)"
                                      :ref "<true|false>"}))
   (command ["ttt" "show"] "Show an anchor's attached TTT schedule" show-command sign-arg [:sign])
   (command ["ttt" "queue"] "List due TTT schedules" queue-command queue-options)
   (command ["ttt" "set"] "Attach or replace the TTT schedule (admin)" set-command
            (merge sign-arg {:state state-option} rule-options until-options) [:sign])
   (command ["ttt" "move"] "Transition a TTT schedule (admin)" move-command
            (merge sign-arg {:state (assoc state-option :positional true)
                             :unseal {:coerce :boolean :desc "Explicitly leave a sealed state"}}
                   rule-options until-options) [:sign :state])
   (command ["ttt" "touch"] "Refresh an active or inbox schedule (admin)" touch-command sign-arg [:sign])
   (command ["ttt" "snooze"] "Snooze an anchor until a specified time (admin)" snooze-command
            (merge sign-arg until-options) [:sign])
   (command ["ttt" "seal"] "Seal a TTT schedule (admin)" seal-command sign-arg [:sign])
   (command ["ttt" "unseal"] "Explicitly reopen a sealed schedule (admin)" unseal-command
            (assoc sign-arg :to {:coerce :string :desc "Destination (defaults to active)"
                                 :ref "<active|inbox>"}) [:sign])
   (command ["ttt" "tick"] "Preview due transitions; commit only with --apply (admin)" tick-command
            (assoc queue-options :apply {:coerce :boolean :desc "Commit the tick instead of previewing"}))
   (command ["ttt" "recompute"] "Rebuild derived TTT deadlines (admin)" recompute-command {})])
