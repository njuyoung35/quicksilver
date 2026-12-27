(ns quicksilver.planning.api-test
  (:require #?(:clj [clojure.test :refer [deftest is testing use-fixtures]]
               :cljs [cljs.test :refer-macros [deftest is testing]])
            [malli.core :as m]
            #?(:clj [malli.instrument :as mi])
            [quicksilver.planning.api :as planning]
            [quicksilver.proto.api :as proto]))

#?(:clj
   (use-fixtures :once
     (fn [run-tests]
       (let [options {:filters [(mi/-filter-ns 'quicksilver.planning.api)]}]
         (try
           (mi/instrument! options)
           (run-tests)
           (finally
             (mi/unstrument! options)))))))

;; 19:00 Asia/Seoul on the fictional fixture day is 10:00Z. All interval fixtures
;; below are absolute instants derived from this base by whole minutes.
(def ^:private base-instant #inst "2026-12-24T10:00:00Z")

(defn- at-minutes [minutes]
  (let [millis (+ (inst-ms base-instant) (* minutes 60000))]
    #?(:clj (java.util.Date. millis)
       :cljs (js/Date. millis))))

(defn- span [start end]
  [(at-minutes start) (at-minutes end)])

(defn- offset-minutes [instant]
  (quot (- (inst-ms instant) (inst-ms base-instant)) 60000))

(defn- offsets [interval]
  (mapv offset-minutes interval))

(def ^:private task-id #uuid "0190a5e0-0000-7000-8000-000000000001")
(def ^:private plan-a #uuid "0190a5e0-0000-7000-8000-000000000002")
(def ^:private plan-b #uuid "0190a5e0-0000-7000-8000-000000000003")
(def ^:private revision-a #uuid "0190a5e0-0000-7000-8000-000000000004")
(def ^:private revision-b #uuid "0190a5e0-0000-7000-8000-000000000005")

(def ^:private observation-1 #uuid "0190a5e0-0000-7000-8000-000000000011")
(def ^:private observation-2 #uuid "0190a5e0-0000-7000-8000-000000000012")
(def ^:private observation-3 #uuid "0190a5e0-0000-7000-8000-000000000013")
(def ^:private observation-4 #uuid "0190a5e0-0000-7000-8000-000000000014")
(def ^:private observation-5 #uuid "0190a5e0-0000-7000-8000-000000000015")
(def ^:private observation-6 #uuid "0190a5e0-0000-7000-8000-000000000016")
(def ^:private observation-7 #uuid "0190a5e0-0000-7000-8000-000000000017")
(def ^:private observation-8 #uuid "0190a5e0-0000-7000-8000-000000000018")

(def ^:private rule-now
  {:rule/id :rule/now
   :rule/version 1
   :rule/requires [[:membership :present]
                   [:revision :current]
                   [:plan-state :adopted]
                   [:task-state :open]
                   [:prerequisites :met]
                   [:resources :ready]
                   [:window :fits]]
   :rule/priority [:blocked :unknown :eligible]
   :rule/effects []})

(def ^:private satisfied
  {:membership :present
   :revision :current
   :plan-state :adopted
   :task-state :open
   :prerequisites :met
   :resources :ready
   :window :fits})

(defn- situation [overrides]
  (merge satisfied overrides))

(defn- error-code [result]
  (get-in result [:error :code]))

(def ^:private valid-decision? (m/validator planning/decision))
(def ^:private valid-error-envelope? (m/validator proto/error-envelope))
(def ^:private valid-estimate? (m/validator planning/estimate))

(defn- observation
  ([identifier duration]
   (observation identifier duration {}))
  ([identifier duration overrides]
   (merge {:observation/id identifier
           :observation/comparison :fictional/quick-print
           :observation/status :completed
           :observation/duration-minutes duration
           :observation/evidence-verified? true}
          overrides)))

(deftest rule-evaluation-cases
  (testing "all requirements satisfied is eligible"
    (let [decision (planning/evaluate rule-now satisfied)]
      (is (valid-decision? decision))
      (is (= :eligible (:decision/state decision)))
      (is (= :rule/now (:decision/rule-id decision)))
      (is (= 1 (:decision/rule-version decision)))
      (is (= [] (:decision/blockers decision)))
      (is (= [] (:decision/unknowns decision)))
      (is (= {} (:decision/context decision)))))
  (testing "explicit negatives block with observed evidence"
    (doseq [[label overrides condition-key expected observed]
            [["draft plan" {:plan-state :draft} :plan-state :adopted :draft]
             ["superseded revision" {:revision :superseded} :revision :current :superseded]
             ["non-membership" {:membership :absent} :membership :present :absent]
             ["finished task" {:task-state :done} :task-state :open :done]
             ["unmet prerequisite" {:prerequisites :unmet} :prerequisites :met :unmet]
             ["unavailable resources" {:resources :unavailable} :resources :ready :unavailable]
             ["window too short" {:window :too-short} :window :fits :too-short]]]
      (let [decision (planning/evaluate rule-now (situation overrides))]
        (is (= :blocked (:decision/state decision)) label)
        (is (= [] (:decision/unknowns decision)) label)
        (is (= [{:decision/condition condition-key
                 :decision/expected expected
                 :decision/observed observed}]
               (:decision/blockers decision))
            label))))
  (testing "missing facts are unknown rather than negative"
    (doseq [[label situation-value condition-key expected]
            [["missing window" (dissoc satisfied :window) :window :fits]
             ["missing membership" (dissoc satisfied :membership) :membership :present]]]
      (let [decision (planning/evaluate rule-now situation-value)]
        (is (= :unknown (:decision/state decision)) label)
        (is (= [] (:decision/blockers decision)) label)
        (is (= [{:decision/condition condition-key
                 :decision/expected expected
                 :decision/observed nil
                 :decision/reason :missing}]
               (:decision/unknowns decision))
            label))))
  (testing "an unknown equipment resource stays unknown"
    (let [decision (planning/evaluate rule-now (situation {:resources :unknown}))]
      (is (= :unknown (:decision/state decision)))
      (is (= [] (:decision/blockers decision)))
      (is (= [{:decision/condition :resources
               :decision/expected :ready
               :decision/observed :unknown
               :decision/reason :unknown}]
             (:decision/unknowns decision)))))
  (testing "a confirmed blocker wins while missing evidence is retained"
    (let [decision (planning/evaluate rule-now
                                      (dissoc (situation {:plan-state :paused})
                                              :resources))]
      (is (= :blocked (:decision/state decision)))
      (is (= [{:decision/condition :plan-state
               :decision/expected :adopted
               :decision/observed :paused}]
             (:decision/blockers decision)))
      (is (= [{:decision/condition :resources
               :decision/expected :ready
               :decision/observed nil
               :decision/reason :missing}]
             (:decision/unknowns decision))))))

(deftest malformed-and-conflicting-input
  (testing "malformed situations return the invalid-input envelope"
    (let [result (planning/evaluate rule-now (situation {:resources "ready"}))]
      (is (valid-error-envelope? result))
      (is (= :qs/invalid-input (error-code result)))))
  (testing "a rule requiring two values for one condition is a conflict"
    (let [result (planning/evaluate (update rule-now :rule/requires
                                            conj [:resources :unavailable])
                                    satisfied)]
      (is (valid-error-envelope? result))
      (is (= :qs/conflict (error-code result)))))
  (testing "a rule with effects is malformed because evaluation is pure"
    (let [result (planning/evaluate (assoc rule-now :rule/effects [[:mutate :somewhere]])
                                    satisfied)]
      (is (valid-error-envelope? result))
      (is (= :qs/invalid-input (error-code result)))))
  (testing "unknown and conflict remain distinct outcomes"
    (let [unknown-result (planning/evaluate rule-now (dissoc satisfied :window))
          conflict-result (planning/evaluate (update rule-now :rule/requires
                                                     conj [:window :too-short])
                                             satisfied)]
      (is (= :unknown (:decision/state unknown-result)))
      (is (= :qs/conflict (error-code conflict-result))))))

(deftest same-task-in-two-plans
  (let [situation-a (assoc (situation {:resources :unavailable})
                           :situation/context {:situation/task task-id
                                               :situation/plan plan-a
                                               :situation/plan-revision revision-a})
        situation-b (assoc (situation {})
                           :situation/context {:situation/task task-id
                                               :situation/plan plan-b
                                               :situation/plan-revision revision-b})
        decision-a (planning/evaluate rule-now situation-a)
        decision-b (planning/evaluate rule-now situation-b)]
    (testing "only plan A's constrained task is blocked"
      (is (= :blocked (:decision/state decision-a)))
      (is (= :eligible (:decision/state decision-b)))
      (is (= [{:decision/condition :resources
               :decision/expected :ready
               :decision/observed :unavailable}]
             (:decision/blockers decision-a)))
      (is (= [] (:decision/blockers decision-b))))
    (testing "both decisions stay scoped to their plan and share one task"
      (is (= task-id (get-in decision-a [:decision/context :situation/task])))
      (is (= task-id (get-in decision-b [:decision/context :situation/task])))
      (is (= plan-a (get-in decision-a [:decision/context :situation/plan])))
      (is (= plan-b (get-in decision-b [:decision/context :situation/plan]))))
    (testing "there is no global waiting state that leaks between plans"
      (is (= :blocked (:decision/state (planning/evaluate rule-now situation-a))))
      (is (= :eligible (:decision/state (planning/evaluate rule-now situation-b)))))))

(deftest window-fixture-and-contiguity
  (let [bounds (span 0 120)
        appointment (span 40 70)
        call (span 60 80)
        occupied [(span 0 15) appointment call (span 110 120)]
        summary (planning/summarize-windows bounds occupied)
        windows (planning/available-windows bounds occupied)]
    (testing "ordered half-open windows exclude occupied time without double counting"
      (is (= [[15 40] [80 110]] (mapv offsets windows)))
      (is (= [[15 40] [80 110]] (mapv offsets (:window/available summary))))
      (is (= 55 (:window/total-minutes summary)))
      (is (= 75 (:window/occupied-raw-minutes summary)))
      (is (= 65 (:window/occupied-minutes summary)))
      (is (= 10 (:window/occupied-overlap-minutes summary)))
      (is (= 30 (get-in summary [:window/longest :window/minutes])))
      (is (= [80 110] (offsets (get-in summary [:window/longest :window/interval]))))
      (is (= 1 (count (:window/overlaps summary))))
      (let [overlap (first (:window/overlaps summary))]
        (is (= 10 (:window/minutes overlap)))
        (is (= [40 70] (offsets (:window/a overlap))))
        (is (= [60 80] (offsets (:window/b overlap))))
        (is (= [60 70] (offsets (:window/intersection overlap))))))
    (testing "55 available minutes cannot hold a 35-minute contiguous task"
      (let [fit (planning/fit-window bounds occupied 35)
            decision (planning/evaluate rule-now
                                        (situation {:window (:window/state fit)}))]
        (is (= :too-short (:window/state fit)))
        (is (nil? (:window/interval fit)))
        (is (= 55 (get-in fit [:window/summary :window/total-minutes])))
        (is (= 30 (get-in fit [:window/summary :window/longest :window/minutes])))
        (is (= :blocked (:decision/state decision)))
        (is (= [{:decision/condition :window
                 :decision/expected :fits
                 :decision/observed :too-short}]
               (:decision/blockers decision)))))
    (testing "cancelling the call frees ten overlapped minutes and extends the gap"
      (let [without-call (vec (remove (fn [interval] (= call interval)) occupied))
            cancelled-summary (planning/summarize-windows bounds without-call)
            fit (planning/fit-window bounds without-call 35)
            decision (planning/evaluate rule-now
                                        (situation {:window (:window/state fit)}))]
        (is (= 65 (:window/total-minutes cancelled-summary)))
        (is (= 40 (get-in cancelled-summary [:window/longest :window/minutes])))
        (is (= [70 110]
               (offsets (get-in cancelled-summary [:window/longest :window/interval]))))
        (is (= 55 (:window/occupied-raw-minutes cancelled-summary)))
        (is (= 55 (:window/occupied-minutes cancelled-summary)))
        (is (= [] (:window/overlaps cancelled-summary)))
        (is (= :fits (:window/state fit)))
        (is (= [70 110] (offsets (:window/interval fit))))
        (is (= :eligible (:decision/state decision)))))))

(deftest window-edge-cases
  (testing "occupied intervals are clipped to bounds and outside pieces are ignored"
    (let [summary (planning/summarize-windows (span 0 60)
                                              [(span -10 10)
                                               (span 50 70)
                                               (span 70 80)])]
      (is (= [[10 50]] (mapv offsets (:window/available summary))))
      (is (= 40 (:window/total-minutes summary)))
      (is (= 40 (get-in summary [:window/longest :window/minutes])))
      (is (= 20 (:window/occupied-raw-minutes summary)))
      (is (= 20 (:window/occupied-minutes summary)))
      (is (= [] (:window/overlaps summary)))))
  (testing "adjacent half-open intervals union without an overlap or gap"
    (let [occupied [(span 0 15) (span 15 30)]
          summary (planning/summarize-windows (span 0 60) occupied)]
      (is (= [[30 60]] (mapv offsets (planning/available-windows (span 0 60) occupied))))
      (is (= 30 (:window/total-minutes summary)))
      (is (= 30 (:window/occupied-minutes summary)))
      (is (zero? (:window/occupied-overlap-minutes summary)))
      (is (= [] (:window/overlaps summary)))))
  (testing "overlap is unioned for subtraction and reported as separate evidence"
    (let [summary (planning/summarize-windows (span 0 60)
                                              [(span 10 30) (span 0 20)])]
      (is (= [[30 60]] (mapv offsets (:window/available summary))))
      (is (= 30 (:window/total-minutes summary)))
      (is (= 40 (:window/occupied-raw-minutes summary)))
      (is (= 30 (:window/occupied-minutes summary)))
      (is (= 10 (:window/occupied-overlap-minutes summary)))
      (is (= 1 (count (:window/overlaps summary))))
      (is (= 10 (get-in summary [:window/overlaps 0 :window/minutes])))
      (is (= [10 20]
             (offsets (get-in summary [:window/overlaps 0 :window/intersection]))))))
  (testing "an empty occupied set leaves the whole bounds available"
    (let [summary (planning/summarize-windows (span 0 60) [])]
      (is (= [[0 60]] (mapv offsets (:window/available summary))))
      (is (= 60 (:window/total-minutes summary)))
      (is (= 60 (get-in summary [:window/longest :window/minutes])))
      (is (zero? (:window/occupied-minutes summary)))
      (is (= [] (:window/overlaps summary)))))
  (testing "fully occupied bounds have no available interval"
    (let [summary (planning/summarize-windows (span 0 60) [(span 0 60)])]
      (is (= [] (:window/available summary)))
      (is (zero? (:window/total-minutes summary)))
      (is (nil? (:window/longest summary)))
      (is (= :too-short
             (:window/state (planning/fit-window (span 0 60) [(span 0 60)] 1))))))
  (testing "the longest interval chooses the earliest on a tie"
    (let [summary (planning/summarize-windows (span 0 90)
                                              [(span 15 30)
                                               (span 45 60)
                                               (span 75 90)])]
      (is (= [[0 15] [30 45] [60 75]] (mapv offsets (:window/available summary))))
      (is (= 45 (:window/total-minutes summary)))
      (is (= 15 (get-in summary [:window/longest :window/minutes])))
      (is (= [0 15] (offsets (get-in summary [:window/longest :window/interval]))))))
  (testing "reversed or non-minute intervals are invalid input"
    (doseq [[label result]
            [["reversed bounds" (planning/available-windows (span 60 0) [])]
             ["reversed occupied" (planning/available-windows (span 0 60)
                                                              [(span 30 0)])]
             ["non-minute bound" (planning/available-windows
                                  [#inst "2026-12-24T10:00:30Z" (at-minutes 60)]
                                  [])]
             ["reversed fit bounds" (planning/fit-window (span 60 0) [] 30)]]]
      (is (valid-error-envelope? result) label)
      (is (= :qs/invalid-input (error-code result)) label))))

(deftest estimate-summary-uses-only-verified-completed-observations
  (testing "completed 30/35/50 minutes yields median 35 and three evidence ids"
    (let [observations [(observation observation-1 30)
                        (observation observation-2 35)
                        (observation observation-3 50)]
          summary (planning/estimate-summary observations)]
      (is (valid-estimate? summary))
      (is (= :known (:estimate/state summary)))
      (is (= :fictional/quick-print (:estimate/comparison summary)))
      (is (= 3 (:estimate/sample-count summary)))
      (is (= 35 (:estimate/median-minutes summary)))
      (is (= 30 (:estimate/min-minutes summary)))
      (is (= 50 (:estimate/max-minutes summary)))
      (is (= [observation-1 observation-2 observation-3]
             (:estimate/evidence-ids summary)))
      (is (= {:completed 3 :incomplete 0 :not-started 0 :missing 0}
             (:estimate/status-counts summary)))
      (is (= {:not-completed 0 :unverified-evidence 0 :missing-duration 0}
             (:estimate/exclusion-counts summary)))
      (is (= [] (:estimate/exclusions summary)))))
  (testing "incomplete, not-started, missing, unverified, and duration-less data are excluded"
    (let [observations [(observation observation-1 30)
                        (observation observation-2 35)
                        (observation observation-3 50)
                        (observation observation-4 45 {:observation/status :incomplete})
                        (observation observation-5 nil {:observation/status :not-started})
                        (observation observation-6 nil {:observation/status :missing})
                        (observation observation-7 40 {:observation/evidence-verified? false})
                        (observation observation-8 nil)]
          summary (planning/estimate-summary observations)]
      (is (= :known (:estimate/state summary)))
      (is (= 3 (:estimate/sample-count summary)))
      (is (= 35 (:estimate/median-minutes summary)))
      (is (= [observation-1 observation-2 observation-3]
             (:estimate/evidence-ids summary)))
      (is (= {:completed 5 :incomplete 1 :not-started 1 :missing 1}
             (:estimate/status-counts summary)))
      (is (= {:not-completed 3 :unverified-evidence 1 :missing-duration 1}
             (:estimate/exclusion-counts summary)))
      (is (= [observation-4 observation-5 observation-6 observation-7 observation-8]
             (mapv :observation/id (:estimate/exclusions summary))))
      (is (= [:not-completed :not-completed :not-completed
              :unverified-evidence :missing-duration]
             (mapv :estimate/reason (:estimate/exclusions summary))))))
  (testing "an even number of samples averages the two middle durations"
    (let [summary (planning/estimate-summary
                   [(observation observation-1 30)
                    (observation observation-2 35)
                    (observation observation-3 50)
                    (observation observation-4 60)])]
      (is (= 42.5 (:estimate/median-minutes summary)))))
  (testing "evidence ids are emitted in canonical order"
    (let [summary (planning/estimate-summary
                   [(observation observation-3 50)
                    (observation observation-1 30)
                    (observation observation-2 35)])]
      (is (= [observation-1 observation-2 observation-3]
             (:estimate/evidence-ids summary))))))

(deftest estimate-summary-without-samples-is-unknown
  (testing "no observations at all"
    (let [summary (planning/estimate-summary [])]
      (is (valid-estimate? summary))
      (is (= :unknown (:estimate/state summary)))
      (is (zero? (:estimate/sample-count summary)))
      (is (nil? (:estimate/median-minutes summary)))
      (is (nil? (:estimate/min-minutes summary)))
      (is (nil? (:estimate/max-minutes summary)))
      (is (= [] (:estimate/evidence-ids summary)))
      (is (nil? (:estimate/comparison summary)))
      (is (= [] (:estimate/exclusions summary)))))
  (testing "unverified or unfinished observations never become samples"
    (let [summary (planning/estimate-summary
                   [(observation observation-4 45 {:observation/status :incomplete})
                    (observation observation-5 60 {:observation/evidence-verified? false})])]
      (is (= :unknown (:estimate/state summary)))
      (is (zero? (:estimate/sample-count summary)))
      (is (= [] (:estimate/evidence-ids summary)))
      (is (= 2 (count (:estimate/exclusions summary))))
      (is (= :fictional/quick-print (:estimate/comparison summary))))))

(deftest estimate-input-errors
  (testing "mixed comparison conditions conflict"
    (let [result (planning/estimate-summary
                  [(observation observation-1 30)
                   (observation observation-2 35
                                {:observation/comparison :fictional/other})])]
      (is (valid-error-envelope? result))
      (is (= :qs/conflict (error-code result)))))
  (testing "malformed observations return invalid input"
    (let [result (planning/estimate-summary
                  [(assoc (observation observation-1 30) :observation/status :done)])]
      (is (valid-error-envelope? result))
      (is (= :qs/invalid-input (error-code result))))))
