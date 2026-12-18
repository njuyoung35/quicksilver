(require '[babashka.fs :as fs]
         '[babashka.process :as process]
         '[clojure.string :as str])

(def checks
  [["git" "--version"]
   ["mise" "--version"]
   ["java" "--version"]
   ["clojure" "-Sdescribe"]
   ["bb" "--version"]
   ["clj-kondo" "--version"]
   ["clojure-lsp" "--version"]
   ["node" "--version"]
   ["actionlint" "-version"]
   ["clojure" "-M:poly" "check"]
   ["actionlint" ".github/workflows/ci.yml"]])

(defn check-command [[program & args :as command]]
  (let [label (str/join " " command)]
    (if-let [bin (fs/which program)]
      (let [path (str (fs/absolutize bin))]
        (try
          (let [{:keys [exit out err]} @(process/process (into [path] args)
                                                         {:out :string :err :string})
                output (str/trim (if (zero? exit)
                                   (str out "\n" err)
                                   (str err "\n" out)))
                version (when (and (zero? exit) (= command ["clojure" "-Sdescribe"]))
                          (second (re-find #":version\s+\"([^\"]+)\"" out)))]
            {:label label :path path :exit exit :output (or version output)})
          (catch Exception e
            {:label label :path path :output (.getMessage e)})))
      {:label label :output "not found on PATH"})))

(defn passed? [{:keys [exit]}]
  (= 0 exit))

(defn cell [value]
  (-> (str value)
      (str/replace #"\u001b\[[0-9;]*m" "")
      (str/replace "|" "\\|")))

(let [results (mapv check-command checks)
      failures (remove passed? results)]
  (println "| Command | Status | Exit | Executable | Output |")
  (println "| --- | --- | --- | --- | --- |")
  (doseq [{:keys [label exit path output] :as result} results]
    (printf "| %s | %s | %s | %s | %s |%n"
            label (if (passed? result) "OK" "FAIL")
            (or exit "-") (cell (or path "-"))
            (cell (or (first (str/split-lines (str output))) "-"))))
  (flush)
  (when (seq failures)
    (binding [*out* *err*]
      (doseq [{:keys [label output]} failures
              :when (str/includes? (str output) "\n")]
        (println (str "\n" label ":\n" output)))
      (println "Recovery: mise trust && mise install")
      (flush))
    (System/exit 1)))
