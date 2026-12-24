(ns quicksilver.ttt.api
  (:require [malli.core :as m]
            [quicksilver.ttt.engine :as engine]
            [quicksilver.ttt.rules :as rules]
            [quicksilver.ttt.schema :as schema]))

(def ttt-state schema/ttt-state)
(def ttt-fact schema/ttt-fact)
(def ttt-record schema/ttt-record)
(def state-rule schema/state-rule)
(def ttt-rule schema/ttt-rule)
(def ttt-rule-set schema/ttt-rule-set)
(def set-input schema/set-input)
(def transition-input schema/transition-input)
(def janitor-item schema/janitor-item)
(def default-rules rules/default-rules)

(m/=> compute-due-at [:=> [:cat schema/ttt-fact schema/ttt-rule-set] schema/optional-timestamp])
(defn compute-due-at
  "Return the earliest applicable deadline, or nil when there is none. Terminal states never have a deadline."
  [fact rules]
  (engine/compute-due-at fact rules))

;; Only the raw payload uses :any so invalid fields return a domain error envelope.
(m/=> plan-set [:=> [:cat :uuid :any schema/timestamp schema/ttt-rule-set] schema/record-result])
(defn plan-set
  "Validate unqualified state/rule/until/props input and initialize a record at now."
  [target input now rules]
  (engine/plan-set target input now rules))

;; Only the raw payload uses :any so invalid fields return a domain error envelope.
(m/=> plan-transition [:=> [:cat schema/ttt-record :any schema/timestamp schema/ttt-rule-set] schema/record-result])
(defn plan-transition
  "Reset both time anchors at now. Rule and props are preserved unless supplied;
   sealed state always requires explicit unseal, even with custom rules."
  [record input now rules]
  (engine/plan-transition record input now rules))

(m/=> plan-touch [:=> [:cat schema/ttt-record schema/timestamp schema/ttt-rule-set] schema/record-result])
(defn plan-touch
  "Refresh only the idle clock for an inbox or active record and recalculate its due-at."
  [record now rules]
  (engine/plan-touch record now rules))

(m/=> plan-janitor-tick [:=> [:cat schema/janitor-entries schema/timestamp schema/ttt-rule-set] schema/janitor-plan])
(defn plan-janitor-tick
  "Plan at most one action per entry in input order using current rule deadlines, not stored due-at.
   At equal deadlines prefer until, then age, then idle. An idle extension may leave a hard deadline due."
  [due-entries now rules]
  (engine/plan-janitor-tick due-entries now rules))
