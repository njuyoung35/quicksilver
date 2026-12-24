(ns quicksilver.store.evt
  "Datalevin persistence for the nonhuman Aux event ledger."
  (:require [clojure.string :as str]
            [datalevin.core :as d]
            [malli.core :as m]
            [malli.error :as me]
            [quicksilver.evt.api :as evt]
            [quicksilver.proto.api :as proto]
            [quicksilver.store.entity :as entity])
  (:import [java.util Date]))

(defn- as-db [conn-or-db]
  (if (d/conn? conn-or-db) (d/db conn-or-db) conn-or-db))

(defn- event-record [pulled]
  (when pulled
    (let [event (dissoc pulled :db/id)]
      (if (contains? event :evt/refs)
        (let [refs (set (:evt/refs event))]
          (if (seq refs)
            (assoc event :evt/refs refs)
            (dissoc event :evt/refs)))
        event))))

(defn all-events [conn-or-db]
  (mapv event-record
        (d/q '[:find [(pull ?e [*]) ...] :where [?e :evt/id]] (as-db conn-or-db))))

(defn get-evt
  "Return one event or nil without exposing Datalevin's entity id."
  [conn-or-db id]
  (let [view (as-db conn-or-db)]
    (when-let [eid (d/entid view [:evt/id id])]
      (event-record (d/pull view '[*] eid)))))

(defn evt-tx-id [tx]
  (:max-tx (d/db tx)))

(defn- invalid-input [message details]
  (proto/err :qs/invalid-input message details))

(def ^:private evt-validator (m/validator evt/evt))
(def ^:private evt-explainer (m/explainer evt/evt))

(defn- normalize-one [input options]
  ;; Archives contain verified Evt records; preserve their original sys-at.
  (if (and (map? input) (contains? input :evt/sys-at))
    (if (evt-validator input)
      (proto/ok input)
      (invalid-input "Invalid event" {:validation (me/humanize (evt-explainer input))}))
    (evt/normalize-evt input (select-keys options [:now :new-id]))))

(defn normalize-events [entries options]
  (loop [remaining (seq entries), index 0, events []]
    (if-let [entry (first remaining)]
      (let [normalized (normalize-one entry options)]
        (if (:ok normalized)
          (recur (next remaining) (inc index) (conj events (:data normalized)))
          (invalid-input "Invalid event entry"
                         {:index index :entry-error (:error normalized)})))
      {:ok true :events events})))

(defn- select-new-events! [tx events]
  (let [seen (volatile! #{})]
    (reduce (fn [[to-insert skipped] event]
              (let [id (:evt/id event)]
                (if (or (contains? @seen id)
                        (some? (d/entid (d/db tx) [:evt/id id])))
                  [to-insert (inc skipped)]
                  (do
                    (vswap! seen conj id)
                    [(conj to-insert event) skipped]))))
            [[] 0]
            events)))

(defn- transact-new-events! [tx events]
  (when (seq events)
    (d/transact! tx (vec (map-indexed (fn [index event]
                                        (assoc event :db/id (- (inc index))))
                                      events)))))

(defn append-evts-in-tx!
  "Append already-normalized payloads inside an existing transaction.

  This is used by Janitor auditing and archive restoration, where the event
  write must share the caller's transaction."
  [tx entries options]
  (let [normalized (normalize-events entries options)]
    (if-not (:ok normalized)
      normalized
      (let [[to-insert skipped] (select-new-events! tx (:events normalized))]
        (transact-new-events! tx to-insert)
        {:ok true
         :data {:inserted (count to-insert)
                :skipped skipped
                :events (mapv event-record to-insert)}
         :meta {:tx-id (evt-tx-id tx)}}))))

(defn append-evts!
  ([conn entries] (append-evts! conn entries {}))
  ([conn entries options]
   (let [options (assoc options :now (or (:now options) (Date.)))]
     (if (seq entries)
       (d/with-transaction [tx conn]
         (append-evts-in-tx! tx entries options))
       {:ok true
        :data {:inserted 0 :skipped 0 :events []}
        :meta {:tx-id (:max-tx (as-db conn))}}))))

(defn append-evt!
  ([conn entry] (append-evt! conn entry {}))
  ([conn entry options]
   (append-evts! conn [entry] options)))

(defn- kind-ns-name [value]
  (cond
    (keyword? value) (name value)
    (string? value) (str/replace value #"^:" "")
    :else value))

(defn- event-kind-ns [kind]
  (or (namespace kind) ""))

(defn- matches-evt? [event {:keys [kind kind-ns source run pinned? from to] ref-id :ref}]
  (let [at-ms (inst-ms (:evt/at event))]
    (and (or (nil? kind) (= kind (:evt/kind event)))
         (or (nil? kind-ns) (= (kind-ns-name kind-ns) (event-kind-ns (:evt/kind event))))
         (or (nil? source) (= source (:evt/source event)))
         (or (nil? ref-id) (contains? (set (:evt/refs event)) ref-id))
         (or (nil? run) (= run (:evt/run event)))
         (or (nil? pinned?) (= (true? (:evt/pinned? event)) pinned?))
         (or (nil? from) (<= (inst-ms from) at-ms))
         (or (nil? to) (<= at-ms (inst-ms to))))))

(defn query-evts
  ([conn-or-db] (query-evts conn-or-db {}))
  ([conn-or-db options]
   (let [matching (filterv #(matches-evt? % options) (all-events conn-or-db))
         sorted (evt/sort-events matching)]
     (if (:limit options)
       (vec (take (:limit options) sorted))
       sorted))))

(defn set-evt-pinned! [conn id pinned?]
  (d/with-transaction [tx conn]
    (if-let [event (get-evt tx id)]
      (if (= (true? (:evt/pinned? event)) pinned?)
        (proto/ok event {:tx-id (evt-tx-id tx)})
        (do
          (d/transact! tx [{:db/id [:evt/id id] :evt/pinned? pinned?}])
          (proto/ok (assoc event :evt/pinned? pinned?) {:tx-id (evt-tx-id tx)})))
      (proto/err :qs/not-found "Event not found" {:evt/id id}))))

(def ^:private uuid-pattern
  #"(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

(defn- parse-uuid-string [value]
  (try
    (parse-uuid value)
    (catch Exception _ nil)))

(defn- uuids-in-string [value]
  (if (uuid? value)
    #{value}
    (if (string? value)
      (into #{} (keep parse-uuid-string) (re-seq uuid-pattern value))
      #{})))

(defn- uuids-in-value [value]
  (cond
    (uuid? value) #{value}
    (string? value) (uuids-in-string value)
    (map? value) (reduce-kv (fn [acc k v]
                              (into (into acc (uuids-in-value k)) (uuids-in-value v)))
                            #{}
                            value)
    (or (set? value) (sequential? value))
    (reduce (fn [acc item] (into acc (uuids-in-value item))) #{} value)
    :else #{}))

(defn primary-reference-ids
  "Collect UUIDs referenced by Primary log bodies/props, anchor/day/TTT props."
  [view]
  (let [logs (d/q '[:find [(pull ?e [:log/body :log/props]) ...]
                    :where [?e :log/id]]
                  view)
        anchors (d/q '[:find [(pull ?e [:anchor/props :ttt/props]) ...]
                       :where [?e :anchor/id]]
                     view)
        days (d/q '[:find [(pull ?e [:day/props]) ...]
                    :where [?e :day/key]]
                  view)]
    (into #{}
          (mapcat (fn [row]
                    (reduce-kv (fn [ids k value]
                                 (into ids
                                       (if (= k :log/body)
                                         (uuids-in-string value)
                                         (uuids-in-value value))))
                               #{}
                               row)))
          (concat logs anchors days))))

(defn- gc-plan-in-view [view options]
  (let [now (or (:now options) (Date.))
        policy (or (:policy options) evt/default-policy)
        allow? (true? (:allow-purge-archived? options))
        events (all-events view)
        probe (evt/plan-evt-gc events {:now now
                                       :policy policy
                                       :protected-ids #{}
                                       :allow-purge-archived? true})
        expired-ids (set (:delete-ids probe))
        protected (if (seq expired-ids)
                    (into #{}
                          (filter expired-ids)
                          (primary-reference-ids view))
                    #{})]
    (evt/plan-evt-gc events {:now now
                             :policy policy
                             :protected-ids protected
                             :allow-purge-archived? allow?})))

(defn run-evt-gc!
  "Plan or apply Aux event expiration. Preview and archive protection are
  fail-safe defaults; only explicit :dry-run? false and archive purge permission
  can remove records."
  ([conn] (run-evt-gc! conn {}))
  ([conn options]
   (let [now (or (:now options) (Date.))
         options (assoc options :now now)]
     (if (false? (:dry-run? options))
       (d/with-transaction [tx conn]
         (let [view (d/db tx)
               plan (gc-plan-in-view view options)
               eids (vec (keep #(d/entid view [:evt/id %]) (:delete-ids plan)))]
           (when (seq eids)
             (d/transact! tx (mapv (fn [eid] [:db/retractEntity eid]) eids)))
           (assoc plan :mode :apply :deleted (count eids))))
       (entity/with-read-view
         conn
         (fn [view]
           (assoc (gc-plan-in-view (as-db view) options)
                  :mode :dry-run
                  :deleted 0)))))))
