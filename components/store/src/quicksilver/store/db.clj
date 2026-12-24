(ns quicksilver.store.db
  (:require [clojure.string :as str]
            [datalevin.core :as d]
            [datalevin.interface :as di]
            [datalevin.lmdb :as lmdb]
            [datalevin.query.snapshot :as snapshot]
            [datalevin.storage :as storage]
            [quicksilver.entity.api :as entity]
            [quicksilver.log.api :as log]
            [quicksilver.store.schema :as schema])
  (:import [datalevin.storage Store]
           [java.time Instant]
           [java.util Date]))

(def default-zone-id "Asia/Seoul")

(defn- as-db [conn-or-db]
  (if (d/conn? conn-or-db) (d/db conn-or-db) conn-or-db))

(defn- instant->millis [value]
  (if (instance? Instant value)
    (Instant/.toEpochMilli value)
    (inst-ms value)))

(defn open-conn [dir]
  (d/get-conn (str dir) schema/datalevin-schema))

(defn close-conn [conn]
  (d/close conn)
  nil)

(defn tx-id [conn-or-db]
  (:max-tx (as-db conn-or-db)))

(defn- pull->log [pulled]
  (let [entry (dissoc pulled :db/id :log/mention-keys)]
    (if (contains? entry :log/tags)
      (update entry :log/tags set)
      entry)))

(defn- pull->day [pulled]
  (some-> pulled (dissoc :db/id)))

(defn- pull [db query & args]
  (apply d/q query db args))

