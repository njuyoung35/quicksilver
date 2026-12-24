(ns quicksilver.horizon.api
  (:require [malli.core :as m]
            [quicksilver.horizon.lenses :as lenses]
            [quicksilver.horizon.project :as project]
            [quicksilver.horizon.schema :as schema]))

(def tier schema/tier)
(def tier-rank schema/tier-rank)
(def entity-facts schema/entity-facts)
(def match-when schema/match-when)
(def lens-rule schema/lens-rule)
(def lens-policy schema/lens-policy)
(def projected-entity schema/projected-entity)
(def horizon-options schema/horizon-options)
(def horizon-summary schema/horizon-summary)
(def horizon-view schema/horizon-view)
(def default-lenses lenses/default-lenses)

(m/=> project-entity [:=> [:cat schema/entity-facts schema/timestamp schema/lens-policy] schema/projected-entity])
(defn project-entity
  "Project facts at now using the first matching EDN rule. Idle and age use
   completed 24-hour days, floored at zero; due is signed fractional days."
  [facts now policy]
  (project/project-entity facts now policy))

(m/=> project-horizon
      [:function
       [:=> [:cat schema/facts-seq schema/timestamp schema/lens-policy] schema/horizon-view]
       [:=> [:cat schema/facts-seq schema/timestamp schema/lens-policy schema/horizon-options] schema/horizon-view]])
(defn project-horizon
  "Return sorted items and a summary of all projected facts. Hidden items
   are omitted unless :include-hidden? is true; this never changes the summary."
  ([facts-seq now policy] (project/project-horizon facts-seq now policy {}))
  ([facts-seq now policy options] (project/project-horizon facts-seq now policy options)))
