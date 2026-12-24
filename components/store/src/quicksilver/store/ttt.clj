(ns quicksilver.store.ttt
  "Persist TTT alongside anchors, and run explicit maintenance against the AVET queue."
  (:require [datalevin.core :as d]
            [quicksilver.proto.api :as proto]
            [quicksilver.store.entity :as entity]
            [quicksilver.store.evt :as evt]
            [quicksilver.ttt.api :as ttt]))

(defn- as-db [conn-or-db]
  (if (d/conn? conn-or-db) (d/db conn-or-db) conn-or-db))

(defn get-ttt [conn-or-db target]
  (entity/attached-ttt conn-or-db target))

(defn- anchored-status [status state]
  (case state
    :archived :archived
    (:inbox :active :snoozed) :active
    ;; Sealing does not by itself archive or reopen an anchor.
    :sealed status))

(defn- write-changes [status previous-state {:ttt/keys [target state] :as record} now]
  (let [desired (anchored-status status state)]
    (cond-> (entity/ttt-tx-data record)
      (or (not= status desired) (and (= :archived state) (not= state previous-state)))
      (conj {:db/id [:anchor/id target] :anchor/status desired :anchor/updated-at now}))))

(defn- not-found [target message]
  (proto/err :qs/not-found message {:anchor/id target}))

(defn- plan-and-write! [conn target options planner]
  (let [now (entity/write-time options)
        rules (:rules options ttt/default-rules)]
    (d/with-transaction [tx conn]
      (let [view (d/db tx)
            status (:anchor/status (entity/get-anchor view target))]
        (case status
          nil (not-found target "Anchor does not exist")
          :merged (proto/err :qs/conflict "Cannot change TTT on a merged anchor" {:anchor/id target})
          (let [current (get-ttt view target)
                {:keys [ok data] :as result} (planner current now rules)]
            (if ok
              (do (d/transact! tx (write-changes status (:ttt/state current) data now))
                  (proto/ok data {:tx-id (:max-tx (d/db tx))}))
              result)))))))

(defn set-ttt! [conn target input options]
  (plan-and-write! conn target options
                   (fn [current now rules]
                     (if (= :sealed (:ttt/state current))
                       (proto/err :qs/conflict "Use an explicit unseal transition on a sealed schedule"
                                  {:anchor/id target})
                       (ttt/plan-set target input now rules)))))

(defn transition-ttt! [conn target input options]
  (plan-and-write! conn target options
                   (fn [current now rules]
                     (if current
                       (ttt/plan-transition current input now rules)
                       (not-found target "Anchor has no TTT record")))))

(defn touch-ttt! [conn target options]
  (plan-and-write! conn target options
                   (fn [current now rules]
                     (if current
                       (ttt/plan-touch current now rules)
                       (not-found target "Anchor has no TTT record")))))

