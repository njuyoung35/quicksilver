(ns quicksilver.planning.api
  "Pure planning judgments over explicit data. The brick never reads or writes
   storage and has no side effects. Durations are whole minutes. Interval bounds are
   absolute instants and never local clock times: callers convert a local time
   through its IANA zone before calling, for example 19:00 Asia/Seoul to 10:00Z."
  (:require [malli.core :as m]
            [quicksilver.planning.estimate :as estimate-impl]
            [quicksilver.planning.rule :as rule-impl]
            [quicksilver.planning.schema :as schema]
            [quicksilver.planning.window :as window-impl]))

(def conditions schema/conditions)
(def condition schema/condition)
(def condition-values schema/condition-values)
(def context schema/context)
(def rule schema/rule)
(def situation schema/situation)
(def decision schema/decision)
(def interval schema/interval)
(def window-summary schema/window-summary)
(def window-fit schema/window-fit)
(def observation schema/observation)
(def observations schema/observations)
(def estimate schema/estimate)
(def evaluate-result schema/evaluate-result)
(def windows-result schema/windows-result)
(def window-summary-result schema/window-summary-result)
(def window-fit-result schema/window-fit-result)
(def estimate-result schema/estimate-result)

;; Raw rule and situation payloads are validated into the shared typed error
;; envelope so malformed input never escapes as an instrumentation exception.
(m/=> evaluate [:=> [:cat :any :any] schema/evaluate-result])
(defn evaluate
  "Evaluate `rule-data` against `situation-data`, returning a Decision or the proto
   error envelope. Missing facts stay in :decision/unknowns and explicit negative
   facts stay in :decision/blockers. A confirmed blocker determines the :blocked
   state while missing evidence is still reported. Malformed input returns
   invalid-input; a rule requiring two different values for one condition returns
   conflict. The rule must match the Version 1 data shape and has no effects, eval,
   or macro execution. Pass the complete canonical :rule/now from
   docs/knowledge/planning.edn: evaluation applies exactly the requirements listed in
   the supplied rule. The result is scoped only to this situation: this function
   does not start, pause, wait, complete, or persist a task or plan."
  [rule-data situation-data]
  (rule-impl/evaluate rule-data situation-data))

;; Raw window arguments are validated into the shared typed error envelope.
(m/=> available-windows [:=> [:cat :any :any] schema/windows-result])
(defn available-windows
  "Return the ordered half-open [start,end) intervals available inside `bounds`
   after clipping `occupied` intervals to bounds and unioning them. Intervals are
   absolute instants with whole-minute-aligned bounds; durations are whole minutes.
   Overlap is subtracted once so it is never double counted. Malformed, reversed, or
   non-minute intervals return the proto error envelope."
  [bounds occupied]
  (window-impl/available-windows bounds occupied))

;; Raw window arguments are validated into the shared typed error envelope.
(m/=> summarize-windows [:=> [:cat :any :any] schema/window-summary-result])
(defn summarize-windows
  "Return the WindowSummary for `bounds` and `occupied`: available intervals,
   actual total available minutes, the longest contiguous interval (earliest on a
   tie), occupied raw/union/overlap minutes, and pairwise overlap evidence. Values
   use the same absolute-instant and whole-minute conventions as available-windows."
  [bounds occupied]
  (window-impl/summarize-windows bounds occupied))

;; Raw window arguments are validated into the shared typed error envelope.
(m/=> fit-window [:=> [:cat :any :any :any] schema/window-fit-result])
(defn fit-window
  "Check whether a single contiguous available interval of at least
   `required-minutes` exists inside `bounds`. The fit is the earliest such interval;
   the sum of separate gaps is never treated as one contiguous window. Returns the
   WindowFit or the proto error envelope."
  [bounds occupied required-minutes]
  (window-impl/fit-window bounds occupied required-minutes))

;; Raw observation payloads are validated into the shared typed error envelope.
(m/=> estimate-summary [:=> [:cat :any] schema/estimate-result])
(defn estimate-summary
  "Summarize `observation-data` in whole minutes. Only :completed observations with
   verified evidence, a positive duration, and one shared comparison condition are
   samples. Other observations are excluded with a reason and never counted as
   completed. With no valid sample the state is :unknown and no probability,
   availability, or success rate is invented. Malformed observations return
   invalid-input; mixed comparison conditions return conflict."
  [observation-data]
  (estimate-impl/estimate-summary observation-data))
