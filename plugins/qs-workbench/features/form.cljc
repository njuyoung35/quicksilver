(ns qs-workbench.features.form
  "Schema-driven command forms used by command palette and other surfaces.")

{:manifest {:qs/feature 1
            :id "form"
            :title "Command forms"
            :version "0.1.0"
            :api 1
            :plugin-id "qs-workbench"
            :views
            [{:qs/view 1
              :id "command-form"
              :title "Command form"
              :type :form/command
              :props {:submit-label "Run"}
              :placements [{:container "overlay" :slot :items :order 30}]}]}}
