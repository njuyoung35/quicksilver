(ns qs.ui.seed
  "Embeds the first-party EDN fixtures for the lab. No network or plugin loading."
  (:require [cljs.reader :as edn]
            [qs.ui.design.resources :as design-data]
            [shadow.resource :as resource]))

(def documents
  {:components (edn/read-string (resource/inline "qs/ui/seed/v0.1/components.edn"))
   :workbench (edn/read-string (resource/inline "qs/ui/seed/v0.1/workbench.edn"))
   :state (edn/read-string (resource/inline "qs/ui/seed/v0.1/state.edn"))
   :capabilities (edn/read-string (resource/inline "qs/ui/seed/v0.1/capabilities.edn"))
   :contributions (edn/read-string (resource/inline "qs/ui/seed/v0.1/contributions.edn"))
   :commands (edn/read-string (resource/inline "qs/ui/seed/v0.1/commands.edn"))
   :tokens design-data/tokens
   :recipes design-data/recipes
   :design-sources (edn/read-string (resource/inline "qs/ui/seed/v0.1/design-sources.edn"))})

(def demo (edn/read-string (resource/inline "qs/ui/demo.edn")))
