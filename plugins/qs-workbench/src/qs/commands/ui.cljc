(ns qs.commands.ui
  "View commands registered programmatically in CLJC.

  Command IDs use the VS Code-like `view:` namespace. Handlers return effects;
  the client applies them to the view container state."
  (:require [qs.commands :as commands]))

(commands/register!
 {:id "picker/open"
  :title "Go to page"
  :icon "file-search"
  :category "View"
  :scope "global"
  :key "Mod-K"
  :context []
  :handler (fn [_ _]
             {:effects [{:effect "overlay/open" :view "page-picker"}]})})

(commands/register!
 {:id "overlay/close"
  :title "Close overlay"
  :icon "x"
  :category "View"
  :scope "global"
  :key "Escape"
  :palette false
  :context []
  :handler (fn [_ _]
             {:effects [{:effect "overlay/close"}]})})

(commands/register!
 {:id "view:toggle-left-sidebar"
  :title "Toggle left sidebar"
  :icon "panel-left"
  :category "View"
  :scope "global"
  :context []
  :handler (fn [_ _]
             {:effects [{:effect "view/toggle" :target "left"}]})})

(commands/register!
 {:id "view:toggle-right-sidebar"
  :title "Toggle right sidebar"
  :icon "panel-right"
  :category "View"
  :scope "global"
  :context []
  :handler (fn [_ _]
             {:effects [{:effect "view/toggle" :target "right"}]})})

(commands/register!
 {:id "view:toggle-panel"
  :title "Toggle panel"
  :icon "panel-bottom"
  :category "View"
  :scope "global"
  :context []
  :handler (fn [_ _]
             {:effects [{:effect "view/toggle" :target "panel"}]})})

(commands/register!
 {:id "view:toggle-theme"
  :title "Toggle theme"
  :icon "sun-moon"
  :category "View"
  :scope "global"
  :context []
  :handler (fn [_ _]
             {:effects [{:effect "theme/toggle"}]})})

(commands/register!
 {:id "developer:toggle-devtools"
  :title "Inspect Quicksilver"
  :category "Developer"
  :icon "scan-search"
  :scope "global"
  :palette true
  :context []
  :handler (fn [_ _]
             {:effects [{:effect "developer/toggle-devtools"}]})})

(commands/register!
 {:id "developer:open-browser-devtools"
  :title "Inspect in browser DevTools"
  :category "Developer"
  :icon "external-link"
  :scope "global"
  :palette true
  :context []
  :handler (fn [_ _]
             {:effects [{:effect "developer/open-browser-devtools"}]})})
