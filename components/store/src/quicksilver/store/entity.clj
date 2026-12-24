(ns quicksilver.store.entity
  "Datalevin persistence for anchors and their designation histories."
  (:require [clojure.string :as str]
            [datalevin.core :as d]
            [datalevin.lmdb :as lmdb]
            [datalevin.query.snapshot :as snapshot]
            [quicksilver.entity.api :as entity]
            [quicksilver.proto.api :as proto])
  (:import [datalevin.storage Store]
           [java.util Date]))

(defn- as-db [conn-or-db]
  (if (d/conn? conn-or-db) (d/db conn-or-db) conn-or-db))

(defn with-read-view [conn-or-db f]
  (let [view (as-db conn-or-db)]
    (if (instance? Store (:store view))
      (let [kv (d/datalog-kv view)]
        ;; Reuse the enclosing writer or native reader, including when f calls
        ;; db/read-snapshot for the logs, days and durable transaction counter.
        (if (lmdb/writing? kv)
          (f view)
          (snapshot/with-reader kv nil #(f view))))
      (d/with-transaction [tx (if (d/conn? conn-or-db) conn-or-db (atom view))]
        (f tx)))))

(defn- domain-record [pulled]
  (some-> pulled (dissoc :db/id :desig/unique-key)))

(defn- order-anchors [anchors]
  (vec (sort-by (juxt (comp inst-ms :anchor/created-at) (comp str :anchor/id)) anchors)))

(defn- order-desigs [desigs]
  (vec (sort-by (juxt (comp inst-ms :desig/valid-from) (comp str :desig/id)) desigs)))

(defn list-anchors [conn-or-db]
  (->> (d/q '[:find [(pull ?e [*]) ...] :where [?e :anchor/id]] (as-db conn-or-db))
       (map domain-record)
       order-anchors))

(defn all-desigs [conn-or-db]
  (->> (d/q '[:find [(pull ?e [*]) ...] :where [?e :desig/id]] (as-db conn-or-db))
       (map domain-record)
       order-desigs))

(defn get-anchor [conn-or-db id]
  (domain-record (d/q '[:find (pull ?e [*]) . :in $ ?id :where [?e :anchor/id ?id]]
                      (as-db conn-or-db) id)))

(defn- get-desig [view id]
  (domain-record (d/q '[:find (pull ?e [*]) . :in $ ?id :where [?e :desig/id ?id]] view id)))

(defn- target-desigs [view id]
  (mapv domain-record
        (d/q '[:find [(pull ?e [*]) ...] :in $ ?id :where [?e :desig/target ?id]] view id)))

(defn- absorbed-ids [view canonical-id]
  (loop [queue (list canonical-id), visited #{}]
    (if-let [id (first queue)]
      (if (contains? visited id)
        (recur (next queue) visited)
        (let [sources (d/q '[:find [?source ...] :in $ ?target
                             :where [?e :anchor/merged-into ?target]
                             [?e :anchor/status :merged]
                             [?e :anchor/id ?source]]
                           view id)]
          (recur (into (next queue) sources) (conj visited id))))
      (disj visited canonical-id))))

(defn get-anchor-with-desigs [conn-or-db id]
  (with-read-view conn-or-db
    (fn [reader]
      (let [view (as-db reader)]
        (when-let [anchor (get-anchor view id)]
          {:anchor anchor
           :desigs (order-desigs (target-desigs view id))
           :absorbed-desigs (order-desigs (mapcat #(target-desigs view %) (absorbed-ids view id)))})))))

(defn resolve-sign [conn-or-db sign]
  (with-read-view conn-or-db
    (fn [reader]
      (let [view (as-db reader)]
        (entity/resolve-sign #(get-anchor view %)
                             (fn [scheme norm]
                               (mapv domain-record
                                     (d/q '[:find [(pull ?e [*]) ...] :in $ ?scheme ?norm
                                            :where [?e :desig/scheme ?scheme] [?e :desig/norm ?norm]]
                                          view scheme norm)))
                             sign)))))

(defn- write-time [options]
  (if-let [now (:now options)] (proto/->date now) (Date.)))

(defn- written [tx record]
  (proto/ok record {:tx-id (:max-tx (d/db tx))}))

(defn- not-found [kind id]
  (proto/err :qs/not-found (str (name kind) " does not exist") {:kind kind :id id}))

(defn- conflicting-id [kind id]
  (proto/err :qs/conflict (str (name kind) " id already exists or is repeated") {:kind kind :id id}))

(defn- duplicate-sign [reservation]
  (proto/err :qs/conflict "Designation already reserved"
             {:scheme (keyword (first (str/split reservation #":" 2)))}))

(defn- active? [desig]
  (nil? (:desig/retired-at desig)))

(defn- first-repeat [values]
  (loop [remaining (seq values), seen #{}]
    (when-let [value (first remaining)]
      (if (contains? seen value)
        value
        (recur (next remaining) (conj seen value))))))

(defn- reserved-key? [view reservation]
  (some? (d/q '[:find ?e . :in $ ?key :where [?e :desig/unique-key ?key]] view reservation)))

(defn- guard-new-desigs [view desigs]
  (let [ids (map :desig/id desigs)
        unique-keys (keep entity/unique-key desigs)]
    (or (when-let [id (or (first-repeat ids) (some #(when (get-desig view %) %) ids))]
          (conflicting-id :desig id))
        (when-let [reservation (or (first-repeat unique-keys)
                                   (some #(when (reserved-key? view %) %) unique-keys))]
          (duplicate-sign reservation)))))

(defn- insert-data [anchors desigs]
  ;; Explicit distinct tempids; UUID links are values, not Datalevin refs.
  (->> (concat anchors (map (fn [desig]
                              (if-let [reservation (entity/unique-key desig)]
                                (assoc desig :desig/unique-key reservation)
                                desig))
                            desigs))
       (map-indexed (fn [index record] (assoc record :db/id (- (inc index)))))
       vec))

(defn- normalize-initial-desig [input id now]
  (cond
    (not (map? input)) (entity/normalize-desig input now)
    (and (contains? input :desig/target) (not= id (:desig/target input)))
    (proto/err :qs/invalid-input "Initial designation must target the new anchor"
               {:field :desig/target})
    :else (entity/normalize-desig (assoc input :desig/target id) now)))

(defn- initial-primaries [desigs]
  ;; The last candidate marked primary wins within each scheme, just as with
  ;; sequential adds, without publishing intermediate states.
  (let [winners (into {} (comp (filter :desig/primary?) (map (juxt :desig/scheme :desig/id))) desigs)]
    (mapv (fn [{:desig/keys [id scheme] :as desig}]
            (assoc desig :desig/primary? (= id (get winners scheme))))
          desigs)))

(defn- normalize-initial-desigs [id inputs now]
  (loop [index 0, inputs (seq inputs), schemes #{}, desigs []]
    (if (seq inputs)
      (let [input (first inputs)
            {:keys [ok data error]} (normalize-initial-desig input id now)]
        (if ok
          (let [scheme (:desig/scheme data)
                auto-primary? (and (not (contains? input :desig/primary?))
                                   (not (contains? schemes scheme)))]
            (recur (inc index) (next inputs) (conj schemes scheme)
                   (conj desigs (cond-> data auto-primary? (assoc :desig/primary? true)))))
          (proto/err :qs/invalid-input "Invalid initial designation" {:index index :desig-error error})))
      (proto/ok (initial-primaries desigs)))))

(defn create-anchor! [conn input options]
  (let [now (write-time options)
        anchor-result (entity/normalize-anchor (if (map? input) (dissoc input :desigs) input) now)
        inputs (get input :desigs [])]
    (cond
      (not (:ok anchor-result)) anchor-result
      (not (vector? inputs)) (proto/err :qs/invalid-input "Initial designations must be a vector" {:field :desigs})
      :else
      (let [{id :anchor/id :as anchor} (:data anchor-result)
            desig-result (normalize-initial-desigs id inputs now)]
        (if-not (:ok desig-result)
          desig-result
          (d/with-transaction [tx conn]
            (let [view (d/db tx)
                  desigs (:data desig-result)]
              (or (when (get-anchor view id) (conflicting-id :anchor id))
                  (guard-new-desigs view desigs)
                  (do (d/transact! tx (insert-data [anchor] desigs))
                      (written tx anchor))))))))))

(defn- demotions [view target scheme keep-id]
  (into []
        (comp (filter #(and (active? %) (:desig/primary? %)
                            (= scheme (:desig/scheme %)) (not= keep-id (:desig/id %))))
              (map (fn [{:desig/keys [id]}] [:db/add [:desig/id id] :desig/primary? false])))
        (target-desigs view target)))

(defn add-desig! [conn input options]
  (let [normalized (entity/normalize-desig input (write-time options))]
    (if-not (:ok normalized)
      normalized
      (let [{:desig/keys [id target scheme primary?] :as desig} (:data normalized)]
        (d/with-transaction [tx conn]
          (let [view (d/db tx)
                anchor (get-anchor view target)]
            (cond
              (nil? anchor) (not-found :anchor target)
              (= :merged (:anchor/status anchor))
              (proto/err :qs/conflict "Cannot designate a merged anchor" {:anchor/id target})
              :else
              (or (guard-new-desigs view [desig])
                  (let [changes (if primary? (demotions view target scheme id) [])]
                    (d/transact! tx (into changes (insert-data [] [desig])))
                    (written tx desig))))))))))

(defn- retired [desig now]
  (assoc desig :desig/retired-at now :desig/primary? false))

(defn- retire-data [{:desig/keys [id scheme]} now]
  (let [lookup [:desig/id id]]
    (cond-> [[:db/add lookup :desig/retired-at now]
             [:db/add lookup :desig/primary? false]]
      (contains? #{:handle :uri} scheme) (conj [:db/retract lookup :desig/unique-key]))))

(defn retire-desig! [conn id options]
  (d/with-transaction [tx conn]
    (if-let [desig (get-desig (d/db tx) id)]
      (if (active? desig)
        (let [now (write-time options)]
          (d/transact! tx (retire-data desig now))
          (written tx (retired desig now)))
        (written tx desig))
      (not-found :desig id))))

(defn set-primary-desig! [conn id]
  (d/with-transaction [tx conn]
    (let [view (d/db tx)]
      (if-let [{:desig/keys [target scheme primary?] :as desig} (get-desig view id)]
        (cond
          (not (active? desig)) (proto/err :qs/conflict "A retired designation cannot be primary" {:desig/id id})
          primary? (written tx desig)
          :else (do (d/transact! tx (conj (demotions view target scheme id)
                                          [:db/add [:desig/id id] :desig/primary? true]))
                    (written tx (assoc desig :desig/primary? true))))
        (not-found :desig id)))))

(defn- transition [anchor status now]
  (assoc anchor :anchor/status status :anchor/updated-at now))

(defn- anchor-status-data [{:anchor/keys [id status updated-at]}]
  {:db/id [:anchor/id id] :anchor/status status :anchor/updated-at updated-at})

(defn change-archive-status! [conn id status options]
  (d/with-transaction [tx conn]
    (if-let [anchor (get-anchor (d/db tx) id)]
      (case (:anchor/status anchor)
        :merged (proto/err :qs/conflict "Cannot archive or unarchive a merged anchor" {:anchor/id id})
        (if (= status (:anchor/status anchor))
          (written tx anchor)
          (let [updated (transition anchor status (write-time options))]
            (d/transact! tx [(anchor-status-data updated)])
            (written tx updated))))
      (not-found :anchor id))))

(defn merge-anchor! [conn source-id target-id options]
  (if (= source-id target-id)
    (proto/err :qs/conflict "An anchor cannot merge into itself" {:anchor/id source-id})
    (d/with-transaction [tx conn]
      (let [view (d/db tx)
            source (get-anchor view source-id)
            target (get-anchor view target-id)]
        (cond
          (nil? source) (not-found :anchor source-id)
          (nil? target) (not-found :anchor target-id)
          (not= :active (:anchor/status source) (:anchor/status target))
          (proto/err :qs/conflict "Both merge endpoints must be active"
                     {:source source-id :target target-id
                      :source-status (:anchor/status source) :target-status (:anchor/status target)})
          :else
          (let [now (write-time options)
                merged (assoc (transition source :merged now) :anchor/merged-into target-id)
                change (assoc (anchor-status-data merged) :anchor/merged-into target-id)
                retirements (mapcat #(retire-data % now) (filter active? (target-desigs view source-id)))]
            ;; Only the source and its live names are written; do not transfer
            ;; ownership, update the target, or rewrite already-retired names.
            (d/transact! tx (into [change] retirements))
            (written tx merged)))))))

(defn- changed-id [existing key-fn incoming]
  (some (fn [fact]
          (let [id (key-fn fact)]
            (when-let [saved (get existing id)]
              (when (not= saved fact) id))))
        incoming))

(defn- walk-merge-path [by-id checked start]
  (loop [id start, path #{}]
    (cond
      (or (nil? id) (contains? checked id)) {:checked (into checked path)}
      (contains? path id) {:cycle id}
      :else (recur (:anchor/merged-into (get by-id id)) (conj path id)))))

(defn- merge-cycle [by-id]
  (:cycle (reduce (fn [{:keys [checked]} id]
                    (let [result (walk-merge-path by-id checked id)]
                      (if (:cycle result) (reduced result) result)))
                  {:checked #{}} (keys by-id))))

(defn- validate-restore-graph [anchors desigs]
  (let [unknown-merge (some (fn [{:anchor/keys [merged-into]}]
                              (when (and merged-into (not (contains? anchors merged-into))) merged-into))
                            (vals anchors))
        bad-target (some (fn [{:desig/keys [target] :as desig}]
                           (let [anchor (get anchors target)]
                             (when (or (nil? anchor) (and (= :merged (:anchor/status anchor)) (active? desig)))
                               target)))
                         desigs)]
    (cond
      unknown-merge (proto/err :qs/invalid-input "Missing merge target in snapshot" {:anchor/id unknown-merge})
      bad-target (proto/err :qs/invalid-input "Missing or merged target for designation in snapshot" {:anchor/id bad-target})
      :else (when-let [id (merge-cycle anchors)]
              (proto/err :qs/invalid-input "Cyclic anchor merge in snapshot" {:anchor/id id})))))

(defn restore-data [view anchors desigs]
  ;; The same snapshot can be imported again; an existing differing record is
  ;; not silently overwritten. Validate the combined graph before any writes.
  (let [old-anchors (into {} (map (juxt :anchor/id identity)) (list-anchors view))
        old-desigs (into {} (map (juxt :desig/id identity)) (all-desigs view))
        new-anchors (remove #(contains? old-anchors (:anchor/id %)) anchors)
        new-desigs (remove #(contains? old-desigs (:desig/id %)) desigs)
        by-id (into old-anchors (map (juxt :anchor/id identity)) new-anchors)
        combined-desigs (into (vec (vals old-desigs)) new-desigs)]
    (or (when-let [id (or (first-repeat (map :anchor/id anchors)) (changed-id old-anchors :anchor/id anchors))]
          (conflicting-id :anchor id))
        (when-let [id (or (first-repeat (map :desig/id desigs)) (changed-id old-desigs :desig/id desigs))]
          (conflicting-id :desig id))
        (when-let [reservation (first-repeat (keep entity/unique-key combined-desigs))]
          (duplicate-sign reservation))
        (when-let [[target scheme] (first-repeat (map (juxt :desig/target :desig/scheme)
                                                      (filter :desig/primary? combined-desigs)))]
          (proto/err :qs/conflict "More than one primary designation in snapshot"
                     {:desig/target target :desig/scheme scheme}))
        (validate-restore-graph by-id combined-desigs)
        (proto/ok (insert-data new-anchors new-desigs)))))
