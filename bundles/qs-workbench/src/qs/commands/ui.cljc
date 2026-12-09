(ns qs.commands.ui
  "View commands registered programmatically in CLJC.

  Command IDs use the VS Code-like `view:` namespace. Handlers return effects;
  the client applies them to the view container state.")

(def definitions
  [{:id "overlay/close"
   :title "Close overlay"
   :icon "x"
   :category "View"
   :scope "global"
   :key "Escape"
   :palette false
   :context []
   :handler (fn [_ _]
              {:effects [{:effect "overlay/close"}]})}

   {:id "view:toggle-left-sidebar"
   :title "Toggle left sidebar"
   :icon "panel-left"
   :category "View"
   :scope "global"
   :context []
   :handler (fn [_ _]
              {:effects [{:effect "view/toggle" :target "left"}]})}

   {:id "view:toggle-right-sidebar"
   :title "Toggle right sidebar"
   :icon "panel-right"
   :category "View"
   :scope "global"
   :context []
   :handler (fn [_ _]
              {:effects [{:effect "view/toggle" :target "right"}]})}

   {:id "view:toggle-panel"
   :title "Toggle panel"
   :icon "panel-bottom"
   :category "View"
   :scope "global"
   :context []
   :handler (fn [_ _]
              {:effects [{:effect "view/toggle" :target "panel"}]})}

   {:id "view:toggle-theme"
   :title "Toggle theme"
   :icon "sun-moon"
   :category "View"
   :scope "global"
   :context []
   :handler (fn [_ _]
              {:effects [{:effect "theme/toggle"}]})}

   {:id "developer:toggle-devtools"
   :title "Inspect Quicksilver"
   :category "Developer"
   :icon "scan-search"
   :scope "global"
   :palette true
   :context []
   :handler (fn [_ _]
              {:effects [{:effect "developer/toggle-devtools"}]})}

   {:id "developer:open-browser-devtools"
   :title "Inspect in browser DevTools"
   :category "Developer"
   :icon "external-link"
   :scope "global"
   :palette true
   :context []
   :handler (fn [_ _]
              {:effects [{:effect "developer/open-browser-devtools"}]})}])
