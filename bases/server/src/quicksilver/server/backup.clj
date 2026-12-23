(ns quicksilver.server.backup
  "Local, offline backup verification and restore commands."
  (:require [clojure.string :as str]
            [quicksilver.store.api :as store]))

(def ^:private usage
  (str "Usage: drill <snapshot.edn> [--require-checksum]\n"
       "       restore <snapshot.edn> <target-dir> [--require-checksum]"))

(defn- parse-options [args]
  (loop [[arg & more] args, paths [], require-checksum? false]
    (cond
      (nil? arg) {:paths paths :require-checksum? require-checksum?}
      (= "--" arg) {:paths (into paths more) :require-checksum? require-checksum?}
      (and (= "--require-checksum" arg) (not require-checksum?)) (recur more paths true)
      (str/starts-with? arg "-") nil
      :else (recur more (conj paths arg) require-checksum?))))

(defn- report-result [summary result]
  (if (:ok result)
    (let [{:keys [logs days sha256]} (:data result)]
      (println (format "%s: logs=%d days=%d sha256=%s" summary logs days sha256))
      0)
    (do
      (binding [*out* *err*]
        (println (str "Error: " (get-in result [:error :message]))))
      1)))

(defn run
  "Run the backup utility, returning 0 on success, 1 on failure, or 2 for usage errors."
  [[command & args]]
  (let [{:keys [paths require-checksum?]} (parse-options args)
        [snapshot target] paths
        options {:require-checksum? require-checksum?}]
    (if-not (and (= (count paths) (case command "drill" 1 "restore" 2 nil))
                 (not-any? str/blank? paths))
      (do (binding [*out* *err*] (println usage)) 2)
      (try
        (case command
          "drill" (report-result "Backup drill OK" (store/drill-backup-edn! snapshot options))
          "restore" (report-result "Restore OK" (store/restore-edn-to-empty-dir! snapshot target options)))
        (catch Exception exception
          (binding [*out* *err*]
            (println (str "Error: " (or (ex-message exception) "Backup operation failed"))))
          1)))))

(defn -main [& args]
  (let [code (run args)]
    (flush)
    (binding [*out* *err*] (flush))
    (System/exit code)))
