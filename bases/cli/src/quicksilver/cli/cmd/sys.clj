(ns quicksilver.cli.cmd.sys
  "Server status, snapshot, and client configuration commands."
  (:require [quicksilver.cli.backup :as backup]
            [quicksilver.cli.config :as config]
            [quicksilver.cli.format :as fmt]
            [quicksilver.cli.opts :as opts]))

(defn- health-command [args]
  (let [settings (opts/resolve-settings args)
        result (opts/request! settings :get "/sys/health" nil nil)]
    (opts/handle-result args settings result)))

(defn- whoami-command [args]
  (let [settings (opts/resolve-settings args)
        result (opts/request! settings :get "/sys/whoami" nil nil)]
    (opts/handle-result args settings result)))

(defn- export-command [args]
  (let [settings (opts/resolve-settings args)
        opts (:opts args)
        out (:out opts)
        force? (:force opts)
        dispatch (:dispatch args)]
    (when (and force? (nil? out))
      (opts/usage-error "--force requires --out" dispatch))
    (try
      (let [paths (when out (backup/output-paths out force?))
            result (opts/request! settings :get "/sys/export" nil nil)]
        (if (:ok result)
          (let [text (fmt/format-snapshot (:data result))]
            (if paths
              (do
                (backup/write-snapshot! paths text force?)
                (binding [*out* *err*]
                  (println (str "Saved snapshot to " (:snapshot paths)
                                " (checksum: " (:checksum paths) ")"))))
              (print text))
            0)
          (opts/print-server-error settings result)))
      (catch clojure.lang.ExceptionInfo exception
        (if (backup/invalid-output? exception)
          (opts/usage-error (ex-message exception) dispatch)
          (throw exception))))))

(defn- config-show-command [args]
  (let [resolved (opts/resolve-settings args)
        format-key (opts/output-format resolved)]
    (case format-key
      :edn (do (println (fmt/format-config-edn resolved)) 0)
      :pretty (do (println (fmt/format-config-pretty resolved)) 0)
      (opts/usage-error "Config output supports only pretty and edn formats"
                        (:dispatch args)))))

(defn- config-init-command [args]
  (let [force? (boolean (get-in args [:opts :force]))
        outcome (config/init-config! opts/*env* force?)]
    (if (:ok outcome)
      (do
        (println (str (if (:updated? outcome) "Updated config file: " "Created config file: ")
                      (:path outcome)
                      " (mode 600)"))
        0)
      (do
        (binding [*out* *err*]
          (println (str "Config file already exists: " (:path outcome)))
          (println "Use \"qs config init --force\" to overwrite it."))
        2))))

(def commands
  "Command descriptors for system and configuration operations."
  [{:cmds ["health"]
    :doc "Check server health"
    :fn health-command
    :restrict true
    :restrict-args true}
   {:cmds ["whoami"]
    :doc "Show the authenticated token identity"
    :fn whoami-command
    :restrict true
    :restrict-args true}
   {:cmds ["export"]
    :doc "Export a lossless EDN snapshot (requires admin access)"
    :fn export-command
    :restrict true
    :restrict-args true
    :spec {:out {:alias :o
                 :coerce :string
                 :desc "Write the snapshot and .sha256 sidecar instead of printing EDN"
                 :ref "<path>"}
           :force {:coerce :boolean
                   :desc "Overwrite existing regular files when using --out"}}}
   {:cmds ["config"]
    :doc "Show effective configuration"
    :fn config-show-command
    :restrict true
    :restrict-args true}
   {:cmds ["config" "show"]
    :doc "Show effective configuration"
    :fn config-show-command
    :restrict true
    :restrict-args true}
   {:cmds ["config" "init"]
    :doc "Create a commented config.edn template"
    :fn config-init-command
    :restrict true
    :restrict-args true
    :spec {:force {:coerce :boolean
                   :desc "Overwrite an existing config file"}}}])
