(ns quicksilver.store.export
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [quicksilver.log.api :as log]
            [quicksilver.store.db :as db]
            [quicksilver.store.schema :as schema])
  (:import [java.util Date]))

(defn- invalid-input [message details]
  {:ok false
   :error {:code :qs/invalid-input
           :message message
           :details details}})

(defn- add-focus-section [day markdown focus]
  (if (str/blank? focus)
    markdown
    (let [heading (str "# " day)
          body (if (str/starts-with? markdown (str heading "\n"))
                 (str/triml (subs markdown (inc (count heading))))
                 markdown)]
      (str heading "\n\n## Focus\n" focus "\n"
           (when-not (str/blank? body) (str "\n" body))))))

(defn export-day->md!
  ([conn-or-db day out-path] (export-day->md! conn-or-db day out-path {}))
  ([conn-or-db day out-path {:keys [zone-id]}]
   (let [view (db/get-day-view conn-or-db day (when zone-id {:zone-id zone-id}))
         entries (into (:entries view) (:checkpoints view))
         markdown (log/format-day->md day entries {:zone-id (:zone-id view)})
         content (add-focus-section day markdown (:focus view))]
     (spit (str out-path) content :encoding "UTF-8")
     {:ok true
      :data {:path (str out-path) :day day}
      :meta {:tx-id (db/tx-id conn-or-db)}})))

(defn export-all->edn! [conn-or-db out-path]
  (let [logs (vec (log/sort-timeline (db/all-logs conn-or-db)))
        days (vec (db/all-days conn-or-db))
        dump {:version 1
              :exported-at (Date.)
              :logs logs
              :days days}]
    (spit (str out-path) (str (pr-str dump) "\n") :encoding "UTF-8")
    {:ok true
     :data {:path (str out-path) :logs (count logs) :days (count days)}
     :meta {:tx-id (db/tx-id conn-or-db)}}))

(defn import-edn! [conn in-path]
  (let [read-result (try
                      {:ok true
                       :dump (edn/read-string (slurp (str in-path) :encoding "UTF-8"))}
                      (catch Exception e
                        {:ok false :message (ex-message e)}))]
    (if-not (:ok read-result)
      (invalid-input "Unable to read EDN backup"
                     {:path (str in-path) :error (:message read-result)})
      (let [dump (:dump read-result)]
        (if-not (schema/valid-log-dump? dump)
          (invalid-input "Invalid EDN backup"
                         {:validation (schema/explain-log-dump dump)})
          (let [normalized (db/normalize-entries (:logs dump) {:preserve-sys-at? true})]
            (if-not (:ok normalized)
              normalized
              (let [{:keys [logs days tx-id]} (db/restore-dump! conn (:entries normalized) (:days dump))]
                {:ok true
                 :data {:logs logs :days days}
                 :meta {:tx-id tx-id}}))))))))
