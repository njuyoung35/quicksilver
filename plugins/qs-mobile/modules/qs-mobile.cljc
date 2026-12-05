(ns qs-mobile.module
  "Mobile device layout: hide side containers, expose a left drawer, dock off."
  (:require [qs.contributions :as contributions]))

(contributions/register!
 {:qs/module 1
  :id "qs-mobile"
  :title "Mobile workbench"
  :devices
  {:mobile
   {:breakpoint 768
    :hide-containers ["lhs" "ilhs" "bhs" "rhs"]
    :drawer {:containers ["lhs" "ilhs"]
             :edge :left
             :edge-width 28
             :width "min(88vw, 360px)"
             :toggle true}}}})
