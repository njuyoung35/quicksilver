(ns quicksilver.horizon.api-test
  (:require #?(:clj [clojure.edn :as edn] :cljs [cljs.reader :as edn])
            #?(:clj [clojure.test :refer [deftest is testing use-fixtures]]
               :cljs [cljs.test :refer-macros [deftest is testing]])
            [malli.core :as m]
            #?(:clj [malli.instrument :as mi])
            [quicksilver.horizon.api :as horizon]))

#?(:clj
   (use-fixtures :once
     (fn [run-tests]
       (let [options {:filters [(mi/-filter-ns 'quicksilver.horizon.api)]}]
         (try
           (mi/instrument! options)
           (run-tests)
           (finally
             (mi/unstrument! options)))))))

(def ^:private now #inst "2026-12-24T12:00:00.000Z")
(def ^:private day-ms 86400000)
(def ^:private work (:lens/work horizon/default-lenses))
(def ^:private review (:lens/review horizon/default-lenses))
(def ^:private all (:lens/all horizon/default-lenses))
(def ^:private valid-facts? (m/validator horizon/entity-facts))
(def ^:private valid-when? (m/validator horizon/match-when))
(def ^:private valid-rule? (m/validator horizon/lens-rule))
(def ^:private valid-policy? (m/validator horizon/lens-policy))

(defn- at-ms [offset]
  #?(:clj (java.util.Date. (+ (inst-ms now) offset))
     :cljs (js/Date. (+ (inst-ms now) offset))))

(defn- at-days [offset]
  (at-ms (* day-ms offset)))

(defn- fixture-id [n]
  (let [text (str "00000000-0000-7000-8000-00000000000" n)]
    #?(:clj (parse-uuid text) :cljs (uuid text))))

(defn- facts
  ([n state] (facts n state 0))
  ([n state idle-days]
   (let [at (at-days (- idle-days))]
     {:entity/id (fixture-id n)
      :ttt/state state
      :ttt/entered-at at
      :ttt/touched-at at})))

(deftest schemas-accept-store-facts-and-edn-policies
  (let [base (facts 1 :snoozed)
        full (assoc base :ttt/rule :rule/effort :ttt/until (at-days 2) :ttt/due-at (at-days 2)
                    :facts/tags #{:project} :facts/last-mention-at (at-days -1)
                    :facts/mention-count-30d 1 :facts/display-sign "@work")]
    (is (valid-facts? base))
    (is (valid-facts? full))
    (doseq [invalid [(dissoc full :ttt/touched-at) (assoc full :entity/id "not-a-uuid")
                     (assoc full :ttt/state :paused) (assoc full :ttt/props {})
                     (assoc full :facts/tags [:project]) (assoc full :facts/mention-count-30d -1)
                     (assoc full :ttt/due-at nil)]]
      (is (not (valid-facts? invalid)) (str invalid))))
  (is (= #{:lens/work :lens/review :lens/all} (set (keys horizon/default-lenses))))
  (is (= horizon/default-lenses (edn/read-string (pr-str horizon/default-lenses))))
  (doseq [[id policy] horizon/default-lenses]
    (is (= id (:lens/id policy)))
    (is (valid-policy? policy))
    (is (every? valid-rule? (:lens/rules policy))))
  (is (valid-when? {}))
  (is (valid-when? {:due-in-days {:min -2 :max 0}}))
  (doseq [invalid [{:states #{:paused}} {:idle-days {:min 2 :max 1}} {:age-days {:min -1}}
                   {:unknown 0} {:due-in-days {:min 0.5}}]]
    (is (not (valid-when? invalid)) (str invalid))))

(deftest all-shows-five-distinct-baseline-tiers-without-overrides
  (let [states [:active :inbox :snoozed :sealed :archived]
        tiers [:focus :surface :horizon :reference :deep]
        inputs (map-indexed #(facts (inc %1) %2 90) states)
        {:keys [items summary]} (horizon/project-horizon (reverse inputs) now all)]
    (is (= (zipmap tiers (range 1 6)) horizon/tier-rank))
    (is (= states (mapv :ttt/state items)))
    (is (= tiers (mapv :tier items)))
    (is (= [1 2 3 4 5] (mapv :rank items)))
    (is (every? :visible? items))
    (is (every? (comp empty? :flags) items))
    (is (= {:lens-id :lens/all :total 5 :visible 5 :counts-by-tier (zipmap tiers (repeat 1))
            :focus-wip 1 :wip-max nil :wip-overflow? false :flagged-count 0}
           summary))))

(deftest active-idle-boundaries-sink-with-cooling-and-zombie-flags
  (doseq [[policy threshold] [[work 14] [review 10]]
          :let [base (facts 1 :active threshold)
                almost (assoc base :ttt/touched-at (at-ms (inc (* (- threshold) day-ms))))
                older (assoc base :ttt/touched-at (at-ms (dec (* (- threshold) day-ms))))]]
    (testing (str (:lens/id policy) " sinks only after completed days")
      (is (= [:focus #{} (dec threshold)]
             ((juxt :tier :flags :idle-days) (horizon/project-entity almost now policy))))
      (doseq [entry [base older (assoc base :facts/mention-count-30d 0)]]
        (is (= [:horizon #{:cooling :zombie} threshold]
               ((juxt :tier :flags :idle-days) (horizon/project-entity entry now policy)))))
      (is (= [:horizon #{:cooling}]
             ((juxt :tier :flags)
              (horizon/project-entity (assoc base :facts/mention-count-30d 1) now policy)))))))

(deftest work-stale-inbox-tracks-state-age-not-idle
  (let [base (facts 1 :inbox)
        boundary (* -3 day-ms)]
    (doseq [[entered-at expected-age flags] [[(at-ms (inc boundary)) 2 #{}]
                                             [(at-ms boundary) 3 #{:stale}]
                                             [(at-ms (dec boundary)) 3 #{:stale}]]]
      (let [row (horizon/project-entity (assoc base :ttt/entered-at entered-at) now work)]
        (is (= [:surface expected-age 0 flags] ((juxt :tier :age-days :idle-days :flags) row)))))
    (is (= [:surface #{:needs-triage}]
           ((juxt :tier :flags) (horizon/project-entity base now review))))))

(deftest latest-mention-protects-idle-and-future-times-clamp-elapsed-days
  (let [base (facts 1 :active 18)
        touched (:ttt/touched-at base)
        mention (at-ms (- (+ day-ms (quot day-ms 2))))
        row (horizon/project-entity (assoc base :facts/last-mention-at mention) now work)]
    (is (= [mention touched 1 18 :focus #{}]
           ((juxt :effective-touched-at :ttt/touched-at :idle-days :age-days :tier :flags) row)))
    (doseq [earlier-or-equal [(at-days -20) touched]]
      (let [view (horizon/project-entity (assoc base :facts/last-mention-at earlier-or-equal) now work)]
        (is (= [touched 18 :horizon #{:cooling :zombie}]
               ((juxt :effective-touched-at :idle-days :tier :flags) view)))))
    (let [future-at (at-ms 1)
          future-mentioned (assoc base :facts/last-mention-at future-at)
          future-touched (assoc base :ttt/entered-at future-at :ttt/touched-at future-at)
          mention-view (horizon/project-entity future-mentioned now work)
          touch-view (horizon/project-entity future-touched now work)]
      (is (= [future-at 0 18 :focus] ((juxt :effective-touched-at :idle-days :age-days :tier) mention-view)))
      (is (= [future-at 0 0 :focus] ((juxt :effective-touched-at :idle-days :age-days :tier) touch-view))))))

(deftest review-due-window-keeps-zero-and-excludes-even-a-millisecond-outside
  (let [base (facts 1 :snoozed 20)
        week (* 7 day-ms)]
    (doseq [[offset expiring?] [[-1 false] [0 true] [1 true] [(dec week) true] [week true] [(inc week) false]]]
      (let [row (horizon/project-entity (assoc base :ttt/due-at (at-ms offset)) now review)]
        (is (= (if expiring? [:focus #{:expiring-soon}] [:horizon #{}])
               ((juxt :tier :flags) row)) (str offset))))
    (doseq [[offset expected] [[(- (quot day-ms 2)) -0.5] [0 0.0] [(quot day-ms 2) 0.5] [week 7.0]]]
      (is (= expected (:due-in-days (horizon/project-entity (assoc base :ttt/due-at (at-ms offset)) now review)))))
    (let [unscheduled (horizon/project-entity (assoc base :ttt/until now) now review)]
      (is (= [:horizon #{} nil] ((juxt :tier :flags :due-in-days) unscheduled))))
    (is (= [:focus #{:expiring-soon :needs-triage}]
           ((juxt :tier :flags) (horizon/project-entity (assoc (facts 1 :inbox 10) :ttt/due-at now) now review))))
    (is (= [:focus #{:expiring-soon}]
           ((juxt :tier :flags) (horizon/project-entity (assoc (facts 1 :active 10) :ttt/due-at now) now review))))))

(deftest custom-conditions-are-conjunctive-and-first-match-wins
  (let [policy {:lens/id :lens/custom :lens/desc "Example" :lens/show #{:surface}
                :lens/default :deep
                :lens/rules [{:when {:states #{:active} :rule :rule/effort :tags-all #{:project :team}
                                     :idle-days {:max 2} :age-days {:min 7 :max 7}
                                     :due-in-days {:min -1 :max 1} :mention-count-30d {:min 2}}
                              :tier :surface :flags #{:priority}}
                             {:when {:states #{:active}} :tier :reference :flags #{:fallback}}]}
        base (assoc (facts 1 :active 2) :ttt/entered-at (at-days -7) :ttt/rule :rule/effort
                    :ttt/due-at (at-days -1) :facts/mention-count-30d 2 :facts/tags #{:project :team :notes})
        decision (juxt :tier :flags :visible?)]
    (is (= [:surface #{:priority} true] (decision (horizon/project-entity base now policy))))
    (doseq [nonmatch [(dissoc base :ttt/rule) (assoc base :facts/tags #{:project})
                      (assoc base :ttt/touched-at (at-days -3)) (assoc base :ttt/entered-at (at-days -8))
                      (dissoc base :ttt/due-at) (assoc base :ttt/due-at (at-days 2))
                      (assoc base :facts/mention-count-30d 1)]]
      (is (= [:reference #{:fallback} false] (decision (horizon/project-entity nonmatch now policy))) (str nonmatch)))
    (is (= [:reference #{:fallback} false]
           (decision (horizon/project-entity base now (update policy :lens/rules (comp vec reverse))))))
    (is (= [:deep #{} false]
           (decision (horizon/project-entity (assoc base :ttt/state :archived) now policy))))))

(deftest horizon-filters-and-sorts-with-an-unfiltered-wip-summary
  (let [a (assoc (facts 1 :active 1) :ttt/touched-at (at-ms (dec (- day-ms))))
        b (facts 2 :active 1)
        c (facts 3 :active)
        d (facts 4 :active 2)
        e (facts 5 :active 14)
        f (facts 6 :inbox 3)
        g (facts 7 :snoozed)
        h (facts 8 :sealed)
        i (facts 9 :archived)
        input [i g f d h e b c a]
        visible (horizon/project-horizon input now work)
        unfiltered (horizon/project-horizon input now work {:include-hidden? true})]
    (is (= (mapv fixture-id [3 1 2 4 6 7 5]) (mapv :entity/id (:items visible))))
    (is (= (mapv fixture-id [3 1 2 4 6 7 5 8 9]) (mapv :entity/id (:items unfiltered))))
    (is (every? :visible? (:items visible)))
    (is (= [false false] (mapv :visible? (take-last 2 (:items unfiltered)))))
    (is (= visible (horizon/project-horizon input now work {:include-hidden? false})))
    (is (= unfiltered (horizon/project-horizon (reverse input) now work {:include-hidden? true})))
    (is (= unfiltered (horizon/project-horizon (set input) now work {:include-hidden? true})))
    (is (= unfiltered (edn/read-string (pr-str unfiltered))))
    (is (= {:lens-id :lens/work :total 9 :visible 7
            :counts-by-tier {:focus 4 :surface 1 :horizon 2 :reference 1 :deep 1}
            :focus-wip 4 :wip-max 3 :wip-overflow? true :flagged-count 2}
           (:summary visible) (:summary unfiltered)))
    (is (false? (get-in (horizon/project-horizon [a b c e] now work) [:summary :wip-overflow?])))
    (let [hidden (horizon/project-horizon [a e] now (assoc work :lens/show #{}))]
      (is (= [] (:items hidden)))
      (is (= [0 1 1] ((juxt :visible :focus-wip :flagged-count) (:summary hidden)))))
    (is (= (mapv fixture-id [6 8])
           (mapv :entity/id (:items (horizon/project-horizon [f h i] now review)))))))

(deftest empty-horizon-has-a-total-summary
  (is (= {:items []
          :summary {:lens-id :lens/review :total 0 :visible 0
                    :counts-by-tier {:focus 0 :surface 0 :horizon 0 :reference 0 :deep 0}
                    :focus-wip 0 :wip-max nil :wip-overflow? false :flagged-count 0}}
         (horizon/project-horizon [] now review nil))))

#?(:clj
   (deftest jvm-instants-are-projected-as-edn-millisecond-instants
     (let [instant (java.time.Instant/parse "2026-12-24T09:30:00.123456Z")
           date #inst "2026-12-24T09:30:00.123Z"
           base (assoc (facts 1 :active) :ttt/entered-at instant :ttt/touched-at instant)
           projected (horizon/project-entity base now work)]
       (is (= [date date date] ((juxt :ttt/entered-at :ttt/touched-at :effective-touched-at) projected)))
       (is (= instant (:ttt/touched-at base)))
       (is (= projected (edn/read-string (pr-str projected)))))))
