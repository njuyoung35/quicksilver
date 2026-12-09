(ns qs-workbench.modules.qs-input-prefixes
  "Input prefix module.

  Prefixes are declared once here and consumed by command palette and future
  input surfaces. A prefix is meaningful only at the start of the input.")

{:manifest {:qs/module 1
            :id "qs-input-prefixes"
            :title "Input prefixes"
            :version "0.1.0"
            :api 1
            :plugin-id "qs-workbench"
            :input-prefixes
            [{:id "command-namespaces"
              :prefix "/"
              :mode :namespace
              :source :command-namespaces
              :placeholder "Find a command namespace"
              :commit "{namespace}: "
              :hint "Enter inserts a namespace"}]}}
