(ns qs.runtime.nexus
  "Nexus adapter for UI-local actions. The product selects this adapter in its bundle;
   PIM/Task authority remains on the v1 service boundary."
  (:require [nexus.core :as nexus]))

(defn create
  "Builds a Nexus model over the app system. Effects are supplied by the UI bundle."
  [system->state effects on-error]
  {:nexus/system->state system->state
   :nexus/effects effects
   :nexus/on-error on-error})

(defn dispatch!
  "Dispatches declarative actions with the dispatch data supplied by Replicant."
  [model system dispatch-data actions]
  (nexus/dispatch model system dispatch-data actions))
