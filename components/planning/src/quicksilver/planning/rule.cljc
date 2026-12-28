(ns quicksilver.planning.rule
  (:require [quicksilver.planning.schema :as schema]
            [quicksilver.proto.api :as proto]))

(defn- invalid-input [message value value-schema]
  (proto/err :qs/invalid-input message
             {:validation (schema/explain value-schema value)}))

(defn- conflict-groups [requires]
  (->> (group-by first requires)
       (filter (fn [[_ requirements]]
                 (< 1 (count (distinct (map second requirements))))))
       (sort-by (comp str first))
       vec))

(defn- conflict-error [groups]
  (proto/err :qs/conflict
             "Rule requires conflicting values for the same condition"
             {:conflicts
              (mapv (fn [[condition-key requirements]]
                      {:condition condition-key
                       :expected (vec (map second requirements))})
                    groups)}))

(defn- assess [situation condition-key expected]
  (let [present? (contains? situation condition-key)
        observed (get situation condition-key)]
    (cond
      (not present?)
      {:kind :unknown
       :entry {:decision/condition condition-key
               :decision/expected expected
               :decision/observed nil
               :decision/reason :missing}}

      (= observed expected)
      nil

      (= observed :unknown)
      {:kind :unknown
       :entry {:decision/condition condition-key
               :decision/expected expected
               :decision/observed :unknown
               :decision/reason :unknown}}

      :else
      {:kind :blocked
       :entry {:decision/condition condition-key
               :decision/expected expected
               :decision/observed observed}})))

(defn- decide [rule situation]
  (let [assessments (mapv (fn [[condition-key expected]]
                            (assess situation condition-key expected))
                          (:rule/requires rule))
        blockers (vec (keep #(when (= :blocked (:kind %)) (:entry %)) assessments))
        unknowns (vec (keep #(when (= :unknown (:kind %)) (:entry %)) assessments))
        state (cond
                (seq blockers) :blocked
                (seq unknowns) :unknown
                :else :eligible)]
    {:decision/rule-id (:rule/id rule)
     :decision/rule-version (:rule/version rule)
     :decision/state state
     :decision/blockers blockers
     :decision/unknowns unknowns
     :decision/context (or (:situation/context situation) {})}))

(defn evaluate
  "Evaluate a pure Version 1 planning rule against a situation. Missing or explicitly
   unknown facts are unconfirmed; explicit negative facts block. Conflicting rule
   requirements and malformed inputs return the shared error envelope. No fact is
   written and no task or plan state is changed."
  [rule situation]
  (if (schema/explain schema/rule-shape rule)
    (invalid-input "Invalid planning rule" rule schema/rule-shape)
    (let [groups (conflict-groups (:rule/requires rule))]
      (if (seq groups)
        (conflict-error groups)
        (let [rule-error (schema/explain schema/rule rule)
              situation-error (schema/explain schema/situation situation)]
          (cond
            rule-error (invalid-input "Invalid planning rule" rule schema/rule)
            situation-error (invalid-input "Invalid planning situation" situation
                                           schema/situation)
            :else (decide rule situation)))))))
