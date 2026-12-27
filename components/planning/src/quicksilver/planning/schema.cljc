(ns quicksilver.planning.schema
  (:require [malli.core :as m]
            [malli.error :as me]
            [quicksilver.proto.api :as proto]))

(def conditions
  "Condition keys used by the Version 1 planning rule."
  [:membership :revision :plan-state :task-state :prerequisites :resources :window])

(def condition (into [:enum] conditions))

(def condition-values
  "Allowed observed values for each planning condition in Version 1. :unknown records
   an explicit absence of an established fact and is never treated as a negative fact."
  {:membership #{:present :absent :unknown}
   :revision #{:current :superseded :unknown}
   :plan-state #{:adopted :draft :paused :unknown}
   :task-state #{:open :done :cancelled :unknown}
   :prerequisites #{:met :unmet :unknown}
   :resources #{:ready :unavailable :unknown}
   :window #{:fits :too-short :unknown}})

(defn- value-enum [condition-key]
  (into [:enum] (sort-by str (get condition-values condition-key))))

(defn- explicit-values [condition-key]
  (disj (get condition-values condition-key) :unknown))

(defn- valid-requires? [requires]
  (and (sequential? requires)
       (seq requires)
       (every? (fn [requirement]
                 (and (vector? requirement)
                      (= 2 (count requirement))
                      (let [[condition-key expected] requirement]
                        (and (contains? condition-values condition-key)
                             (contains? (explicit-values condition-key) expected)))))
               requires)))

(defn- unique-conditions? [requires]
  (and (sequential? requires)
       (every? (fn [requirement]
                 (and (vector? requirement)
                      (keyword? (first requirement))))
               requires)
       (= (count requires) (count (distinct (map first requires))))))

(defn- empty-vector? [value]
  (and (vector? value) (empty? value)))

(defn- unique-rule-conditions? [rule]
  (and (map? rule) (unique-conditions? (:rule/requires rule))))

(def context
  "Optional identifiers that scope a decision to one task and one plan revision.
   They are echoed for traceability; the evaluator does not persist or mutate them."
  [:map {:closed true}
   [:situation/task {:optional true} :uuid]
   [:situation/plan {:optional true} :uuid]
   [:situation/plan-revision {:optional true} :uuid]])

(def rule-requirement
  "One [condition expected-value] pair. Expected values are explicit facts and never
   :unknown."
  [:tuple condition :keyword])

(def rule-shape
  "A Version 1 rule before condition uniqueness is checked."
  [:map {:closed true}
   [:rule/id [:= :rule/now]]
   [:rule/version [:int {:min 1}]]
   [:rule/requires
    [:and
     [:vector rule-requirement]
     [:fn {:error/message "rule requires must be a non-empty vector of known condition/value pairs"}
      valid-requires?]]]
   [:rule/priority [:= [:blocked :unknown :eligible]]]
   [:rule/effects
    [:fn {:error/message "rule effects must be an empty vector"} empty-vector?]]])

(def rule
  "A pure Version 1 rule. It may require a non-empty subset of the known conditions
   in any order; the canonical rule in docs/knowledge/planning.edn requires all seven.
   Every condition may appear at most once and expected values must be explicit,
   known facts. :rule/effects must stay empty."
  [:and
   rule-shape
   [:fn {:error/message "rule requires must not repeat a condition"}
    unique-rule-conditions?]])

(def situation
  "Facts for one evaluation. Each condition is optional; an absent or :unknown fact is
   unconfirmed. Values are pre-computed, absolute facts: no local times or derived
   objects are accepted. :situation/context is optional and only labels the evaluation."
  [:map {:closed true}
   [:situation/context {:optional true} context]
   [:membership {:optional true} (value-enum :membership)]
   [:revision {:optional true} (value-enum :revision)]
   [:plan-state {:optional true} (value-enum :plan-state)]
   [:task-state {:optional true} (value-enum :task-state)]
   [:prerequisites {:optional true} (value-enum :prerequisites)]
   [:resources {:optional true} (value-enum :resources)]
   [:window {:optional true} (value-enum :window)]])

(def blocker
  "Confirmed blocker evidence: the condition, the expected value, and the observed
   explicit negative value."
  [:map {:closed true}
   [:decision/condition condition]
   [:decision/expected :keyword]
   [:decision/observed :keyword]])

(def unknown-factor
  "An unconfirmed factor, with :missing for an absent fact and :unknown for an
   explicitly unknown value."
  [:map {:closed true}
   [:decision/condition condition]
   [:decision/expected :keyword]
   [:decision/observed [:maybe :keyword]]
   [:decision/reason [:enum :missing :unknown]]])

(def decision
  "The pure result of evaluate: rule identity, state, confirmed blockers, unconfirmed
   factors, and the echoed scope context."
  [:map {:closed true}
   [:decision/rule-id :keyword]
   [:decision/rule-version [:int {:min 1}]]
   [:decision/state [:enum :blocked :unknown :eligible]]
   [:decision/blockers [:vector blocker]]
   [:decision/unknowns [:vector unknown-factor]]
   [:decision/context context]])

(def evaluate-result
  "A decision on success, or the shared proto error envelope for malformed or
   conflicting input."
  [:or decision proto/error-envelope])

(defn- whole-minute? [instant]
  (zero? (mod (inst-ms instant) 60000)))

(defn- valid-interval? [value]
  (and (vector? value)
       (= 2 (count value))
       (let [[start end] value]
         (and (inst? start)
              (inst? end)
              (whole-minute? start)
              (whole-minute? end)
              (< (inst-ms start) (inst-ms end))))))

(def interval
  "Half-open [start,end) of absolute instants, with whole-minute-aligned bounds.
   Durations reported from intervals are whole minutes. Local clock times are never
   accepted here: the caller converts them through an IANA zone first, for example
   19:00 Asia/Seoul on a date to 10:00Z. DST jumps are resolved by that conversion."
  [:and
   [:tuple proto/timestamp proto/timestamp]
   [:fn {:error/message "interval must be ordered [start,end) with whole-minute absolute instants"}
    valid-interval?]])

(def occupied-intervals [:seqable interval])

(def window-input
  "Validated argument shape for available-windows and summarize-windows."
  [:tuple interval occupied-intervals])

(def window-fit-input
  "Validated argument shape for fit-window."
  [:tuple interval occupied-intervals [:int {:min 1}]])

(def overlap
  "Evidence for two occupied intervals overlapping after clipping to bounds."
  [:map {:closed true}
   [:window/a interval]
   [:window/b interval]
   [:window/intersection interval]
   [:window/minutes [:int {:min 1}]]])

(def longest-window
  [:map {:closed true}
   [:window/interval interval]
   [:window/minutes [:int {:min 1}]]])

(def window-summary
  "Available half-open intervals within bounds plus whole-minute totals. Occupied
   intervals are clipped to bounds and unioned before subtraction, so overlapping
   intervals are never double counted. :window/longest is the longest contiguous
   available interval and, on a tie, the earliest one."
  [:map {:closed true}
   [:window/bounds interval]
   [:window/available [:vector interval]]
   [:window/total-minutes [:int {:min 0}]]
   [:window/longest [:maybe longest-window]]
   [:window/occupied-raw-minutes [:int {:min 0}]]
   [:window/occupied-minutes [:int {:min 0}]]
   [:window/occupied-overlap-minutes [:int {:min 0}]]
   [:window/overlaps [:vector overlap]]])

(def window-fit
  "Whether one contiguous available interval of at least :window/required-minutes
   exists. Total available minutes alone are not sufficient. When the state is :fits,
   :window/interval is the earliest fitting interval."
  [:map {:closed true}
   [:window/state [:enum :fits :too-short]]
   [:window/required-minutes [:int {:min 1}]]
   [:window/interval [:maybe interval]]
   [:window/summary window-summary]])

(def windows-result
  [:or [:vector interval] proto/error-envelope])

(def window-summary-result
  [:or window-summary proto/error-envelope])

(def window-fit-result
  [:or window-fit proto/error-envelope])

(def observation-statuses
  "Explicit observation statuses; only :completed can contribute an estimate sample."
  [:completed :incomplete :not-started :missing])

(def observation-status (into [:enum] observation-statuses))

(def observation
  "A single measurement for one comparison condition. Duration is whole minutes and
   is required only for a usable completed sample; verification is an explicit fact.
   A completed observation without verified evidence or a duration is excluded."
  [:map {:closed true}
   [:observation/id :uuid]
   [:observation/comparison :keyword]
   [:observation/status observation-status]
   [:observation/duration-minutes {:optional true} [:maybe [:int {:min 1}]]]
   [:observation/evidence-verified? {:optional true} [:maybe :boolean]]])

(def observations [:seqable observation])

(def exclusion-reasons [:not-completed :unverified-evidence :missing-duration])

(def exclusion-reason (into [:enum] exclusion-reasons))

(def status-counts
  [:map {:closed true}
   [:completed [:int {:min 0}]]
   [:incomplete [:int {:min 0}]]
   [:not-started [:int {:min 0}]]
   [:missing [:int {:min 0}]]])

(def exclusion-counts
  [:map {:closed true}
   [:not-completed [:int {:min 0}]]
   [:unverified-evidence [:int {:min 0}]]
   [:missing-duration [:int {:min 0}]]])

(def exclusion
  [:map {:closed true}
   [:observation/id :uuid]
   [:observation/status observation-status]
   [:estimate/reason exclusion-reason]])

(def estimate
  "Summary of homogeneous, verified, completed observations in whole minutes. An
   incomplete, not-started, missing, unverified, or duration-less observation never
   becomes a sample. With no valid sample :estimate/state is :unknown and every
   statistic is nil or empty. No probability or availability figure is invented."
  [:map {:closed true}
   [:estimate/state [:enum :known :unknown]]
   [:estimate/comparison [:maybe :keyword]]
   [:estimate/sample-count [:int {:min 0}]]
   [:estimate/median-minutes [:maybe [:or :int :double]]]
   [:estimate/min-minutes [:maybe [:int {:min 1}]]]
   [:estimate/max-minutes [:maybe [:int {:min 1}]]]
   [:estimate/evidence-ids [:vector :uuid]]
   [:estimate/status-counts status-counts]
   [:estimate/exclusion-counts exclusion-counts]
   [:estimate/exclusions [:vector exclusion]]])

(def estimate-result
  [:or estimate proto/error-envelope])

(defn explain
  "Return the humanized Malli explanation for an invalid value, or nil when valid."
  [schema value]
  (some-> (m/explain schema value) me/humanize))
