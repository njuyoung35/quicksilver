(ns qs-mobile.module
  "Mobile device layout: hide side containers, expose a left drawer, dock off.")

{:manifest {:qs/module 1
            :id "qs-mobile"
            :title "Mobile workbench"
            :version "0.1.0"
            :api 1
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
