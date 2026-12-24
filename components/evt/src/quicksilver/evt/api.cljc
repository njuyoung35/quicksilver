(ns quicksilver.evt.api
  (:require [malli.core :as m]
            [quicksilver.evt.gc :as gc]
            [quicksilver.evt.normalize :as normalize]
            [quicksilver.evt.policy :as policy]
            [quicksilver.evt.schema :as schema]))

(def evt-kind schema/evt-kind)
(def evt schema/evt)
(def evt-input schema/evt-input)
(def archive-mode schema/archive-mode)
(def evt-retention-rule schema/evt-retention-rule)
(def evt-policy-table schema/evt-policy-table)
(def evt-gc-item schema/evt-gc-item)
(def evt-gc-report schema/evt-gc-report)
(def evt-normalization schema/evt-normalization)
(def default-policy policy/default-policy)
(def dedupe-namespace-uuid normalize/dedupe-namespace-uuid)
(def dedupe-namespace dedupe-namespace-uuid)

;; Raw input and injected normalization options are validated into the envelope.
(m/=> normalize-evt [:=> [:cat :any :any] schema/evt-normalization])
(defn normalize-evt
  "Normalize input at the injected now. Optional new-id may be a UUID or a thunk."
  [input options]
  (normalize/normalize-evt input options))

(m/=> sort-events [:=> [:cat [:seqable schema/evt]] [:vector schema/evt]])
(defn sort-events
  "Return events ordered by at, sys-at, then the string form of the id."
  [events]
  (normalize/sort-events events))

(m/=> resolve-policy
      [:=> [:cat schema/evt-kind schema/evt-policy-table] [:maybe schema/evt-retention-rule]])
(defn resolve-policy
  "Resolve a kind by exact key, namespace wildcard, then :default; nil when absent."
  [kind policy-table]
  (policy/resolve-policy kind policy-table))

(m/=> plan-evt-gc
      [:=> [:cat [:seqable schema/evt] schema/evt-gc-options] schema/evt-gc-report])
(defn plan-evt-gc
  "Classify each event as keep, protected, archive-required, or delete.
   Protected ids may be UUIDs or standard UUID strings from Primary reference scans."
  [events options]
  (gc/plan-evt-gc events options))
