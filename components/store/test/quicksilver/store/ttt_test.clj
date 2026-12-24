(ns quicksilver.store.ttt-test
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [datalevin.core :as d]
            [malli.instrument :as mi]
            [quicksilver.store.api :as store]
            [quicksilver.ttt.api :as ttt])
  (:import [java.nio.file Files FileVisitOption]
           [java.nio.file.attribute FileAttribute]
           [java.util Date]
           [java.util.stream Stream]))

(use-fixtures :once
  (fn [run-tests]
    (let [options {:filters [(mi/-filter-ns 'quicksilver.store.api)
                             (mi/-filter-ns 'quicksilver.ttt.api)]}]
      (try
        (mi/instrument! options)
        (run-tests)
        (finally (mi/unstrument! options))))))

(defn- with-db [f]
  (let [dir (Files/createTempDirectory "qs-ttt-test-" (make-array FileAttribute 0))]
    (try
      (let [conn (store/open-conn dir)]
        (try (f conn) (finally (store/close-conn conn))))
      (finally
        (with-open [paths (Files/walk dir (make-array FileVisitOption 0))]
          (doseq [path (reverse (iterator-seq (Stream/.iterator paths)))]
            (Files/delete path)))))))

(def ^:private a #uuid "019b0000-0000-7000-8000-000000000001")
(def ^:private b #uuid "019b0000-0000-7000-8000-000000000002")
(def ^:private c #uuid "019b0000-0000-7000-8000-000000000003")
(def ^:private d-id #uuid "019b0000-0000-7000-8000-000000000004")
(def ^:private e #uuid "019b0000-0000-7000-8000-000000000005")

(defn- day [offset]
  (Date. (+ (inst-ms #inst "2026-01-01T00:00:00Z") (* offset 86400000))))

(defn- anchor! [conn id & [fields]]
  (is (:ok (store/create-anchor! conn (assoc (or fields {}) :anchor/id id) {:now (day 0)}))))

(defn- effort! [conn target state at]
  (let [result (store/set-ttt! conn target {:state state :rule :rule/effort} {:now at})]
    (is (:ok result) (pr-str result))
    (:data result)))

(defn- append! [conn at body]
  (is (:ok (store/append-log! conn {:log/body body :log/at at} {:now (day 60)}))))

(defn- status [conn target]
  (:anchor/status (store/get-anchor conn target)))

(defn- error-code [result]
  (get-in result [:error :code]))

(defn- raw-schedule [conn target]
  (d/pull (d/db conn) [:ttt/state :ttt/due-at :ttt/until] [:anchor/id target]))

(defn- avet-targets [conn]
  (into #{}
        (map (fn [datom] (:anchor/id (d/pull (d/db conn) [:anchor/id] (:e datom)))))
        (d/index-range (d/db conn) :ttt/due-at nil nil)))

(deftest attaching-touching-and-reading-ttt-does-not-pollute-anchor-facts
  (with-db
    (fn [conn]
      (is (nil? (store/get-ttt conn a)))
      (is (= :qs/not-found (error-code (store/set-ttt! conn a {:state :active :rule :rule/effort}))))
      (anchor! conn a)
      (is (nil? (store/get-ttt conn a)))
      (is (= :qs/not-found (error-code (store/transition-ttt! conn a {:to :archived}))))
      (is (= :qs/not-found (error-code (store/touch-ttt! conn a))))
      (let [before (store/get-anchor conn a)
            result (store/set-ttt! conn a {:state :inbox :rule :rule/effort :props {:goal :work}}
                                   {:now (day 0)})
            attached (:data result)]
        (is (:ok result))
        (is (int? (get-in result [:meta :tx-id])))
        (is (= attached (store/get-ttt (d/db conn) a)))
        (is (= {:ttt/target a :ttt/state :inbox :ttt/rule :rule/effort
                :ttt/entered-at (day 0) :ttt/touched-at (day 0) :ttt/due-at (day 30)
                :ttt/props {:goal :work}}
               attached))
        (is (= before (store/get-anchor conn a) (first (store/list-anchors conn))))
        (is (= before (:anchor (store/resolve-sign conn a))))
        (is (= before (:anchor (store/get-anchor-with-desigs conn a))))
        (is (= :qs/invalid-input (error-code (store/set-ttt! conn a {:state :active :rule :rule/unknown}))))
        (is (= attached (store/get-ttt conn a)))
        (let [touched (store/touch-ttt! conn a {:now (day 5)})]
          (is (:ok touched))
          (is (= (assoc attached :ttt/touched-at (day 5) :ttt/due-at (day 35)) (:data touched)))
          (is (= before (store/get-anchor conn a))))))))

(deftest set-and-transition-synchronize-anchors-and-retract-terminal-deadlines
  (with-db
    (fn [conn]
      (anchor! conn a)
      (testing "set archives an anchored snooze and removes both attributes physically"
        (let [start (store/set-ttt! conn a {:state :snoozed :rule :rule/effort :until (day 8)} {:now (day 1)})]
          (is (:ok start))
          (is (= (day 8) (:ttt/due-at (raw-schedule conn a))))
          (is (= #{a} (avet-targets conn))))
        (is (= :archived (:ttt/state (effort! conn a :archived (day 2)))))
        (is (= :archived (status conn a)))
        (is (= (day 2) (:anchor/updated-at (store/get-anchor conn a))))
        (is (= {:ttt/state :archived} (raw-schedule conn a)))
        (is (empty? (avet-targets conn)))
        (effort! conn a :inbox (day 3))
        (is (= :active (status conn a)))
        (is (= (day 3) (:anchor/updated-at (store/get-anchor conn a)))))
      (testing "an explicit transition reopens into every live state, and schedule changes are atomic"
        (doseq [[to input due] [[:active {:to :active} (day 96)]
                                [:inbox {:to :inbox} (day 36)]
                                [:snoozed {:to :snoozed :until (day 12)} (day 12)]]]
          (is (:ok (store/transition-ttt! conn a {:to :archived} {:now (day 4)})))
          (is (= :archived (status conn a)))
          (is (= {:ttt/state :archived} (raw-schedule conn a)))
          (is (empty? (avet-targets conn)))
          (let [reopened (store/transition-ttt! conn a input {:now (day 6)})]
            (is (:ok reopened))
            (is (= to (get-in reopened [:data :ttt/state])))
            (is (= :active (status conn a)))
            (is (= (day 6) (:anchor/updated-at (store/get-anchor conn a))))
            (is (= due (:ttt/due-at (raw-schedule conn a))))
            (is (= #{a} (avet-targets conn))))))
      (testing "sealed schedules are immutable via set, touch or implicit transition"
        (is (:ok (store/transition-ttt! conn a {:to :sealed} {:now (day 7)})))
        (is (= :active (status conn a)))
        (is (= {:ttt/state :sealed} (raw-schedule conn a)))
        (is (empty? (avet-targets conn)))
        (let [tx (store/tx-id conn)]
          (doseq [result [(store/transition-ttt! conn a {:to :active})
                          (store/set-ttt! conn a {:state :active :rule :rule/effort})
                          (store/touch-ttt! conn a)]]
            (is (= :qs/conflict (error-code result))))
          (is (= tx (store/tx-id conn))))
        (is (:ok (store/transition-ttt! conn a {:to :active :unseal? true} {:now (day 9)})))
        (is (= (day 99) (:ttt/due-at (raw-schedule conn a))))))))

(deftest queue-orders-by-deadline-then-uuid-and-uses-inclusive-bound
  (with-db
    (fn [conn]
      ;; Insertion eids deliberately have the opposite order to the UUID ties.
      (doseq [target [c b a d-id]] (anchor! conn target))
      (effort! conn b :inbox (day 5))
      (effort! conn a :inbox (day 5))
      (effort! conn c :inbox (day 1))
      (is (:ok (store/set-ttt! conn d-id {:state :active :rule :rule/manual} {:now (day 0)})))
      (is (= #{a b c} (avet-targets conn)))
      (is (= [c a b] (mapv :ttt/target (store/query-ttt-queue conn))))
      (is (empty? (store/query-ttt-queue conn {:as-of (day 30)})))
      (is (= [c] (mapv :ttt/target (store/query-ttt-queue conn {:as-of (day 31)}))))
      (is (= [c a b] (mapv :ttt/target (store/query-ttt-queue conn {:as-of (day 35)}))))
      (is (= [c a] (mapv :ttt/target (store/query-ttt-queue (d/db conn) {:as-of (day 35) :limit 2})))))))

(deftest janitor-defaults-to-dry-run-and-safely-extends-recent-mentions
  (with-db
    (fn [conn]
      (anchor! conn a {:desigs [{:desig/scheme :handle :desig/value "@unmentioned"}]})
      (anchor! conn b)
      (anchor! conn c)
      (anchor! conn d-id {:desigs [{:desig/scheme :handle :desig/value "@old"}]})
      (let [idle (effort! conn a :inbox (day 0))
            protected (effort! conn b :inbox (day 0))
            snoozed {:state :snoozed :rule :rule/manual :until (day 30)}
            now (day 30)]
        (is (:ok (store/set-ttt! conn c snoozed {:now (day 0)})))
        ;; The mention comes through a retired designation on an absorbed anchor.
        (append! conn (day 14) "@old 확인")
        (is (:ok (store/merge-anchor! conn d-id b {:now (day 15)})))
        ;; A future valid-time log is not perceived at this tick.
        (append! conn (day 31) "@unmentioned 내일")
        (is (= idle (store/get-ttt conn a)))
        (is (= protected (store/get-ttt conn b)))
        (let [before (store/export-snapshot conn)
              before-tx (store/tx-id conn)
              report (store/run-ttt-tick! conn {:now now})
              results (into {} (map (juxt (comp :ttt/target :next-record) identity)) (:items report))]
          (is (= {:mode :dry-run :now now :checked 3 :transitioned 2 :extended 1}
                 (dissoc report :items)))
          (is (= report (store/run-ttt-tick! conn {:now now :dry-run? true})))
          (is (= 1 (:checked (store/run-ttt-tick! conn {:now now :limit 1}))))
          (is (= [[:transition :idle-expired] [:extend :recent-mention] [:transition :until-reached]]
                 (mapv (juxt :action :reason) (:items report))))
          (is (= (assoc protected :ttt/touched-at (day 14) :ttt/due-at (day 44))
                 (get-in results [b :next-record])))
          (is (= before-tx (store/tx-id conn)))
          (is (store/snapshots-equivalent? before (store/export-snapshot conn)))
          (is (empty? (store/query-evts conn {:kind :ops/ttt-tick})))
          (is (= #{a b c} (avet-targets conn)))
          (let [applied (store/run-ttt-tick! conn {:now now :dry-run? false})
                events (store/query-evts conn {:kind :ops/ttt-tick})
                audit (first events)]
            (is (uuid? (:evt-id applied)))
            (is (= (assoc report :mode :apply) (dissoc applied :evt-id)))
            (is (= 1 (count events)))
            (is (= (:evt-id applied) (:evt/id audit)))
            (is (= :ops/ttt-tick (:evt/kind audit)))
            (is (= "quicksilver/janitor" (:evt/source audit)))
            (is (not (str/includes? (:evt/summary audit) "\n")))
            (is (= #{a b c} (:evt/refs audit)))
            (is (= {:checked 3 :transitioned 2 :extended 1
                    :items (:items report)}
                   (:evt/props audit)))
            (is (< before-tx (store/tx-id conn)))
            (is (= :archived (status conn a)))
            (is (= now (:anchor/updated-at (store/get-anchor conn a))))
            (is (= {:ttt/state :archived} (raw-schedule conn a)))
            (is (= :active (status conn b) (status conn c)))
            (is (= (day 0) (:anchor/updated-at (store/get-anchor conn b))))
            (is (= (get-in results [b :next-record]) (store/get-ttt conn b)))
            (is (= {:ttt/state :active} (raw-schedule conn c)))
            (is (= #{b} (avet-targets conn)))
            (let [before-noop (store/tx-id conn)
                  noop (store/run-ttt-tick! conn {:now now :dry-run? false})]
              (is (zero? (:checked noop)))
              (is (not (contains? noop :evt-id)))
              (is (= before-noop (store/tx-id conn)))
              (is (= 1 (count (store/query-evts conn {:kind :ops/ttt-tick})))))
            (is (not (contains? report :evt-id)))))))))

(deftest recompute-changes-only-derived-deadlines-even-with-garbage-queue-entries
  (with-db
    (fn [conn]
      (doseq [target [a b c d-id e]] (anchor! conn target))
      (effort! conn a :inbox (day 0))
      (effort! conn b :active (day 0))
      (effort! conn c :sealed (day 0))
      (effort! conn d-id :active (day 0))
      (is (:ok (store/merge-anchor! conn d-id e {:now (day 1)})))
      (let [before (store/export-snapshot conn)
            rules (-> ttt/default-rules
                      (assoc-in [:rule/effort :inbox] {:on-age-days 10 :to :archived})
                      (assoc-in [:rule/effort :active] {}))]
        ;; Simulate stale derived datoms from an interrupted index repair.
        (d/transact! conn [[:db/add [:anchor/id c] :ttt/due-at (day 5)]
                           [:db/add [:anchor/id d-id] :ttt/due-at (day 5)]])
        (is (= #{a b c d-id} (avet-targets conn)))
        (is (= {:scanned 4 :updated 4} (store/recompute-due-at! conn {:rules rules})))
        (is (= #{a} (avet-targets conn)))
        (is (= (day 10) (:ttt/due-at (store/get-ttt conn a))))
        (is (= {:scanned 4 :updated 0} (store/recompute-due-at! conn {:rules rules})))
        (is (store/snapshots-equivalent? before (store/export-snapshot conn)))
        (is (= {:scanned 4 :updated 2} (store/recompute-due-at! conn {})))
        (is (= #{a b} (avet-targets conn)))))))

(deftest collect-facts-preserves-edn-and-aggregates-reference-valid-times
  (with-db
    (fn [conn]
      (anchor! conn a {:anchor/tags #{:lab}
                       :desigs [{:desig/scheme :handle :desig/value "@other"}
                                {:desig/scheme :handle :desig/value "@AidLab" :desig/primary? true}
                                {:desig/scheme :code :desig/value "qs-lab"}]})
      (anchor! conn b {:desigs [{:desig/scheme :label :desig/value "Research"}]})
      (anchor! conn c {:desigs [{:desig/scheme :code :desig/value "QS-OLD"}]})
      (anchor! conn d-id)
      (anchor! conn e {:desigs [{:desig/scheme :code :desig/value "e-42"}
                                {:desig/scheme :label :desig/value "not preferred"}]})
      (effort! conn e :inbox (day 2))
      (is (:ok (store/archive-anchor! conn b {:now (day 3)})))
      (is (:ok (store/merge-anchor! conn c a {:now (day 4)})))
      (append! conn (day 9) "@aidlab too old")
      (append! conn (day 10) "@aidlab QS-LAB 중복 집계 금지")
      (append! conn (day 39) "QS-OLD historical name")
      (append! conn (day 41) "@aidlab future event")
      (let [facts (store/collect-entity-facts conn {:now (day 40) :include-archived? true})
            by-id (into {} (map (juxt :entity/id identity)) facts)]
        (is (= facts (edn/read-string (pr-str facts))))
        (is (= [a b d-id e] (mapv :entity/id facts)))
        (is (= [a d-id e] (mapv :entity/id (store/collect-entity-facts conn {:now (day 40)}))))
        (is (= {:entity/id a :ttt/state :active :ttt/entered-at (day 0) :ttt/touched-at (day 0)
                :facts/tags #{:lab} :facts/display-sign "@aidlab" :facts/last-mention-at (day 39)
                :facts/mention-count-30d 2}
               (get by-id a)))
        (is (= {:entity/id b :ttt/state :archived :ttt/entered-at (day 0) :ttt/touched-at (day 3)
                :facts/tags #{} :facts/display-sign "Research" :facts/mention-count-30d 0}
               (get by-id b)))
        (is (= (str d-id) (get-in by-id [d-id :facts/display-sign])))
        (is (= "E-42" (get-in by-id [e :facts/display-sign])))
        (is (= :inbox (get-in by-id [e :ttt/state])))
        (is (= (day 32) (get-in by-id [e :ttt/due-at])))))))