(defn- queued-record [view eid]
  (when-let [record (entity/ttt-at-eid view eid)]
    (when (and (#{:inbox :active :snoozed} (:ttt/state record))
               (not= :merged (:anchor/status (d/pull view [:anchor/status] eid))))
      record)))

(defn- queue-in-view [view {:keys [as-of limit]}]
  ;; Direct AVET range access is the indexed equivalent of due <= as-of.
  ;; Datalevin's own tie-break is the internal eid, not the exported UUID.
  (let [datoms (d/index-range view :ttt/due-at nil (some-> as-of proto/->date))
        rows (->> datoms
                  (partition-by :v)
                  (mapcat (fn [ties]
                            (sort-by (comp str :ttt/target)
                                     (keep #(queued-record view (:e %)) ties)))))]
    (vec (if limit (take limit rows) rows))))

(defn query-ttt-queue [conn-or-db options]
  (entity/with-read-view conn-or-db #(queue-in-view (as-db %) options)))

(defn- past-mentions [view target now-ms]
  (filter #(<= (inst-ms %) now-ms) (entity/mention-times view target)))

(defn- latest [times]
  (reduce (fn [most-recent candidate]
            (if (or (nil? most-recent) (> (inst-ms candidate) (inst-ms most-recent)))
              candidate
              most-recent))
          nil times))

(defn- tick-in-view [view options now rules mode]
  (let [queued (queue-in-view view {:as-of now :limit (:limit options)})
        due-entries (mapv (fn [{:ttt/keys [target] :as record}]
                            {:record record
                             :last-mention-at (latest (past-mentions view target (inst-ms now)))})
                          queued)
        items (ttt/plan-janitor-tick due-entries now rules)
        actions (frequencies (map :action items))]
    {:mode mode
     :now now
     :checked (count queued)
     :transitioned (get actions :transition 0)
     :extended (get actions :extend 0)
     :items items}))

(defn- item-changes [view now {:keys [action from next-record]}]
  (if (= :extend action)
    (entity/ttt-tx-data next-record)
    (let [anchor (entity/get-anchor view (:ttt/target next-record))]
      (write-changes (:anchor/status anchor) from next-record now))))

(defn- audit-event [report now]
  (let [{:keys [checked transitioned extended items]} report]
    {:evt/kind :ops/ttt-tick
     :evt/source "quicksilver/janitor"
     :evt/at now
     :evt/refs (into #{} (map (comp :ttt/target :next-record)) items)
     :evt/summary (str "TTT tick: checked " checked
                       ", transitioned " transitioned
                       ", extended " extended)
     :evt/props {:checked checked
                 :transitioned transitioned
                 :extended extended
                 :items items}}))

(defn run-ttt-tick! [conn {:keys [dry-run? rules] :as options}]
  (let [now (entity/write-time options)
        rules (or rules ttt/default-rules)]
    (if (false? dry-run?)
      ;; Hold the writer across queue selection, mention inspection and commit.
      (d/with-transaction [tx conn]
        (let [view (d/db tx)
              report (tick-in-view view options now rules :apply)
              changes (into [] (mapcat #(item-changes view now %)) (:items report))]
          (when (seq changes) (d/transact! tx changes))
          (if (pos? (+ (:transitioned report) (:extended report)))
            (let [result (evt/append-evts-in-tx! tx [(audit-event report now)] {:now now})]
              (if (:ok result)
                (assoc report :evt-id (get-in result [:data :events 0 :evt/id]))
                (throw (ex-info "Unable to record Janitor audit event"
                                {:type :qs/internal :details result}))))
            report)))
      (entity/with-read-view conn #(tick-in-view (as-db %) options now rules :dry-run)))))

(defn- attachment-eids [view]
  (d/q '[:find [?e ...] :where [?e :ttt/state] [?e :anchor/id]] view))

(defn- due-at-for-status [record status rules]
  (if (= :merged status)
    (dissoc record :ttt/due-at)
    (entity/with-due-at record rules)))

(defn recompute-due-at! [conn {:keys [rules] :or {rules ttt/default-rules}}]
  (d/with-transaction [tx conn]
    (let [view (d/db tx)
          eids (attachment-eids view)
          updates (into []
                        (keep (fn [eid]
                                (let [record (entity/ttt-at-eid view eid)
                                      status (:anchor/status (d/pull view [:anchor/status] eid))
                                      due (:ttt/due-at (due-at-for-status record status rules))]
                                  (when (not= due (:ttt/due-at record))
                                    (if due
                                      [:db/add eid :ttt/due-at due]
                                      [:db/retract eid :ttt/due-at])))))
                        eids)]
      (when (seq updates) (d/transact! tx updates))
      {:scanned (count eids) :updated (count updates)})))

(def ^:private recent-mention-window-ms (* 30 24 60 60 1000))

(defn- facts-for-anchor [view now-ms {:anchor/keys [id status tags created-at updated-at]}]
  (let [record (get-ttt view id)
        times (vec (past-mentions view id now-ms))
        earliest (-' now-ms recent-mention-window-ms)
        facts (or (some-> record (dissoc :ttt/target :ttt/props))
                  {:ttt/state status :ttt/entered-at created-at :ttt/touched-at updated-at})]
    (cond-> (assoc facts
                   :entity/id id
                   :facts/tags (or tags #{})
                   :facts/display-sign (entity/display-sign view id)
                   :facts/mention-count-30d (count (filter #(<= earliest (inst-ms %)) times)))
      (seq times) (assoc :facts/last-mention-at (latest times)))))

(defn collect-entity-facts [conn-or-db {:keys [include-archived?] :as options}]
  (let [now-ms (inst-ms (entity/write-time options))]
    (entity/with-read-view conn-or-db
      (fn [reader]
        (let [view (as-db reader)]
          (into []
                (comp (filter (fn [{:anchor/keys [status]}]
                                (or (= :active status) (and include-archived? (= :archived status)))))
                      (map #(facts-for-anchor view now-ms %)))
                (entity/list-anchors view)))))))

(defn export-facts [conn-or-db]
  (let [view (as-db conn-or-db)]
    (->> (attachment-eids view)
         (map #(dissoc (entity/ttt-at-eid view %) :ttt/due-at))
         (sort-by (comp str :ttt/target))
         vec)))

(defn- compatible? [status state]
  (if (= :merged status)
    (contains? #{:archived :sealed} state)
    (= status (anchored-status status state))))

(defn restore-data [view anchors facts rules]
  ;; Plan against old and incoming anchors before writing any record of the snapshot.
  (let [rules (or rules ttt/default-rules)
        incoming-status (into {} (map (juxt :anchor/id :anchor/status)) anchors)]
    (loop [remaining (seq facts), seen #{}, changes []]
      (if-let [{:ttt/keys [target state] :as fact} (first remaining)]
        (let [status (or (get incoming-status target) (:anchor/status (entity/get-anchor view target)))
              current (get-ttt view target)]
          (cond
            (or (contains? seen target) (and current (not= fact (dissoc current :ttt/due-at))))
            (proto/err :qs/conflict "Different or repeated TTT fact for anchor" {:ttt/target target})

            (nil? status)
            (proto/err :qs/invalid-input "Missing TTT target in snapshot" {:ttt/target target})

            (not (compatible? status state))
            (proto/err :qs/invalid-input "TTT state does not match anchor status in snapshot"
                       {:ttt/target target :anchor/status status :ttt/state state})

            :else
            (let [desired (due-at-for-status fact status rules)]
              (recur (next remaining) (conj seen target)
                     (cond-> changes (not= current desired) (into (entity/ttt-tx-data desired)))))))
        (proto/ok changes)))))
