(ns quicksilver.cli.main
  "Babashka command-line client for the Quicksilver HTTP/EDN API."
  (:require [babashka.cli :as cli]
            [quicksilver.cli.cmd.anchor :as anchor]
            [quicksilver.cli.cmd.evt :as evt]
            [quicksilver.cli.cmd.log :as log]
            [quicksilver.cli.cmd.sys :as sys]
            [quicksilver.cli.cmd.ttt :as ttt]
            [quicksilver.cli.opts :as opts]))

(def ^:dynamic *request-fn*
  "Request function used by command handlers. Bound in tests."
  opts/*request-fn*)

(def ^:dynamic *env*
  "Environment map used for configuration and credentials. Bound in tests."
  opts/*env*)

(def ^:dynamic *process-runner*
  "External process runner for grep/browse. Bound in tests."
  log/*process-runner*)

(defn parse-tags
  "Parse repeated and/or comma-separated tag option values into keywords."
  [values]
  (opts/parse-tags values))

(defn parse-props
  "Parse a --props EDN map."
  [value]
  (opts/parse-props value))

(defn parse-at
  "Parse a CLI time value into a java.time.Instant.

  Accepts ISO-8601 instants and offsets, YYYY-MM-DDTHH:MM in `zone-id`,
  YYYY-MM-DD at local midnight, and HH:MM relative to the local date of `now`."
  ([value zone-id]
   (opts/parse-at value zone-id))
  ([value zone-id now]
   (opts/parse-at value zone-id now)))

(def ^:private help-command
  {:cmds []
   :doc "Quicksilver command-line client"
   :epilog ["Examples:"
            "  qs health"
            "  qs whoami"
            "  qs export -o backup.edn"
            "  qs add \"first log\" -t qs,m2"
            "  qs sync --status"
            "  qs config init"
            "  qs grep \"부분일치\""
            "  qs browse --format edn"
            "  qs evt ls --format edn"]})

(def ^:private command-order
  ;; Keep the original top-level order in help, including interleaved modules.
  (zipmap ["health" "whoami" "stats" "export" "sync" "add" "checkpoint" "focus"
           "today" "day" "logs" "props" "config" "grep" "browse" "anchor" "ref"
           "horizon" "ttt" "evt"]
          (range)))

(def ^:private command-table
  (into [help-command]
        (sort-by #(get command-order (first (:cmds %)) (count command-order))
                 (concat sys/commands log/commands anchor/commands ttt/commands evt/commands))))

(def ^:private dispatch-options
  {:prog "qs"
   :help true
   :spec opts/common-options
   :inherit true
   :error-fn opts/dispatch-error})

(defn run
  "Run the CLI with arguments and return the process exit code."
  [args]
  (binding [opts/*request-fn* *request-fn*
            opts/*env* *env*
            log/*process-runner* *process-runner*]
    (try
      (or (cli/dispatch command-table (vec (or args [])) dispatch-options)
          0)
      (catch Exception exception
        (opts/report-exception exception)))))

(defn -main [& args]
  (let [exit-code (run args)]
    (flush)
    (binding [*out* *err*]
      (flush))
    (System/exit exit-code)))
