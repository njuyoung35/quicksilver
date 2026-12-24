(ns quicksilver.evt.api-test
  (:require #?(:clj [clojure.test :refer [deftest is testing use-fixtures]]
               :cljs [cljs.test :refer-macros [deftest is testing]])
            #?(:clj [clojure.test.check.clojure-test :refer [defspec]]
               :cljs [clojure.test.check.clojure-test :refer-macros [defspec]])
            [clojure.string :as str]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [malli.core :as m]
            #?(:clj [malli.instrument :as mi])
            [quicksilver.evt.api :as evt]
            [quicksilver.id.api :as id]
            [quicksilver.proto.api :as proto]))

#?(:clj
   (use-fixtures :once
     (fn [run-tests]
       (let [options {:filters [(mi/-filter-ns 'quicksilver.evt.api)]}]
         (try
           (mi/instrument! options)
           (run-tests)
           (finally
             (mi/unstrument! options)))))))

(def ^:private base-time #inst "2026-12-24T00:00:00Z")

(defn- date-at-ms [millis]
  #?(:clj (java.util.Date. millis) :cljs (js/Date. millis)))

(defn- day [offset]
  (date-at-ms (+ (inst-ms base-time) (* offset 86400000))))

(defn- fixture-id [index]
  (let [text (str "00000000-0000-7000-8000-0000000000" (quot index 10) (rem index 10))]
    #?(:clj (parse-uuid text) :cljs (uuid text))))

(def ^:private id-1 (fixture-id 1))
(def ^:private id-2 (fixture-id 2))
(def ^:private id-3 (fixture-id 3))
(def ^:private id-4 (fixture-id 4))
(def ^:private id-5 (fixture-id 5))
(def ^:private id-6 (fixture-id 6))
(def ^:private id-7 (fixture-id 7))
(def ^:private id-8 (fixture-id 8))
(def ^:private id-9 (fixture-id 9))

(def ^:private valid-kind? (m/validator evt/evt-kind))
(def ^:private valid-archive-mode? (m/validator evt/archive-mode))
(def ^:private valid-evt? (m/validator evt/evt))
(def ^:private valid-input? (m/validator evt/evt-input))
(def ^:private valid-rule? (m/validator evt/evt-retention-rule))
(def ^:private valid-policy? (m/validator evt/evt-policy-table))
(def ^:private valid-normalization? (m/validator evt/evt-normalization))
(def ^:private valid-gc-report? (m/validator evt/evt-gc-report))
(def ^:private error-envelope? (m/validator proto/error-envelope))

(defn- event-input [kind overrides]
  (merge {:evt/kind kind :evt/source "tests" :evt/summary "test event"} overrides))

(defn- make-event [event-id kind at]
  {:evt/id event-id
   :evt/at at
   :evt/sys-at at
   :evt/kind kind
   :evt/source "test"
   :evt/summary "test event"})

(defn- normalized [input options]
  (:data (evt/normalize-evt input options)))

(defn- error-code [result]
  (when (error-envelope? result)
    (get-in result [:error :code])))

(defn- v7-time-ms [identifier]
  (let [hex (str/replace (str identifier) "-" "")]
    #?(:clj (Long/parseLong (subs hex 0 12) 16)
       :cljs (js/parseInt (subs hex 0 12) 16))))

(defn- gc-counts-agree? [report]
  (= (:scanned report)
     (+ (:keep-count report)
        (:protected-by-pin report)
        (:protected-by-ref report)
        (:archive-required report)
        (count (:delete-ids report)))))

(defn- expected-expired? [event rule now-ms]
  (if-some [days (:retain-days rule)]
    (<= (+ (inst-ms (:evt/at event)) (* days 86400000)) now-ms)
    false))

(defn- expected-disposition [event protected-ids allow-purge? now-ms]
  (let [rule (evt/resolve-policy (:evt/kind event) evt/default-policy)]
    (cond
      (true? (:evt/pinned? event)) :protected-pin
      (contains? protected-ids (:evt/id event)) :protected-ref
      (not (expected-expired? event rule now-ms)) :keep
      (= :zst (:archive rule)) (if (true? allow-purge?) :delete :archive-required)
      :else :delete)))

(deftest evt-kind-requires-a-namespace
  (is (valid-kind? :ops/ttt-tick))
  (is (valid-kind? :sim/run-finished))
  (is (valid-kind? :ingest/git-commit))
  (is (valid-kind? :diag/sil-crash))
  (doseq [invalid [:ops :default nil "ops/ttt-tick" 42]]
    (is (not (valid-kind? invalid)) (pr-str invalid))))

(deftest evt-schemas-are-closed-and-strict
  (let [input (event-input :diag/sil-crash {})
        full-input (assoc input
                          :evt/id id-1
                          :evt/dedupe-key "crash-1"
                          :evt/at (day -1)
                          :evt/refs #{id-2}
                          :evt/run id-3
                          :evt/pinned? true
                          :evt/props {:source :test})
        full-evt (assoc (make-event id-1 :diag/sil-crash base-time)
                        :evt/refs #{id-2}
                        :evt/run id-3
                        :evt/pinned? true
                        :evt/props {:source :test})]
    (is (valid-input? input))
    (is (valid-input? full-input))
    (is (valid-evt? full-evt))
    (is (valid-evt? (assoc full-evt :evt/refs #{})))
    (doseq [invalid [nil []
                     (dissoc input :evt/kind)
                     (dissoc input :evt/source)
                     (dissoc input :evt/summary)
                     (assoc input :evt/kind :sil-crash)
                     (assoc input :evt/source " ")
                     (assoc input :evt/summary "")
                     (assoc input :evt/at "2026-12-24T00:00:00Z")
                     (assoc input :evt/id (str id-1))
                     (assoc input :evt/dedupe-key " ")
                     (assoc input :evt/refs [id-2])
                     (assoc input :evt/refs #{:not-a-uuid})
                     (assoc input :evt/refs nil)
                     (assoc input :evt/run (str id-3))
                     (assoc input :evt/pinned? :yes)
                     (assoc input :evt/props {"source" :test})
                     (assoc input :evt/sys-at base-time)
                     (assoc input :evt/extra true)]]
      (is (not (valid-input? invalid)) (pr-str invalid)))
    (doseq [invalid [(dissoc full-evt :evt/id)
                     (dissoc full-evt :evt/at)
                     (dissoc full-evt :evt/sys-at)
                     (dissoc full-evt :evt/kind)
                     (dissoc full-evt :evt/source)
                     (dissoc full-evt :evt/summary)
                     (assoc full-evt :evt/id (str id-1))
                     (assoc full-evt :evt/sys-at "now")
                     (assoc full-evt :evt/kind :sil-crash)
                     (assoc full-evt :evt/source "")
                     (assoc full-evt :evt/summary " ")
                     (assoc full-evt :evt/refs [id-2])
                     (assoc full-evt :evt/run (str id-3))
                     (assoc full-evt :evt/pinned? 1)
                     (assoc full-evt :evt/props {"source" :test})
                     (assoc full-evt :evt/dedupe-key "crash-1")
                     (assoc full-evt :evt/extra true)]]
      (is (not (valid-evt? invalid)) (pr-str invalid)))))

(deftest normalization-defaults-to-injected-time-and-identifier
  (let [input (event-input :diag/sil-crash {})
        result (evt/normalize-evt input {:now base-time :new-id id-1})]
    (is (= {:ok true
            :data {:evt/id id-1
                   :evt/at base-time
                   :evt/sys-at base-time
                   :evt/kind :diag/sil-crash
                   :evt/source "tests"
                   :evt/summary "test event"}}
           result))
    (is (valid-normalization? result))
    (is (valid-evt? (:data result)))))

(deftest normalization-preserves-explicit-fields-and-drops-transient-keys
  (let [input (assoc (event-input :ops/ttt-tick {:evt/id id-2
                                                 :evt/at (day -1)
                                                 :evt/dedupe-key "tick-1"})
                     :evt/refs #{id-3 id-4}
                     :evt/run id-5
                     :evt/pinned? false
                     :evt/props {:source :test})
        result (normalized input {:now base-time :new-id id-1})]
    (is (= id-2 (:evt/id result)))
    (is (= (day -1) (:evt/at result)))
    (is (= base-time (:evt/sys-at result)))
    (is (= #{id-3 id-4} (:evt/refs result)))
    (is (= id-5 (:evt/run result)))
    (is (false? (:evt/pinned? result)))
    (is (= {:source :test} (:evt/props result)))
    (is (not (contains? result :evt/dedupe-key)))
    (is (valid-evt? result)))
  (let [result (normalized (assoc (event-input :diag/sil-crash {}) :evt/refs #{})
                           {:now base-time :new-id id-1})]
    (is (not (contains? result :evt/refs)))
    (is (valid-evt? result))))

(deftest dedupe-ids-are-deterministic-and-follow-id-precedence
  (let [input (assoc (event-input :diag/sil-crash {}) :evt/dedupe-key "crash-1")
        options {:now base-time}
        expected (id/uuid-v5 evt/dedupe-namespace-uuid "diag/sil-crash|tests|crash-1")
        deduped (normalized input options)
        later (normalized input (assoc options :now (day 1) :new-id (fixture-id 9)))]
    (is (= expected (:evt/id deduped) (:evt/id later)))
    (is (uuid? (:evt/id deduped)))
    (is (not (contains? deduped :evt/dedupe-key)))
    (is (not= expected (:evt/id (normalized (assoc input :evt/source "other") options))))
    (is (not= expected (:evt/id (normalized (assoc input :evt/dedupe-key "crash-2") options))))
    (is (not= expected (:evt/id (normalized (assoc input :evt/kind :ops/ttt-tick) options))))
    (is (= id-5 (:evt/id (normalized (assoc input :evt/id id-5)
                                     (assoc options :new-id id-6)))))
    (is (= id-7 (:evt/id (normalized (event-input :sim/run-finished {})
                                     {:now base-time :new-id id-7}))))
    (is (= id-8 (:evt/id (normalized (event-input :sim/run-finished {})
                                     {:now base-time :new-id (fn [] id-8)})))))
  (let [result (normalized (event-input :sim/run-finished {}) {:now base-time})]
    (is (uuid? (:evt/id result)))
    (is (= \7 (nth (str (:evt/id result)) 14)))
    (is (= (inst-ms base-time) (v7-time-ms (:evt/id result))))))

(deftest dedupe-namespace-is-stable
  (is (uuid? evt/dedupe-namespace-uuid))
  (is (= evt/dedupe-namespace-uuid evt/dedupe-namespace))
  (is (= #uuid "3bbf0279-cfc9-5719-b82f-e57e9525af21" evt/dedupe-namespace-uuid)))

(deftest normalization-returns-domain-errors-for-raw-input
  (let [input (event-input :diag/sil-crash {})
        invalid-inputs [nil []
                        (dissoc input :evt/kind)
                        (dissoc input :evt/source)
                        (dissoc input :evt/summary)
                        (assoc input :evt/kind :sil-crash)
                        (assoc input :evt/source " ")
                        (assoc input :evt/summary "")
                        (assoc input :evt/at "2026-12-24T00:00:00Z")
                        (assoc input :evt/id (str id-1))
                        (assoc input :evt/dedupe-key " ")
                        (assoc input :evt/refs [id-2])
                        (assoc input :evt/sys-at base-time)
                        (assoc input :evt/extra true)]]
    (doseq [invalid invalid-inputs]
      (let [result (evt/normalize-evt invalid {:now base-time})]
        (is (= :qs/invalid-input (error-code result)) (pr-str invalid))
        (is (error-envelope? result) (pr-str invalid))
        (is (contains? (get-in result [:error :details]) :validation)
            (pr-str invalid)))))
  (testing "invalid injected time and identifier fallback"
    (let [input (event-input :diag/sil-crash {})]
      (doseq [options [nil
                       {}
                       {:now "not-an-instant"}
                       {:now base-time :new-id "not-a-uuid"}
                       {:now base-time :new-id (fn [] "not-a-uuid")}
                       {:now base-time :new-id (fn [] nil)}]]
        (let [result (evt/normalize-evt input options)]
          (is (= :qs/invalid-input (error-code result)) (pr-str options))
          (is (error-envelope? result) (pr-str options))))))
  (let [result (evt/normalize-evt (event-input :diag/sil-crash {})
                                  {:now #inst "1969-12-31T23:59:59Z"})]
    (is (= :qs/invalid-input (error-code result)))
    (is (= :now (get-in result [:error :details :field]))))
  (testing "an explicit id does not need the UUIDv7 fallback time range"
    (is (= id-1 (:evt/id (normalized (event-input :diag/sil-crash {:evt/id id-1})
                                     {:now #inst "1969-12-31T23:59:59Z"}))))))

(deftest sort-events-uses-the-full-deterministic-key
  (let [e1 (make-event id-1 :diag/a (day 1))
        e2 (assoc (make-event id-2 :diag/a (day 1)) :evt/sys-at (day 0))
        e3 (make-event id-3 :diag/a (day 1))
        e4 (make-event id-4 :diag/a (day 0))
        sorted (evt/sort-events [e3 e1 e4 e2])]
    (is (= [e4 e2 e1 e3] sorted))
    (is (= [] (evt/sort-events [])))
    (is (= sorted (evt/sort-events sorted)))))

(deftest default-policy-matches-the-contract
  (is (= {:ops/* {:archive :zst :retain-days 365}
          :sim/* {:archive :zst :retain-days nil}
          :ingest/* {:archive :none :retain-days 180}
          :diag/* {:archive :none :retain-days 30}
          :default {:archive :none :retain-days 90}}
         evt/default-policy))
  (is (valid-policy? evt/default-policy))
  (is (every? valid-rule? (vals evt/default-policy))))

(deftest retention-policy-schemas-and-resolution-priority
  (is (valid-archive-mode? :zst))
  (is (valid-archive-mode? :none))
  (is (not (valid-archive-mode? :zip)))
  (doseq [valid [{:archive :zst}
                 {:archive :none :retain-days nil}
                 {:archive :zst :retain-days 1}
                 {:archive :zst :retain-days 3650}]]
    (is (valid-rule? valid) (pr-str valid)))
  (doseq [invalid [{}
                   {:archive :zip}
                   {:archive :zst :retain-days 0}
                   {:archive :zst :retain-days 3651}
                   {:archive :zst :retain-days 1.5}
                   {:archive :zst :retain-days "30"}
                   {:archive :zst :extra true}]]
    (is (not (valid-rule? invalid)) (pr-str invalid)))
  (is (not (valid-policy? {:ops/* {:archive :zst :retain-days 1} :bad-key 7})))
  (is (not (valid-policy? {"ops/*" {:archive :zst :retain-days 1}})))
  (let [policy {:ops/* {:archive :zst :retain-days 1}
                :ops/ttt-tick {:archive :none :retain-days 2}
                :default {:archive :zst :retain-days 3}}]
    (is (= {:archive :none :retain-days 2} (evt/resolve-policy :ops/ttt-tick policy)))
    (is (= {:archive :zst :retain-days 1} (evt/resolve-policy :ops/other policy)))
    (is (= {:archive :zst :retain-days 3} (evt/resolve-policy :misc/other policy)))
    (is (nil? (evt/resolve-policy :misc/other {:ops/* {:archive :zst :retain-days 1}}))))
  (testing "built-in defaults"
    (is (= {:archive :zst :retain-days 365} (evt/resolve-policy :ops/ttt-tick evt/default-policy)))
    (is (= {:archive :zst :retain-days nil} (evt/resolve-policy :sim/run-finished evt/default-policy)))
    (is (= {:archive :none :retain-days 180} (evt/resolve-policy :ingest/git-commit evt/default-policy)))
    (is (= {:archive :none :retain-days 30} (evt/resolve-policy :diag/sil-crash evt/default-policy)))
    (is (= {:archive :none :retain-days 90} (evt/resolve-policy :misc/unknown evt/default-policy)))))

(deftest gc-plan-classifies-expiry-and-protection
  (let [events [(make-event id-1 :diag/expired (day -40))
                (make-event id-2 :diag/fresh (day -29))
                (assoc (make-event id-3 :diag/pinned (day -40)) :evt/pinned? true)
                (make-event id-4 :diag/protected (day -40))
                (make-event id-5 :ops/expired (day -1000))
                (make-event id-6 :ops/fresh (day -1))
                (make-event id-7 :sim/forever (day -5000))
                (make-event id-8 :ingest/expired (day -200))
                (make-event id-9 :misc/expired (day -100))]
        ordered [[id-7 :keep]
                 [id-5 :archive-required]
                 [id-8 :delete]
                 [id-9 :delete]
                 [id-1 :delete]
                 [id-3 :protected-pin]
                 [id-4 :protected-ref]
                 [id-2 :keep]
                 [id-6 :keep]]
        report (evt/plan-evt-gc events {:now base-time :protected-ids #{id-4}})]
    (is (valid-gc-report? report))
    (is (= base-time (:now report)))
    (is (= 9 (:scanned report)))
    (is (= 3 (:keep-count report)))
    (is (= 1 (:protected-by-pin report)))
    (is (= 1 (:protected-by-ref report)))
    (is (= 1 (:archive-required report)))
    (is (= ordered (mapv (juxt :evt-id :disposition) (:items report))))
    (is (= [id-8 id-9 id-1] (:delete-ids report)))
    (is (= {id-7 nil
            id-5 (day -635)
            id-8 (day -20)
            id-9 (day -10)
            id-1 (day -10)
            id-3 (day -10)
            id-4 (day -10)
            id-2 (day 1)
            id-6 (day 364)}
           (into {} (map (juxt :evt-id :expires-at)) (:items report))))
    (is (every? #(contains? % :expires-at) (:items report)))
    (is (gc-counts-agree? report))))

(deftest gc-purge-option-never-overrides-protection
  (let [events [(assoc (make-event id-1 :ops/pinned (day -400)) :evt/pinned? true)
                (make-event id-2 :ops/protected (day -400))
                (make-event id-3 :ops/plain (day -400))
                (assoc (make-event id-4 :diag/fresh-pinned (day -1)) :evt/pinned? true)
                (make-event id-5 :diag/fresh-protected (day -1))
                (assoc (make-event id-6 :diag/pinned-and-protected (day -400)) :evt/pinned? true)
                (make-event id-7 :diag/expired-protected (day -400))]
        protected #{id-2 id-5 id-6 id-7}
        safe (evt/plan-evt-gc events {:now base-time :protected-ids protected})
        purged (evt/plan-evt-gc events {:now base-time
                                        :protected-ids protected
                                        :allow-purge-archived? true})]
    (is (= [id-1 id-2 id-3 id-6 id-7 id-4 id-5]
           (mapv :evt-id (:items safe))))
    (is (= [:protected-pin :protected-ref :archive-required :protected-pin
            :protected-ref :protected-pin :protected-ref]
           (mapv :disposition (:items safe))))
    (is (= [] (:delete-ids safe)))
    (is (= 1 (:archive-required safe)))
    (is (= [:protected-pin :protected-ref :delete :protected-pin
            :protected-ref :protected-pin :protected-ref]
           (mapv :disposition (:items purged))))
    (is (= [id-3] (:delete-ids purged)))
    (is (zero? (:archive-required purged)))
    (is (gc-counts-agree? safe))
    (is (gc-counts-agree? purged))))

(deftest gc-expiry-boundary-and-string-protected-ids
  (let [events [(make-event id-1 :diag/exact (day 0))
                (make-event id-2 :diag/after (date-at-ms (inc (inst-ms (day 0)))))
                (make-event id-3 :sim/forever (day -100000))
                (make-event id-4 :diag/string-protected (day 0))]
        report (evt/plan-evt-gc events {:now (day 30)
                                        :protected-ids #{(str id-4)}
                                        :allow-purge-archived? true})
        by-id (into {} (map (juxt :evt-id :disposition)) (:items report))]
    (is (= [id-3 id-1 id-4 id-2] (mapv :evt-id (:items report))))
    (is (= :delete (by-id id-1)))
    (is (= :keep (by-id id-2)))
    (is (= :keep (by-id id-3)))
    (is (= :protected-ref (by-id id-4)))
    (is (= [id-1] (:delete-ids report)))
    (is (valid-gc-report? report))))

(deftest gc-uses-provided-policy-before-default-policy
  (let [policy {:ops/* {:archive :zst :retain-days 100}
                :ops/short {:archive :none :retain-days 10}
                :default {:archive :none :retain-days 30}}
        events [(make-event id-1 :ops/short (day -20))
                (make-event id-2 :ops/other (day -20))
                (make-event id-3 :misc/x (day -40))]
        report (evt/plan-evt-gc events {:now base-time :policy policy})]
    (is (= {id-1 :delete
            id-2 :keep
            id-3 :delete}
           (into {} (map (juxt :evt-id :disposition)) (:items report))))))

(deftest gc-empty-plan-is-well-formed
  (is (= {:now base-time
          :scanned 0
          :keep-count 0
          :protected-by-pin 0
          :protected-by-ref 0
          :archive-required 0
          :delete-ids []
          :items []}
         (evt/plan-evt-gc [] {:now base-time}))))

(def ^:private kind-gen
  (gen/fmap (fn [[kind-namespace kind-name]] (keyword kind-namespace kind-name))
            (gen/tuple (gen/elements ["ops" "sim" "ingest" "diag" "misc"])
                       (gen/elements ["tick" "run" "event"]))))

(def ^:private token-gen
  (gen/fmap (fn [value] (str "token-" value)) (gen/choose 0 1000)))

(def ^:private gc-kind-gen
  (gen/elements [:diag/tick :ops/tick :sim/tick :ingest/tick :misc/tick]))

(def ^:private gc-spec-gen
  (gen/tuple gc-kind-gen (gen/choose -500 100) gen/boolean gen/boolean))

(defspec dedupe-ids-are-deterministic 150
  (prop/for-all [kind kind-gen
                 source token-gen
                 dedupe-key token-gen
                 offset (gen/choose -100 100)]
                (let [input {:evt/kind kind
                             :evt/source source
                             :evt/summary "summary"
                             :evt/dedupe-key dedupe-key}
                      first-result (evt/normalize-evt input {:now (day offset)})
                      later-result (evt/normalize-evt input {:now (day (inc offset))})
                      first-event (:data first-result)
                      later-event (:data later-result)
                      expected (id/uuid-v5
                                evt/dedupe-namespace-uuid
                                (str (namespace kind) "/" (name kind)
                                     "|" source "|" dedupe-key))]
                  (and (= expected (:evt/id first-event) (:evt/id later-event))
                       (not (contains? first-event :evt/dedupe-key))
                       (not (contains? later-event :evt/dedupe-key))
                       (valid-evt? first-event)
                       (valid-normalization? first-result)))))

(defspec policy-resolution-selects-the-most-specific-rule 150
  (prop/for-all [kind kind-gen
                 exact? gen/boolean
                 wildcard? gen/boolean]
                (let [exact-rule {:archive :zst :retain-days 11}
                      wildcard-rule {:archive :none :retain-days 22}
                      default-rule {:archive :zst :retain-days 33}
                      policy (cond-> {:default default-rule}
                               exact? (assoc kind exact-rule)
                               wildcard? (assoc (keyword (namespace kind) "*") wildcard-rule))
                      expected (cond exact? exact-rule
                                     wildcard? wildcard-rule
                                     :else default-rule)]
                  (= expected (evt/resolve-policy kind policy)))))

(defspec gc-protects-pins-and-references-and-keeps-counts-honest 150
  (prop/for-all [specs (gen/vector gc-spec-gen 0 8)
                 allow-purge? gen/boolean]
                (let [events (vec (map-indexed
                                   (fn [index [kind offset pinned?]]
                                     (assoc (make-event (fixture-id (inc index)) kind (day offset))
                                            :evt/pinned? pinned?))
                                   specs))
                      protected-ids (into #{}
                                          (keep-indexed
                                           (fn [index [_ _ _ referenced?]]
                                             (when referenced? (fixture-id (inc index)))))
                                          specs)
                      report (evt/plan-evt-gc events
                                              {:now base-time
                                               :protected-ids protected-ids
                                               :allow-purge-archived? allow-purge?})
                      now-ms (inst-ms base-time)
                      sorted (evt/sort-events events)
                      expected (mapv (fn [event]
                                       [(:evt/id event)
                                        (expected-disposition event protected-ids allow-purge? now-ms)])
                                     sorted)
                      expected-delete-ids (into []
                                                (comp (filter (fn [[_ disposition]]
                                                                (= :delete disposition)))
                                                      (map first))
                                                expected)]
                  (and (valid-gc-report? report)
                       (= base-time (:now report))
                       (= (count events) (:scanned report))
                       (= expected (mapv (juxt :evt-id :disposition) (:items report)))
                       (= expected-delete-ids (:delete-ids report))
                       (= (:scanned report)
                          (+ (:keep-count report)
                             (:protected-by-pin report)
                             (:protected-by-ref report)
                             (:archive-required report)
                             (count (:delete-ids report))))
                       (every? (fn [{:keys [evt-id disposition]}]
                                 (or (not (contains? protected-ids evt-id))
                                     (not= :delete disposition)))
                               (:items report))
                       (every? (fn [event]
                                 (let [item (first (filter #(= (:evt-id %) (:evt/id event))
                                                           (:items report)))]
                                   (or (not (true? (:evt/pinned? event)))
                                       (not= :delete (:disposition item)))))
                               events)))))
