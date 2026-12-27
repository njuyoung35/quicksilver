(ns quicksilver.planning.knowledge-test
  (:require [clojure.edn :as edn]
            [clojure.test :refer [deftest is testing]]
            [quicksilver.planning.api :as planning]))

(def ^:private knowledge
  (edn/read-string (slurp "docs/knowledge/planning.edn")))

(def ^:private satisfied
  {:membership :present
   :revision :current
   :plan-state :adopted
   :task-state :open
   :prerequisites :met
   :resources :ready
   :window :fits})

(deftest planning-knowledge-version-and-rule-boundary-test
  (let [rule (:rule/now knowledge)
        eligible (planning/evaluate rule satisfied)
        blocked (planning/evaluate rule (assoc satisfied :plan-state :draft))
        unknown (planning/evaluate rule (assoc satisfied :resources :unknown))]
    (testing "the documentation canon declares its version and loading boundary"
      (is (= 1 (:knowledge/version knowledge)))
      (is (= :draft (:knowledge/status knowledge)))
      (is (= 1 (get-in knowledge [:knowledge/loading :current-version])))
      (is (= "docs/knowledge/planning.edn"
             (get-in knowledge [:knowledge/loading :canonical-file])))
      (is (seq (:knowledge/decisions knowledge)))
      (is (seq (:knowledge/open-questions knowledge)))
      (is (every? #(= :accepted (:decision/status %)) (:knowledge/decisions knowledge)))
      (is (every? #(= :open (:question/status %)) (:knowledge/open-questions knowledge)))
      (is (not-any? #(= :accepted (:question/status %)) (:knowledge/open-questions knowledge))))
    (testing "the knowledge rule is directly usable by the pure evaluator"
      (is (= :eligible (:decision/state eligible)))
      (is (= :rule/now (:decision/rule-id eligible)))
      (is (= 1 (:decision/rule-version eligible)))
      (is (= :blocked (:decision/state blocked)))
      (is (= :unknown (:decision/state unknown)))
      (is (= [] (:rule/effects rule))))))
