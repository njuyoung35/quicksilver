(ns qs-workbench.features.mobile
  "Mobile device layout: hide side containers, expose a left drawer, dock off.")

{:manifest {:qs/feature 1
            :id "mobile"
            :title "Mobile workbench"
            :version "0.1.0"
            :api 1
            :plugin-id "qs-workbench"
            :devices
            {:mobile
             {:breakpoint 768
              :hide-containers ["lhs" "ilhs" "bhs" "rhs"]
              :drawer {:containers ["lhs" "ilhs"]
                       :right-containers ["rhs"]
                       :edge :left
                       :edge-width 32
                       :width "92%"
                       :navigation :footer
                       :toggle true}}}}}
