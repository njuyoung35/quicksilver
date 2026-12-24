(ns quicksilver.cli.cmd.anchor
  "Anchor, designation, and log reference commands."
  (:require [clojure.string :as str]
            [quicksilver.cli.opts :as opts]))

(defn- required-uuid [value message dispatch]
  (or (opts/parse-id value dispatch)
      (opts/usage-error message dispatch)))

(defn- parse-scheme [value dispatch]
  (when-not (nil? value)
    (case (str/lower-case (str/replace (str value) #"^:" ""))
      "code" :code
      "handle" :handle
      "label" :label
      "nick" :nick
      "uri" :uri
      (opts/usage-error "Invalid --scheme: expected code, handle, label, nick, or uri" dispatch))))

(defn- parse-anchor-status [value dispatch]
  (when-not (nil? value)
    (case (str/lower-case (str value))
      "active" :active
      "archived" :archived
      "merged" :merged
      "all" :all
      (opts/usage-error "Invalid --status: expected active, archived, merged, or all" dispatch))))

(defn- parse-single-tag [value dispatch]
  (when (some? value)
    (let [tags (opts/parse-tags value)]
      (if (= 1 (count tags))
        (str/replace (str (first tags)) #"^:" "")
        (opts/usage-error "Invalid --tag: expected exactly one non-blank tag" dispatch)))))

(defn- desig-option [opts dispatch]
  (let [schemes [:code :handle :label :nick :uri]
        selected (filter #(contains? opts %) schemes)]
    (cond
      (empty? selected)
      (opts/usage-error "Exactly one of --code, --handle, --label, --nick, or --uri is required"
                        dispatch)

      (next selected)
      (opts/usage-error "Only one of --code, --handle, --label, --nick, or --uri may be provided"
                        dispatch)

      :else
      (let [scheme (first selected)
            value (get opts scheme)]
        (if (str/blank? (str value))
          (opts/usage-error (str "--" (name scheme) " requires a non-blank value") dispatch)
          [scheme (str value)])))))

(defn- anchor-desig-inputs [opts dispatch]
  (let [values (or (:desig opts) [])
        positional (map (fn [value]
                          (when (str/blank? (str value))
                            (opts/usage-error "Anchor designations must not be blank" dispatch))
                          {:desig/scheme (if (str/starts-with? (str value) "@")
                                           :handle
                                           :code)
                           :desig/value (str value)})
                        values)
        flagged (keep (fn [scheme]
                        (when (contains? opts scheme)
                          (let [value (get opts scheme)]
                            (when (str/blank? (str value))
                              (opts/usage-error (str "--" (name scheme)
                                                     " requires a non-blank value")
                                                dispatch))
                            {:desig/scheme scheme
                             :desig/value (str value)})))
                      [:handle :code :label :nick :uri])]
    (vec (concat positional flagged))))

(defn- anchor-new-command [args]
  (let [settings (opts/resolve-settings args)
        opts (:opts args)
        dispatch (:dispatch args)
        tags (opts/parse-tags (:tag opts))
        desigs (anchor-desig-inputs opts dispatch)
        body (cond-> {}
               (seq tags) (assoc :anchor/tags tags)
               (seq desigs) (assoc :desigs desigs))
        result (opts/request! settings :post "/cmd/anchor" nil body)]
    (opts/handle-result args settings result)))

(defn- anchor-ls-command [args]
  (let [settings (opts/resolve-settings args)
        opts (:opts args)
        dispatch (:dispatch args)
        status (parse-anchor-status (:status opts) dispatch)
        tag (parse-single-tag (:tag opts) dispatch)
        limit (when (contains? opts :limit)
                (opts/parse-limit (:limit opts) dispatch))
        query (opts/compact-query {"status" (some-> status name)
                                   "tag" tag
                                   "limit" (some-> limit str)})
        result (opts/request! settings :get "/q/anchors" query nil)]
    (if (:ok result)
      (let [format-key (opts/output-format settings)
            data (:data result)
            data (if (and (vector? data) (not= :edn format-key))
                   {:anchors data}
                   data)]
        (opts/print-output args settings data))
      (opts/print-server-error settings result))))

(defn- anchor-show-command [args]
  (let [settings (opts/resolve-settings args)
        dispatch (:dispatch args)
        sign (opts/required-value args :sign "An anchor sign or UUID is required" dispatch)
        anchor-id (opts/resolve-anchor-id! settings sign)
        result (opts/request! settings :get (str "/q/anchors/" anchor-id) nil nil)]
    (opts/handle-result args settings result)))

(defn- anchor-desig-add-command [args]
  (let [settings (opts/resolve-settings args)
        dispatch (:dispatch args)
        sign (opts/required-value args :anchor "An anchor sign or UUID is required" dispatch)
        [scheme value] (desig-option (:opts args) dispatch)
        primary? (boolean (get-in args [:opts :primary]))
        anchor-id (opts/resolve-anchor-id! settings sign)
        input (cond-> {:desig/target anchor-id
                       :desig/scheme scheme
                       :desig/value value}
                primary? (assoc :desig/primary? true))
        result (opts/request! settings :post "/cmd/desig" nil input)]
    (opts/handle-result args settings result)))

(defn- anchor-desig-id-command [args endpoint]
  (let [settings (opts/resolve-settings args)
        dispatch (:dispatch args)
        desig-id (required-uuid (get-in args [:opts :desig])
                                "A designation UUID is required" dispatch)
        result (opts/request! settings :post endpoint nil {:desig/id desig-id})]
    (opts/handle-result args settings result)))

(defn- anchor-desig-primary-command [args]
  (anchor-desig-id-command args "/cmd/desig/primary"))

(defn- anchor-desig-retire-command [args]
  (anchor-desig-id-command args "/cmd/desig/retire"))

(defn- anchor-lifecycle-command [args endpoint]
  (let [settings (opts/resolve-settings args)
        dispatch (:dispatch args)
        sign (opts/required-value args :sign "An anchor sign or UUID is required" dispatch)
        anchor-id (opts/resolve-anchor-id! settings sign)
        result (opts/request! settings :post endpoint nil {:anchor/id anchor-id})]
    (opts/handle-result args settings result)))

(defn- anchor-archive-command [args]
  (anchor-lifecycle-command args "/cmd/anchor/archive"))

(defn- anchor-unarchive-command [args]
  (anchor-lifecycle-command args "/cmd/anchor/unarchive"))

(defn- anchor-merge-command [args]
  (let [settings (opts/resolve-settings args)
        dispatch (:dispatch args)
        source (opts/required-value args :source "A source anchor sign or UUID is required" dispatch)
        target (opts/required-value args :target "A target anchor sign or UUID is required" dispatch)
        source-id (opts/resolve-anchor-id! settings source)
        target-id (opts/resolve-anchor-id! settings target)
        result (opts/request! settings :post "/cmd/anchor/merge" nil
                              {:source-id source-id
                               :target-id target-id})]
    (opts/handle-result args settings result)))

(defn- ref-resolve-only-command [args settings sign scheme]
  (let [query (opts/compact-query {"sign" sign
                                   "scheme" (some-> scheme name)})
        result (opts/request! settings :get "/q/resolve" query nil)]
    (if (:ok result)
      (if (opts/resolution-successful? (:data result))
        (opts/handle-result args settings result)
        (opts/print-resolution-failure sign (:data result)))
      (opts/print-server-error settings result))))

(defn- ref-command [args]
  (let [settings (opts/resolve-settings args)
        opts (:opts args)
        dispatch (:dispatch args)
        sign (opts/required-value args :sign "A sign or anchor UUID is required" dispatch)
        scheme (parse-scheme (:scheme opts) dispatch)
        day (when (:day opts)
              (opts/parse-day (:day opts) dispatch))
        limit (when (contains? opts :limit)
                (opts/parse-limit (:limit opts) dispatch))
        include-absorbed (opts/parse-boolean-option (:include-absorbed opts)
                                                    "--include-absorbed"
                                                    dispatch)]
    (if (:resolve-only opts)
      (ref-resolve-only-command args settings sign scheme)
      (let [id (opts/try-uuid sign)
            query (opts/compact-query {"sign" (when-not id sign)
                                       "id" (some-> id str)
                                       "scheme" (some-> scheme name)
                                       "day" day
                                       "limit" (some-> limit str)
                                       "include-absorbed" (when (some? include-absorbed)
                                                            (str include-absorbed))})
            result (opts/request! settings :get "/q/refs" query nil)]
        (opts/handle-result args settings result)))))

(def ^:private anchor-sign-options
  {:sign {:positional true
          :coerce :string
          :desc "Anchor sign or UUID"
          :ref "<sign-or-id>"}})

(def ^:private anchor-merge-options
  {:source {:positional true
            :coerce :string
            :desc "Source anchor sign or UUID"
            :ref "<source-sign-or-id>"}
   :target {:positional true
            :coerce :string
            :desc "Target anchor sign or UUID"
            :ref "<target-sign-or-id>"}})

(def ^:private desig-id-options
  {:desig {:positional true
           :coerce :string
           :desc "Designation UUID"
           :ref "<uuid>"}})

(def ^:private anchor-new-options
  {:desig {:positional true
           :coerce []
           :desc "Initial designation; @value is a handle, otherwise a code"
           :ref "<designation>"}
   :handle {:coerce :string
            :desc "Initial handle designation"
            :ref "<handle>"}
   :code {:coerce :string
          :desc "Initial code designation"
          :ref "<code>"}
   :label {:coerce :string
           :desc "Initial label designation"
           :ref "<label>"}
   :nick {:coerce :string
          :desc "Initial nick designation"
          :ref "<nick>"}
   :uri {:coerce :string
         :desc "Initial URI designation"
         :ref "<uri>"}
   :tag {:alias :t
         :coerce []
         :desc "Anchor tag (repeatable; comma-separated values allowed)"
         :ref "<tag>"}})

(def ^:private anchor-ls-options
  {:status {:coerce :string
            :desc "Anchor status filter"
            :ref "<active|archived|merged|all>"}
   :tag {:alias :t
         :coerce :string
         :desc "Filter by exactly one tag"
         :ref "<tag>"}
   :limit {:coerce :string
           :desc "Maximum number of anchors"
           :ref "<n>"}})

(def ^:private anchor-desig-add-options
  {:anchor {:positional true
            :coerce :string
            :desc "Anchor sign or UUID"
            :ref "<sign-or-id>"}
   :code {:coerce :string
          :desc "Code designation value"
          :ref "<value>"}
   :handle {:coerce :string
            :desc "Handle designation value"
            :ref "<value>"}
   :label {:coerce :string
           :desc "Label designation value"
           :ref "<value>"}
   :nick {:coerce :string
          :desc "Nick designation value"
          :ref "<value>"}
   :uri {:coerce :string
         :desc "URI designation value"
         :ref "<value>"}
   :primary {:coerce :boolean
             :desc "Make the new designation primary for its scheme"}})

(def ^:private ref-options
  {:sign {:positional true
          :coerce :string
          :desc "Anchor sign or UUID"
          :ref "<sign-or-id>"}
   :scheme {:coerce :string
            :desc "Designation scheme for sign interpretation"
            :ref "<code|handle|label|nick|uri>"}
   :day {:coerce :string
         :desc "Filter logs to a day"
         :ref "<YYYY-MM-DD>"}
   :limit {:coerce :string
           :desc "Maximum number of referenced logs"
           :ref "<n>"}
   :include-absorbed {:coerce :string
                      :desc "Include absorbed anchors (true|false)"
                      :ref "<true|false>"}
   :resolve-only {:coerce :boolean
                  :desc "Only resolve the sign and print the anchor identity"}})

(def commands
  "Command descriptors for anchor and reference operations."
  [{:cmds ["anchor" "new"]
    :doc "Create an anchor with initial designations"
    :fn anchor-new-command
    :args->opts (repeat :desig)
    :repeated-opts true
    :restrict true
    :spec anchor-new-options}
   {:cmds ["anchor" "ls"]
    :doc "List anchors"
    :fn anchor-ls-command
    :restrict true
    :restrict-args true
    :spec anchor-ls-options}
   {:cmds ["anchor" "show"]
    :doc "Show an anchor and its designations"
    :fn anchor-show-command
    :args->opts [:sign]
    :restrict true
    :restrict-args true
    :spec anchor-sign-options}
   {:cmds ["anchor" "desig" "add"]
    :doc "Add a designation to an anchor"
    :fn anchor-desig-add-command
    :args->opts [:anchor]
    :restrict true
    :restrict-args true
    :spec anchor-desig-add-options}
   {:cmds ["anchor" "desig" "primary"]
    :doc "Make a designation primary for its scheme"
    :fn anchor-desig-primary-command
    :args->opts [:desig]
    :restrict true
    :restrict-args true
    :spec desig-id-options}
   {:cmds ["anchor" "desig" "retire"]
    :doc "Retire a designation"
    :fn anchor-desig-retire-command
    :args->opts [:desig]
    :restrict true
    :restrict-args true
    :spec desig-id-options}
   {:cmds ["anchor" "archive"]
    :doc "Archive an anchor"
    :fn anchor-archive-command
    :args->opts [:sign]
    :restrict true
    :restrict-args true
    :spec anchor-sign-options}
   {:cmds ["anchor" "unarchive"]
    :doc "Unarchive an anchor"
    :fn anchor-unarchive-command
    :args->opts [:sign]
    :restrict true
    :restrict-args true
    :spec anchor-sign-options}
   {:cmds ["anchor" "merge"]
    :doc "Merge a source anchor into a target anchor"
    :fn anchor-merge-command
    :args->opts [:source :target]
    :restrict true
    :restrict-args true
    :spec anchor-merge-options}
   {:cmds ["ref"]
    :doc "Find logs that mention an anchor or designation"
    :fn ref-command
    :args->opts [:sign]
    :restrict true
    :restrict-args true
    :spec ref-options}])
