(ns quicksilver.ttt.api-test
  (:require #?(:clj [clojure.test :refer [deftest is testing use-fixtures]]
               :cljs [cljs.test :refer-macros [deftest is testing]])
            #?(:clj [clojure.test.check.clojure-test :refer [defspec]]
               :cljs [clojure.test.check.clojure-test :refer-macros [defspec]])
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [malli.core :as m]
            #?(:clj [malli.instrument :as mi])
            [quicksilver.proto.api :as proto]
            [quicksilver.ttt.api :as ttt]))

#?(:clj
   (use-fixtures :once
     (fn [run-tests]
       (let [options {:filters [(mi/-filter-ns 'quicksilver.ttt.api)]}]
         (try
           (mi/instrument! options)
           (run-tests)
           (finally
             (mi/unstrument! options)))))))

(def ^:private base-time #inst "2026-12-24T00:00:00Z")
(def ^:private target #uuid "00000000-0000-4000-8000-000000000001")
(def ^:private valid-state? (m/validator ttt/ttt-state))
(def ^:private valid-fact? (m/validator ttt/ttt-fact))
(def ^:private valid-record? (m/validator ttt/ttt-record))
(def ^:private valid-state-rule? (m/validator ttt/state-rule))
(def ^:private valid-rule? (m/validator ttt/ttt-rule))
(def ^:private valid-rules? (m/validator ttt/ttt-rule-set))
(def ^:private valid-item? (m/validator ttt/janitor-item))
(def ^:private error-envelope? (m/validator proto/error-envelope))

(defn- day [offset]
  (let [millis (+ (inst-ms base-time) (* offset 86400000))]
    #?(:clj (java.util.Date. millis) :cljs (js/Date. millis))))

(defn- fact [state rule]
  {:ttt/target target :ttt/state state :ttt/rule rule
   :ttt/entered-at base-time :ttt/touched-at base-time})

(defn- error-code [result]
  (when (error-envelope? result) (get-in result [:error :code])))

(deftest closed-facts-can-restore-an-expired-snooze
  (let [active (fact :active :rule/effort)
        expired (assoc active :ttt/state :snoozed :ttt/until (day -1))
        indexed (assoc expired :ttt/due-at (day -1))]
    (is (every? valid-state? [:inbox :active :snoozed :sealed :archived]))
    (is (not (valid-state? :paused)))
    (is (valid-fact? active))
    (is (valid-fact? expired))
    (is (valid-record? indexed))
    (is (not (valid-fact? indexed)))
    (is (not (valid-record? (assoc expired :ttt/due-at nil))))
    (doseq [invalid [(assoc expired :ttt/until nil) (dissoc expired :ttt/until)
                     (assoc expired :ttt/state :sealed) (assoc expired :ttt/state :archived)
                     (assoc active :ttt/target (str target)) (assoc active :ttt/dwell-ms 100)
                     (assoc active :ttt/props {"not-a-keyword" :value})]]
      (is (not (valid-fact? invalid)) (pr-str invalid)))))

(deftest rules-are-keyed-by-rule-id-and-state
  (is (valid-rules? ttt/default-rules))
  (is (valid-rule? {:active {:on-until? false :immutable? true}}))
  (is (valid-state-rule? {:on-idle-days 1 :on-age-days 3650 :to :sealed}))
  (is (not (valid-rule? {:paused {}})))
  (is (not (valid-rules? {"effort" {}})))
  (doseq [invalid [{:on-idle-days 0 :to :active} {:on-age-days 3651 :to :active}
                   {:on-idle-days 1.5 :to :active} {:on-until? 1 :to :active}
                   {:on-idle-days 1} {:on-age-days 1} {:on-until? true}
                   {:to :paused} {:immutable? :yes} {:dwell-ms 100}]]
    (is (not (valid-state-rule? invalid)) (pr-str invalid))))

(deftest deadlines-use-the-earliest-applicable-trigger
  (let [active (assoc (fact :active :rule/custom) :ttt/touched-at (day 2) :ttt/until (day 9))
        rule {:on-idle-days 4 :on-age-days 7 :on-until? true :to :archived}
        due-for (fn [record state-rule]
                  (ttt/compute-due-at record {:rule/custom {(:ttt/state record) state-rule}}))]
    (is (= (day 6) (due-for active rule)))
    (is (= (day 5) (due-for active (assoc rule :on-age-days 5))))
    (is (= (day 3) (due-for (assoc active :ttt/until (day 3)) rule)))
    (is (nil? (due-for (dissoc active :ttt/until) {:on-until? true :to :archived})))
    (is (nil? (due-for active {:on-until? false})))
    (is (nil? (due-for active {:to :archived})))
    (is (nil? (ttt/compute-due-at active ttt/default-rules)))
    (doseq [state [:sealed :archived]]
      (is (nil? (due-for (fact state :rule/custom) rule)))))
  (testing "The built-in rules schedule effort, not manual idle; both resume snoozes"
    (doseq [[state idle-days] [[:inbox 30] [:active 90]]]
      (is (= (day idle-days) (ttt/compute-due-at (fact state :rule/effort) ttt/default-rules)))
      (is (nil? (ttt/compute-due-at (fact state :rule/manual) ttt/default-rules))))
    (doseq [rule [:rule/manual :rule/effort]]
      (let [expired (assoc (fact :snoozed rule) :ttt/until (day -1))]
        (is (= (day -1) (ttt/compute-due-at expired ttt/default-rules)))))))

(deftest set-validates-unqualified-input-and-initializes-both-clocks
  (let [input {:state :inbox :rule :rule/effort :props {:source :test}}
        result (ttt/plan-set target input base-time ttt/default-rules)]
    (is (= {:ok true :data (assoc (fact :inbox :rule/effort)
                                  :ttt/props {:source :test} :ttt/due-at (day 30))}
           result))
    (doseq [invalid [nil [] (dissoc input :rule) (dissoc input :state)
                     (assoc input :ttt/state :active) (assoc input :props {"source" :test})
                     (assoc input :rule :rule/missing) (assoc input :until nil)
                     (assoc input :state :snoozed) (assoc input :state :snoozed :until base-time)
                     (assoc input :state :snoozed :until (day -1))
                     (assoc input :state :sealed :until (day 1))]]
      (is (= :qs/invalid-input (error-code (ttt/plan-set target invalid base-time ttt/default-rules)))
          (pr-str invalid))))
  (let [snoozed {:state :snoozed :rule :rule/manual :until (day 1)}]
    (is (= {:ok true :data (assoc (fact :snoozed :rule/manual) :ttt/until (day 1) :ttt/due-at (day 1))}
           (ttt/plan-set target snoozed base-time ttt/default-rules))))
  (doseq [state [:active :sealed :archived]]
    (is (= {:ok true :data (fact state :rule/manual)}
           (ttt/plan-set target {:state state :rule :rule/manual} base-time ttt/default-rules)))))

(deftest transition-requires-unseal-and-preserves-unspecified-facts
  (let [sealed (assoc (fact :sealed :rule/effort) :ttt/props {:origin :planner})
        rules (assoc-in ttt/default-rules [:rule/effort :sealed :immutable?] false)
        now (day 2)
        reopened (ttt/plan-transition sealed {:to :active :unseal? true} now rules)
        replaced (ttt/plan-transition sealed {:to :active :unseal? true :rule :rule/manual :props {}} now rules)]
    (doseq [input [{:to :active} {:to :active :unseal? false}]]
      (is (= :qs/conflict (error-code (ttt/plan-transition sealed input now rules)))))
    (is (= {:ok true :data {:ttt/target target :ttt/state :active :ttt/rule :rule/effort
                            :ttt/props {:origin :planner} :ttt/entered-at now :ttt/touched-at now
                            :ttt/due-at (day 92)}}
           reopened))
    (is (= {:ok true :data {:ttt/target target :ttt/state :active :ttt/rule :rule/manual
                            :ttt/props {} :ttt/entered-at now :ttt/touched-at now}}
           replaced))
    (doseq [input [{:to :active :unseal? true :rule :rule/missing} {:to :active :unseal? :yes}]]
      (is (= :qs/invalid-input (error-code (ttt/plan-transition sealed input now rules)))))))

(deftest transitions-clear-terminal-reminders-and-require-a-fresh-snooze-time
  (let [snoozed (assoc (fact :snoozed :rule/effort) :ttt/until (day 10) :ttt/due-at (day 10))
        now (day 2)
        rules (reduce (fn [current state]
                        (assoc-in current [:rule/effort state] {:on-age-days 1 :to :active}))
                      ttt/default-rules [:sealed :archived])]
    (doseq [input [{:to :snoozed} {:to :snoozed :until (day 1)} {:to :snoozed :until now}]]
      (is (= :qs/invalid-input (error-code (ttt/plan-transition snoozed input now rules)))))
    (let [moved (:data (ttt/plan-transition snoozed {:to :snoozed :until (day 12)} now rules))]
      (is (= (day 12) (:ttt/until moved) (:ttt/due-at moved))))
    (doseq [state [:sealed :archived]]
      (is (= {:ok true :data {:ttt/target target :ttt/state state :ttt/rule :rule/effort
                              :ttt/entered-at now :ttt/touched-at now}}
             (ttt/plan-transition snoozed {:to state :until (day 20)} now rules))))
    (is (not (contains? (:data (ttt/plan-transition snoozed {:to :active} now rules)) :ttt/until)))))

(deftest touch-preserves-the-entry-clock-and-never-resumes-other-states
  (doseq [state [:inbox :active]]
    (let [record (assoc (fact state :rule/custom) :ttt/props {:source :test} :ttt/due-at (day 4))
          rules {:rule/custom {state {:on-idle-days 4 :on-age-days 5 :to :archived}}}]
      (is (= {:ok true :data (assoc record :ttt/touched-at (day 3) :ttt/due-at (day 5))}
             (ttt/plan-touch record (day 3) rules)))))
  (doseq [record [(fact :sealed :rule/effort) (fact :archived :rule/effort)
                  (assoc (fact :snoozed :rule/effort) :ttt/until (day 2))]]
    (is (= :qs/conflict (error-code (ttt/plan-touch record (day 3) ttt/default-rules))))))

(deftest janitor-rechecks-actual-deadlines-and-takes-one-hop
  (let [not-due (assoc (fact :active :rule/effort) :ttt/due-at (day -1))
        terminal (assoc (fact :archived :rule/effort) :ttt/due-at (day -1))
        inbox (assoc (fact :inbox :rule/effort) :ttt/due-at (day 31))
        snoozed (assoc (fact :snoozed :rule/effort) :ttt/until (day -100))
        entries (mapv (fn [record] {:record record}) [not-due snoozed terminal inbox])
        now (day 30)
        [resume archive :as items] (ttt/plan-janitor-tick entries now ttt/default-rules)]
    (is (= 2 (count items)))
    (is (every? valid-item? items))
    (is (= {:action :transition :from :snoozed :to :active :reason :until-reached
            :next-record {:ttt/target target :ttt/state :active :ttt/rule :rule/effort
                          :ttt/entered-at now :ttt/touched-at now :ttt/due-at (day 120)}}
           resume))
    (is (= {:action :transition :from :inbox :to :archived :reason :idle-expired
            :next-record {:ttt/target target :ttt/state :archived :ttt/rule :rule/effort
                          :ttt/entered-at now :ttt/touched-at now}}
           archive))
    (let [entry {:record (:next-record resume)}]
      (is (= [] (ttt/plan-janitor-tick [entry] (day 119) ttt/default-rules)))
      (is (= [:archived] (mapv :to (ttt/plan-janitor-tick [entry] (day 120) ttt/default-rules)))))))

(deftest janitor-extends-only-for-a-mention-that-moves-idle-past-now
  (let [record (assoc (fact :inbox :rule/effort) :ttt/due-at (day 30) :ttt/props {:keep :yes})
        tick (fn [mention]
               (first (ttt/plan-janitor-tick [{:record record :last-mention-at mention}]
                                             (day 31) ttt/default-rules)))]
    (is (= {:action :extend :reason :recent-mention
            :next-record (assoc record :ttt/touched-at (day 3) :ttt/due-at (day 33))}
           (tick (day 3))))
    (doseq [mention [nil (day -1) base-time (day 1)]]
      (let [{:keys [action reason to next-record]} (tick mention)]
        (is (= [:transition :idle-expired :archived] [action reason to]))
        (is (not (contains? next-record :ttt/due-at)))))))

(deftest janitor-prefers-hard-triggers-at-equal-deadlines
  (let [record (assoc (fact :active :rule/custom) :ttt/until (day 3))
        at (day 3)
        entry {:record record :last-mention-at at}
        tied {:on-idle-days 3 :on-age-days 3 :on-until? true :to :archived}
        tick (fn [state-rule]
               (first (ttt/plan-janitor-tick [entry] at {:rule/custom {:active state-rule}})))]
    (is (= [:transition :until-reached] ((juxt :action :reason) (tick tied))))
    (is (= [:transition :age-expired] ((juxt :action :reason) (tick (dissoc tied :on-until?)))))))

(def ^:private trigger-days (gen/one-of [(gen/return nil) (gen/choose 1 3650)]))

(defspec computed-deadline-is-the-minimum-of-applicable-candidates 150
  (prop/for-all [state (gen/elements [:inbox :active :sealed :archived])
                 touched (gen/choose 0 100)
                 until (gen/one-of [(gen/return nil) (gen/choose -20 5000)])
                 use-until? gen/boolean
                 age-days trigger-days
                 idle-days trigger-days]
                (let [terminal? (contains? #{:sealed :archived} state)
                      record (cond-> (assoc (fact state :rule/custom) :ttt/touched-at (day touched))
                               (and until (not terminal?)) (assoc :ttt/until (day until)))
                      rule (cond-> {:on-until? use-until? :to :archived}
                             age-days (assoc :on-age-days age-days)
                             idle-days (assoc :on-idle-days idle-days))
                      expected (keep identity [age-days (when idle-days (+ touched idle-days)) (when use-until? until)])]
                  (= (when (and (not terminal?) (seq expected)) (day (apply min expected)))
                     (ttt/compute-due-at record {:rule/custom {state rule}})))))

(defspec mention-extension-does-not-rewrite-a-hard-deadline 150
  (prop/for-all [idle-days (gen/choose 1 100)
                 age-days (gen/choose 1 100)]
                (let [rules {:rule/custom {:inbox {:on-age-days age-days :on-idle-days idle-days :to :archived}}}
                      record (fact :inbox :rule/custom)
                      now (day (max idle-days age-days))
                      [item :as plans] (ttt/plan-janitor-tick [{:record record :last-mention-at now}] now rules)
                      next-record (:next-record item)]
                  (and (= 1 (count plans))
                       (if (< idle-days age-days)
                         (let [follow-up (ttt/plan-janitor-tick [{:record next-record :last-mention-at now}] now rules)]
                           (and (= :extend (:action item))
                                (= now (:ttt/touched-at next-record))
                                (= base-time (:ttt/entered-at next-record))
                                (= (day age-days) (:ttt/due-at next-record))
                                (= [:age-expired] (mapv :reason follow-up))))
                         (and (= [:transition :age-expired :archived] ((juxt :action :reason :to) item))
                              (not (contains? next-record :ttt/due-at))))))))
