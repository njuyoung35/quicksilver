(ns quicksilver.store.entity
  "Datalevin persistence for anchors and their designation histories."
  (:require [clojure.string :as str]
            [datalevin.core :as d]
            [datalevin.lmdb :as lmdb]
            [datalevin.query.snapshot :as snapshot]
            [quicksilver.entity.api :as entity]
            [quicksilver.log.api :as log]
            [quicksilver.proto.api :as proto]
            [quicksilver.store.db :as db]
            [quicksilver.ttt.api :as ttt])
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

(def ^:private anchor-attrs
  [:anchor/id :anchor/status :anchor/created-at :anchor/updated-at
   :anchor/merged-into :anchor/tags :anchor/props])

(def ^:private ttt-attrs
  [:ttt/state :ttt/rule :ttt/entered-at :ttt/touched-at :ttt/until :ttt/due-at :ttt/props])

(defn ttt-at-eid
  "Read only the orthogonal TTT slice of an anchor row."
  [view eid]
  (let [{id :anchor/id :as row} (d/pull view (conj ttt-attrs :anchor/id) eid)]
    (when (and id (:ttt/state row))
      (assoc (dissoc row :anchor/id) :ttt/target id))))

(defn attached-ttt [conn-or-db id]
  (let [view (as-db conn-or-db)]
    (when-let [eid (d/entid view [:anchor/id id])]
      (ttt-at-eid view eid))))

(defn ttt-tx-data [{:ttt/keys [target] :as record}]
  (let [lookup [:anchor/id target]]
    (into [(assoc (dissoc record :ttt/target) :db/id lookup)]
          (keep (fn [attr]
                  (when-not (contains? record attr) [:db/retract lookup attr])))
          [:ttt/until :ttt/due-at :ttt/props])))

(defn- domain-record [pulled]
  (some-> pulled (dissoc :db/id :desig/unique-key)))

(defn- order-anchors [anchors]
  (vec (sort-by (juxt (comp inst-ms :anchor/created-at) (comp str :anchor/id)) anchors)))

(defn- order-desigs [desigs]
  (vec (sort-by (juxt (comp inst-ms :desig/valid-from) (comp str :desig/id)) desigs)))

(defn list-anchors
  ([conn-or-db] (list-anchors conn-or-db {}))
  ([conn-or-db {:keys [status tag limit]}]
   (let [ordered (->> (d/q '[:find [(pull ?e [*]) ...] :where [?e :anchor/id]]
                           (as-db conn-or-db))
                      (map #(select-keys % anchor-attrs))
                      order-anchors)
         filtered (into []
                        (comp (filter (fn [anchor]
                                        (or (nil? status) (= :all status)
                                            (= status (:anchor/status anchor)))))
                              (filter (fn [anchor]
                                        (or (nil? tag)
                                            (contains? (:anchor/tags anchor) tag)))))
                        ordered)]
     (if limit
       (vec (take limit filtered))
       filtered))))

(defn all-desigs [conn-or-db]
  (->> (d/q '[:find [(pull ?e [*]) ...] :where [?e :desig/id]] (as-db conn-or-db))
       (map domain-record)
       order-desigs))

(defn get-anchor [conn-or-db id]
  (let [view (as-db conn-or-db)]
    (when-let [eid (d/entid view [:anchor/id id])]
      (d/pull view anchor-attrs eid))))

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

(defn- find-desigs [view scheme norm]
  (mapv domain-record
        (d/q '[:find [(pull ?e [*]) ...] :in $ ?scheme ?norm
               :where [?e :desig/scheme ?scheme] [?e :desig/norm ?norm]]
             view scheme norm)))

(defn- unresolved [status]
  {:status status :anchor nil :matched-desig nil :redirect-chain [] :via nil})

(defn- resolve-target-outcome [get-anchor-fn id desig]
  (let [{:keys [ok data error] :as result} (entity/follow-merge-chain get-anchor-fn id)]
    (if ok
      (let [{:keys [anchor redirect-chain]} data
            merged? (some? (next redirect-chain))
            retired? (some? (:desig/retired-at desig))]
        {:status (if (or merged? retired?) :redirected :resolved)
         :anchor anchor
         :matched-desig desig
         :redirect-chain redirect-chain
         :via (cond
                retired? :retired-desig
                merged? :merged-anchor
                desig :active
                :else :direct-id)})
      (if (= :qs/not-found (:code error))
        (if desig
          (proto/err :qs/internal "Designation target not found"
                     {:desig/id (:desig/id desig) :anchor/id id})
          (unresolved :not-found))
        result))))

(defn- resolve-with-candidates [get-anchor-fn find-desigs-fn sign scheme]
  (loop [candidates
         (seq (if scheme
                (if-let [norm (entity/normalize-sign scheme sign)]
                  [{:scheme scheme :value norm}]
                  [])
                (entity/infer-sign sign)))]
    (if-let [{:keys [scheme value]} (first candidates)]
      (if (= :id scheme)
        {:outcome (resolve-target-outcome get-anchor-fn value nil)
         :candidates []}
        (let [desigs (find-desigs-fn scheme value)
              {:keys [status desig]} (entity/select-desig desigs)]
          (case status
            :selected {:outcome (resolve-target-outcome get-anchor-fn
                                                        (:desig/target desig) desig)
                       :candidates []}
            :ambiguous {:outcome (unresolved :ambiguous)
                        :candidates desigs}
            :not-found (recur (next candidates)))))
      {:outcome (unresolved :not-found)
       :candidates []})))

(defn resolve-sign
  ([conn-or-db sign] (resolve-sign conn-or-db sign {}))
  ([conn-or-db sign {:keys [scheme]}]
   (with-read-view conn-or-db
     (fn [reader]
       (let [view (as-db reader)
             resolution (resolve-with-candidates #(get-anchor view %)
                                                 #(find-desigs view %1 %2)
                                                 sign scheme)]
         (:outcome resolution))))))

(defn- historical-owner-rule [view norm target-ids]
  (let [owners (find-desigs view :handle norm)
        distinct-owner-count (count (set (map :desig/target owners)))]
    (if (<= distinct-owner-count 1)
      :all
      (let [ordered (sort-by (juxt (comp inst-ms :desig/valid-from)
                                   (comp str :desig/id))
                             owners)]
        (vec (keep-indexed (fn [index desig]
                             (when (contains? target-ids (:desig/target desig))
                               {:from (when (pos? index) (:desig/valid-from desig))
                                :to (:desig/retired-at desig)}))
                           ordered))))))

(defn- within-owner-interval? [at {:keys [from to]}]
  (let [at-ms (inst-ms at)]
    (and (or (nil? from) (<= (inst-ms from) at-ms))
         (or (nil? to) (< at-ms (inst-ms to))))))

(defn- mention-index [view target-ids]
  (let [signs (into {}
                    (keep (fn [{:desig/keys [scheme norm]}]
                            (when (#{:code :handle} scheme)
                              [(str (name scheme) ":" norm) [scheme norm]])))
                    (mapcat #(target-desigs view %) target-ids))]
    {:keys (vec (sort (keys signs)))
     :times-by-id
     (reduce-kv
      (fn [matches mention-key [scheme norm]]
        (let [ownership (if (= :handle scheme) (historical-owner-rule view norm target-ids) :all)
              candidates (d/q '[:find ?id ?at
                                :in $ ?mention
                                :where [?e :log/mention-keys ?mention]
                                [?e :log/id ?id]
                                [?e :log/at ?at]]
                              view mention-key)]
          (into matches
                (filter (fn [[_ at]]
                          (or (= :all ownership) (some #(within-owner-interval? at %) ownership))))
                candidates)))
      {} signs)}))

(defn mention-times
  "Valid times from the TX-026 backtrace, one per matching log (including absorbed anchors)."
  [conn-or-db id]
  (let [view (as-db conn-or-db)]
    (vals (:times-by-id (mention-index view (conj (absorbed-ids view id) id))))))

(defn display-sign [conn-or-db id]
  (let [active (->> (target-desigs (as-db conn-or-db) id)
                    order-desigs
                    (remove :desig/retired-at)
                    (sort-by (complement :desig/primary?))
                    (group-by :desig/scheme))]
    (or (some-> (:handle active) first :desig/norm (->> (str "@")))
        (some-> (:code active) first :desig/norm)
        (some-> (:label active) first :desig/value)
        (str id))))

(defn- ref-resolution [view {:keys [id sign scheme]}]
  (cond
    id {:outcome (resolve-target-outcome #(get-anchor view %) id nil)
        :candidates []}
    sign (let [{:keys [outcome candidates]}
               (resolve-with-candidates #(get-anchor view %)
                                        #(find-desigs view %1 %2)
                                        sign scheme)]
           {:outcome outcome :candidates candidates})
    :else {:outcome (proto/err :qs/invalid-input "Either :id or :sign is required" {})
           :candidates []}))

(defn find-refs-for-anchor [conn-or-db {:keys [day limit include-absorbed?] :as options}]
  (with-read-view conn-or-db
    (fn [reader]
      (let [view (as-db reader)
            {:keys [outcome candidates]} (ref-resolution view options)]
        (cond
          (not (:status outcome)) outcome

          (= :ambiguous (:status outcome))
          (proto/err :qs/conflict "Ambiguous anchor reference" {:candidates candidates})

          (= :not-found (:status outcome))
          (proto/err :qs/not-found "Anchor not found"
                     (cond-> {}
                       (some? (:id options)) (assoc :anchor/id (:id options))
                       (some? (:sign options)) (assoc :sign (:sign options))))

          :else
          (let [anchor (:anchor outcome)
                canonical-id (:anchor/id anchor)
                target-ids (if (not= false include-absorbed?)
                             (into #{canonical-id} (absorbed-ids view canonical-id))
                             #{canonical-id})
                {mention-keys :keys :keys [times-by-id]} (mention-index view target-ids)
                matched (filter #(and (contains? times-by-id (:log/id %))
                                      (or (nil? day) (= day (:log/day %))))
                                (db/all-logs view))
                sorted (log/sort-timeline matched)
                limited (if limit (vec (take limit sorted)) sorted)]
            {:resolution outcome
             :keys mention-keys
             :logs limited
             :count (count limited)}))))))

(defn write-time [options]
  (if-let [now (:now options)] (proto/->date now) (Date.)))

(defn with-due-at [record rules]
  (let [fact (dissoc record :ttt/due-at)
        due-at (ttt/compute-due-at fact rules)]
    (cond-> fact due-at (assoc :ttt/due-at due-at))))

(defn- reset-ttt-state [record state now rules]
  (-> record
      (dissoc :ttt/until)
      (assoc :ttt/state state :ttt/entered-at now :ttt/touched-at now)
      (with-due-at rules)))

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
    (let [view (d/db tx)]
      (if-let [anchor (get-anchor view id)]
        (let [current-status (:anchor/status anchor)
              schedule (attached-ttt view id)
              archive-schedule? (and (= :archived status) schedule
                                     (or (not= :archived (:ttt/state schedule))
                                         (:ttt/due-at schedule) (:ttt/until schedule)))]
          (cond
            (= :merged current-status)
            (proto/err :qs/conflict "Cannot archive or unarchive a merged anchor" {:anchor/id id})

            (and (= status current-status) (not archive-schedule?))
            (written tx anchor)

            :else
            (let [now (write-time options)
                  updated (transition anchor status now)
                  rules (:rules options ttt/default-rules)
                  changes (when schedule (ttt-tx-data (reset-ttt-state schedule status now rules)))]
              (d/transact! tx (into [(anchor-status-data updated)] changes))
              (written tx updated))))
        (not-found :anchor id)))))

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
                retirements (mapcat #(retire-data % now) (filter active? (target-desigs view source-id)))
                schedule (attached-ttt view source-id)
                ;; A snoozed fact cannot survive losing its required :until.
                ;; Keep the source fact, but close its schedule with the merge.
                ttt-changes (if schedule
                              (ttt-tx-data (reset-ttt-state schedule :archived now ttt/default-rules))
                              [[:db/retract [:anchor/id source-id] :ttt/due-at]
                               [:db/retract [:anchor/id source-id] :ttt/until]])]
            ;; Only the source and its live names are written; do not transfer
            ;; ownership, update the target, or rewrite already-retired names.
            (d/transact! tx (into (into [change] ttt-changes) retirements))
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
