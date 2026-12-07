(ns qs.ui.design
  "Pure QuickSilver v0.1 design compiler. No I/O, DOM, or provider dependencies."
  (:require [qs.ui.design.css :as css]
            [qs.ui.design.tokens :as tokens]))

(defn slot-class
  "Stable CSS class for a qualified recipe ID and an unqualified slot keyword."
  [recipe-id slot]
  (css/slot-class recipe-id slot))

(defn compile-design
  "Resolve the given EDN docs to {:tokens {id {:type t :value v}}, :constraints
  [...], :css string}. Theme inputs merge parameter defaults, :inputs, selected
  :modes, then selected :densities. Options choose :theme/mode (:dark or :light)
  and :theme/density (:compact or :comfortable), defaulting to the token schema.

  Constraints report :ratio and :pass? for declared opaque sRGB pairs only.
  CSS is scoped to [data-qs-runtime] and layered in the v0.1 cascade order.
  Unsupported forms (including external sources, variant recipes, and arbitrary
  CSS) and invalid references raise ex-info with a :design/* code in :code."
  [tokens-doc recipes-doc theme-doc options]
  (let [resolved (tokens/resolve-tokens tokens-doc theme-doc options)]
    {:tokens resolved
     :constraints (tokens/contrast-results tokens-doc resolved)
     :css (css/compile-css resolved recipes-doc)}))
