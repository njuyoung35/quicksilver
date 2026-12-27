(ns quicksilver.workbench.api
  "Public pure product workbench API: initial state, Hiccup render, and action expansion."
  (:require [malli.core :as m]
            [quicksilver.workbench.actions :as actions]
            [quicksilver.workbench.schema :as schema]
            [quicksilver.workbench.state :as state]
            [quicksilver.workbench.view :as view]))

(def workbench-state schema/workbench-state)
(def initial-opts schema/initial-opts)
(def action schema/action)
(def action-vector schema/action-vector)
(def hiccup schema/hiccup)
(def expanded-actions actions/expandable-actions)

(m/=> initial-state
      [:function
       [:=> [:cat] schema/workbench-state]
       [:=> [:cat schema/initial-opts] schema/workbench-state]])
(defn initial-state
  "Build the initial product workbench state from non-secret host options."
  ([] (state/initial-state))
  ([opts] (state/initial-state opts)))

(m/=> render [:=> [:cat schema/workbench-state] schema/hiccup])
(defn render
  "Render immutable workbench state to a single pure Hiccup node."
  [state]
  (view/render state))

(m/=> expand [:=> [:cat schema/workbench-state schema/action] schema/action-vector])
(defn expand
  "Expand a UI action into state patches and explicit host effect requests."
  [state requested-action]
  (actions/expand state requested-action))
