(ns qs-workbench.modules.command-palette
  "Command palette module.

  A code module absorbs its static manifest (view + placement) and registers
  its own command/shortcut programmatically. The overlay container schema
  stays in view-containers/overlay.edn.")

{:manifest {:qs/module 1
            :id "qs-command-palette"
            :title "Command palette"
            :version "0.1.0"
            :api 1
            :plugin-id "workbench-command-palette"
            :views
            [{:qs/view 1
              :id "command-palette"
              :title "Command palette"
              :type :palette/command
              :props {:placeholder "Type a command"}
              :placements [{:container "overlay" :slot :items :order 10}]}]}
 :commands
 [{:id "palette/open"
   :title "Command palette"
   :category "View"
   :scope "global"
   :key "Ctrl-/"
   :context []
   :handler (fn [_ _]
              {:effects [{:effect "overlay/open" :view "command-palette"}]})}]}
