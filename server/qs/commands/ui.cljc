(ns qs.commands.ui
  "Workbench UI commands registered programmatically in CLJC.

  These are pure effect commands: the server returns an effect, and the
  client applies it. No JS interop is needed, so this file is CLJC."
  (:require [qs.commands :as commands]))

(commands/register!
 {:id "picker/open"
  :title "Go to page"
  :category "View"
  :scope "global"
  :key "Mod-K"
  :context []
  :handler (fn [_ _]
             {:effects [{:effect "overlay/open" :view "page-picker"}]})})

(commands/register!
 {:id "overlay/close"
  :title "Close overlay"
  :category "View"
  :scope "global"
  :key "Escape"
  :palette false
  :context []
  :handler (fn [_ _]
             {:effects [{:effect "overlay/close"}]})})

(commands/register!
 {:id "dock/toggle"
  :title "Toggle dock"
  :category "View"
  :scope "global"
  :context []
  :handler (fn [_ _]
             {:effects [{:effect "dock/toggle"}
                        {:effect "overlay/close"}]})})

(commands/register!
 {:id "theme/toggle"
  :title "Toggle theme"
  :category "View"
  :scope "global"
  :context []
  :handler (fn [_ _]
             {:effects [{:effect "theme/toggle"}
                        {:effect "overlay/close"}]})})