(defn- raw-logs [conn-or-db]
  (mapv first
        (pull (as-db conn-or-db) '[:find (pull ?e [*]) :where [?e :log/id]])))

(defn all-logs [conn-or-db]
  (mapv pull->log (raw-logs conn-or-db)))

(defn all-days [conn-or-db]
  (->> (pull (as-db conn-or-db) '[:find (pull ?e [*]) :where [?e :day/key]])
       (map (comp pull->day first))
       (sort-by :day/key)
       vec))

(defn- snapshot-data [view read-tx-id]
  {:logs (all-logs view)
   :days (all-days view)
   :tx-id (read-tx-id)})

(defn read-snapshot [conn-or-db]
  (let [view (as-db conn-or-db)]
    (if (instance? Store (:store view))
      ;; In Datalevin 1.2, a DB value holds a live Store and a cached :max-tx.
      ;; Pin the native reader used by both queries and read the durable counter
      ;; through that same reader. Reuse the writer if already in a transaction.
      (let [kv (d/datalog-kv view)
            read-data #(snapshot-data view (fn [] (storage/transaction-max-tx kv)))]
        (if (lmdb/writing? kv)
          (read-data)
          (snapshot/with-reader kv nil read-data)))
      ;; Remote stores pin their view by using a server-side transaction.
      ;; An atom around a DB borrows it without taking ownership of the store.
      (d/with-transaction [tx (if (d/conn? conn-or-db) conn-or-db (atom view))]
        (let [tx-view (d/db tx)]
          (snapshot-data tx-view #(:max-tx (di/db-info (:store tx-view)))))))))

(defn- count-logs [db]
  (long (or (pull db '[:find (count ?e) . :where [?e :log/id]]) 0)))

(defn- count-days [db]
  (long (or (pull db '[:find (count ?e) . :where [?e :day/key]]) 0)))

(defn stats [conn-or-db]
  (let [db (as-db conn-or-db)]
    {:logs (count-logs db)
     :days (count-days db)
     :tx-id (:max-tx db)}))

(defn- invalid-input [message details]
  {:ok false
   :error {:code :qs/invalid-input
           :message message
           :details details}})

(defn- public-entry [entry]
  (dissoc entry :log/mention-keys))

(defn- index-entry [entry]
  (let [mentions (entity/extract-mentions (:log/body entry))]
    (cond-> (public-entry entry)
      (seq mentions) (assoc :log/mention-keys mentions))))

(defn normalize-entries [entries options]
  (loop [remaining (seq entries)
         index 0
         acc []]
    (if (seq remaining)
      (let [result (log/normalize-entry (first remaining) options)]
        (if (:ok result)
          (recur (next remaining) (inc index) (conj acc (index-entry (:data result))))
          (invalid-input "Invalid log entry"
                         {:index index
                          :entry-error (:error result)})))
      {:ok true :entries acc})))

(defn- select-new-logs! [tx entries]
  (let [seen (volatile! #{})]
    (reduce (fn [[to-insert skipped] entry]
              (let [id (:log/id entry)]
                (if (or (contains? @seen id)
                        (some? (d/entity (d/db tx) [:log/id id])))
                  [to-insert (inc skipped)]
                  (do
                    (vswap! seen conj id)
                    [(conj to-insert entry) skipped]))))
            [[] 0]
            entries)))

(defn- transact-new-logs! [tx entries]
  (when (seq entries)
    (d/transact! tx (vec (map-indexed (fn [index entry]
                                        (assoc entry :db/id (- (inc index))))
                                      entries)))))

(defn append-logs!
  ([conn entries] (append-logs! conn entries {}))
  ([conn entries options]
   (let [normalize-options (cond-> {:now (or (:now options) (Date.))}
                             (contains? options :zone-id) (assoc :zone-id (:zone-id options)))
         normalized (normalize-entries entries normalize-options)]
     (if-not (:ok normalized)
       normalized
       (let [[to-insert skipped]
             (if (seq (:entries normalized))
               (d/with-transaction [tx conn]
                 (let [[to-insert skipped] (select-new-logs! tx (:entries normalized))]
                   (transact-new-logs! tx to-insert)
                   [to-insert skipped]))
               [[] 0])]
         {:ok true
          :data {:inserted (count to-insert)
                 :skipped skipped
                 :entries (mapv public-entry to-insert)}
          :meta {:tx-id (tx-id conn)}})))))

(defn append-log!
  ([conn entry] (append-log! conn entry {}))
  ([conn entry options]
   (append-logs! conn [entry] options)))

(defn set-day-focus! [conn input]
  (if-not (map? input)
    (invalid-input "Invalid day input" {:input input})
    (let [now (or (:now input) (Date.))
          candidate (assoc input :now now)]
      (if-not (schema/valid-day-input? candidate)
        (invalid-input "Invalid day input" {:validation (schema/explain-day-input candidate)})
        (let [tz (:day/tz input)]
          (if (and tz (not (log/valid-zone-id? tz)))
            (invalid-input "Invalid IANA time zone" {:field :day/tz :value tz})
            (d/with-transaction [tx conn]
              (let [day-key (:day/key input)
                    focus (:day/focus input)
                    existing (some-> (first (pull (d/db tx)
                                                  '[:find (pull ?e [*]) :in $ ?key :where [?e :day/key ?key]]
                                                  day-key))
                                     first
                                     pull->day)
                    effective-tz (or tz (:day/tz existing) default-zone-id)
                    keep-focus? (and (string? focus) (not (str/blank? focus)))
                    day-map (cond-> {:day/key day-key
                                     :day/updated-at now
                                     :day/tz effective-tz}
                              keep-focus? (assoc :day/focus focus))
                    tx-data (cond-> [day-map]
                              (not keep-focus?) (conj [:db/retract [:day/key day-key] :day/focus]))]
                (d/transact! tx tx-data)
                {:ok true
                 :data (cond-> {:day/key day-key
                                :day/updated-at now
                                :day/tz effective-tz}
                         keep-focus? (assoc :day/focus focus))
                 :meta {:tx-id (:max-tx (d/db tx))}}))))))))

(defn get-day-view
  ([conn-or-db day] (get-day-view conn-or-db day {}))
  ([conn-or-db day {:keys [zone-id include-retroactive?]}]
   (when (and zone-id (not (log/valid-zone-id? zone-id)))
     (throw (ex-info "Invalid IANA time zone" {:type :qs/invalid-input :field :zone-id :value zone-id})))
   (let [db (as-db conn-or-db)
         day-entity (some-> (first (pull db '[:find (pull ?e [*]) :in $ ?day :where [?e :day/key ?day]] day))
                            first
                            pull->day)
         view-zone (or zone-id (:day/tz day-entity) default-zone-id)
         logs (all-logs db)
         matching (filter #(= day (:log/day %)) logs)
         entries (vec (log/sort-timeline (filter #(= :entry (:log/kind %)) matching)))
         checkpoints (vec (log/sort-timeline (filter #(= :checkpoint (:log/kind %)) matching)))
         retroactive (if include-retroactive?
                       (->> logs
                            (filter #(and (not= day (:log/day %))
                                          (= day (log/instant->day (:log/sys-at %) view-zone))))
                            (sort-by (fn [entry]
                                       [(inst-ms (:log/sys-at entry))
                                        (inst-ms (:log/at entry))
                                        (str (:log/id entry))]))
                            vec)
                       [])]
     {:day day
      :zone-id view-zone
      :focus (:day/focus day-entity)
      :day-entity day-entity
      :entries entries
      :checkpoints checkpoints
      :retroactive-recorded retroactive})))

(defn- matches-prop-filter? [prop-filter props]
  (cond
    (map? prop-filter)
    (every? (fn [[prop-key prop-value]]
              (and (contains? props prop-key) (= prop-value (get props prop-key))))
            prop-filter)

    (fn? prop-filter)
    (boolean (prop-filter props))

    :else
    false))

(defn query-logs
  ([conn-or-db] (query-logs conn-or-db {}))
  ([conn-or-db options]
   (let [options (or options {})]
     (when-not (schema/valid-query-options? options)
       (throw (ex-info "Invalid query options"
                       {:type :qs/invalid-input
                        :details (schema/explain-query-options options)})))
     (let [db (as-db conn-or-db)
           axis (or (:axis options) :valid)
           timestamp-key (if (= axis :recorded) :log/sys-at :log/at)
           from (:from options)
           to (:to options)
           tags (:tags options)
           text (:text options)
           prop-filter (:prop-filter options)
           limit (:limit options)
           text-ids (when text
                      (into #{} (map first) (d/fulltext-datoms db text)))
           raw-entries (mapv first (pull db '[:find (pull ?e [*]) :where [?e :log/id]]))
           filtered (filter (fn [entry]
                              (let [instant (get entry timestamp-key)]
                                (and (or (nil? from)
                                         (>= (instant->millis instant) (instant->millis from)))
                                     (or (nil? to)
                                         (<= (instant->millis instant) (instant->millis to)))
                                     (or (nil? tags)
                                         (every? #(contains? (set (:log/tags entry)) %) tags))
                                     (or (nil? text)
                                         (contains? text-ids (:db/id entry)))
                                     (or (nil? prop-filter)
                                         (matches-prop-filter? prop-filter (or (:log/props entry) {}))))))
                            raw-entries)
           entries (mapv pull->log filtered)
           sorted (if (= axis :recorded)
                    (vec (sort-by (fn [entry]
                                    [(inst-ms (:log/sys-at entry))
                                     (inst-ms (:log/at entry))
                                     (str (:log/id entry))])
                                  entries))
                    (log/sort-timeline entries))]
       (if limit
         (vec (take limit sorted))
         sorted)))))

(defn inspect-props [conn-or-db]
  (log/summarize-prop-keys (all-logs conn-or-db)))

(defn restore-dump! [conn logs days]
  (d/with-transaction [tx conn]
    (let [logs (mapv index-entry logs)
          [to-insert skipped] (select-new-logs! tx logs)]
      (transact-new-logs! tx to-insert)
      (doseq [day days]
        (let [day-key (:day/key day)
              focus (:day/focus day)
              keep-focus? (and (string? focus) (not (str/blank? focus)))
              day-map (cond-> {:day/key day-key
                               :day/updated-at (:day/updated-at day)
                               :day/tz (:day/tz day)}
                        keep-focus? (assoc :day/focus focus)
                        (contains? day :day/props) (assoc :day/props (:day/props day)))]
          (d/transact! tx (cond-> [day-map]
                            (not keep-focus?) (conj [:db/retract [:day/key day-key] :day/focus])))))
      {:logs {:inserted (count to-insert) :skipped skipped}
       :days {:restored (count days)}
       :tx-id (:max-tx (d/db tx))})))

(defn- mention-changes [entry]
  (let [existing (set (:log/mention-keys entry))
        desired (set (entity/extract-mentions (:log/body entry)))]
    (when (not= existing desired)
      {:log/id (:log/id entry)
       :retract (sort (remove desired existing))
       :add (sort (remove existing desired))})))

(defn- mention-change-data [{:log/keys [id] :keys [retract add]}]
  (concat
   (map (fn [mention-key] [:db/retract [:log/id id] :log/mention-keys mention-key]) retract)
   (map (fn [mention-key] [:db/add [:log/id id] :log/mention-keys mention-key]) add)))

(defn rebuild-mentions!
  "Recompute derived mention keys for all logs, writing only changed records."
  [conn-or-db]
  (let [plan (fn [view]
               (let [logs (raw-logs view)]
                 {:scanned (count logs)
                  :changes (vec (keep mention-changes logs))}))]
    ;; A database value borrows its store for the transaction, matching reads.
    (d/with-transaction [tx (if (d/conn? conn-or-db) conn-or-db (atom conn-or-db))]
      (let [{:keys [scanned changes]} (plan tx)]
        (when (seq changes)
          (d/transact! tx (vec (mapcat mention-change-data changes))))
        {:scanned scanned :updated (count changes)}))))
