(ns quicksilver.cli.pipe
  "Headless-safe rg and fzf pipe integration for the CLI."
  (:require [babashka.process :as process]
            [clojure.string :as str]))

(defn- exception-message [exception]
  (or (ex-message exception)
      (str exception)))

(defn run-command
  "Run an external command with `stdin`, capturing output and never inheriting a TTY.

  Returns {:exit ... :out ... :err ...}, plus :spawn-error? when the executable
  could not be started."
  [argv stdin]
  (try
    (let [result @(process/process argv {:in (or stdin "")
                                         :out :string
                                         :err :string})]
      (select-keys result [:exit :out :err]))
    (catch Exception exception
      {:exit 127
       :out ""
       :err (exception-message exception)
       :spawn-error? true})))

(defn rg-command
  "Build the ripgrep argv for filtering a TSV log stream from stdin."
  [{:keys [pattern ignore-case fixed-strings]}]
  (cond-> ["rg" "--no-line-number" "--no-heading" "--color=never"]
    ignore-case (conj "--ignore-case")
    fixed-strings (conj "--fixed-strings")
    (some? pattern) (into ["--" pattern])))

(defn fzf-command
  "Build the fzf argv for interactive browsing of a TSV log stream."
  [{:keys [multi query]}]
  (cond-> ["fzf" "--delimiter=\t" "--with-nth=1..5"]
    multi (conj "--multi")
    (some? query) (into ["--query" query])))

(defn- row-id [row]
  (let [fields (str/split row #"\t")]
    (when (>= (count fields) 6)
      (nth fields 5))))

(defn tsv-ids
  "Extract the 6th TSV column (log id) from tool output."
  [output]
  (->> (str/split-lines (or output ""))
       (remove str/blank?)
       (keep row-id)
       vec))

(defn rehydrate
  "Restore original log entries in the order their ids appeared in tool output."
  [entries output]
  (let [by-id (into {}
                    (map (fn [entry]
                           [(str (:log/id entry)) entry]))
                    entries)]
    (into [] (keep by-id) (tsv-ids output))))

(defn- missing-binary? [result]
  (or (:spawn-error? result)
      (= 127 (:exit result))))

(defn grep-entries
  "Filter entries with rg. Returns a status map with matched entries."
  [{:keys [entries tsv pattern ignore-case fixed-strings runner]}]
  (let [result ((or runner run-command)
                (rg-command {:pattern pattern
                             :ignore-case ignore-case
                             :fixed-strings fixed-strings})
                (or tsv ""))]
    (cond
      (missing-binary? result)
      {:status :missing
       :entries []
       :error (:err result)}

      (zero? (:exit result))
      (let [selected (rehydrate entries (:out result))]
        {:status (if (seq selected) :matched :no-match)
         :entries selected})

      (= 1 (:exit result))
      {:status :no-match
       :entries []}

      :else
      {:status :error
       :entries []
       :exit (:exit result)
       :error (:err result)})))

(defn browse-entries
  "Let fzf choose entries. Empty TSV never launches fzf."
  [{:keys [entries tsv multi query runner]}]
  (if (str/blank? tsv)
    {:status :no-match
     :entries []}
    (let [result ((or runner run-command)
                  (fzf-command {:multi multi
                                :query query})
                  tsv)
          exit (:exit result)
          output (or (:out result) "")]
      (cond
        (missing-binary? result)
        {:status :missing
         :entries []
         :error (:err result)}

        (= 130 exit)
        {:status :cancelled
         :entries []}

        (zero? exit)
        (let [selected (rehydrate entries output)]
          {:status (if (seq selected) :selected :cancelled)
           :entries selected})

        (= 1 exit)
        {:status :cancelled
         :entries []}

        :else
        {:status :error
         :entries []
         :exit exit
         :error (:err result)}))))
