(ns qs-plugin.{{ns}}.module
  "{{Name}} module: registers its view/command contributions programmatically."
  (:require [qs.commands :as commands]
            [qs.contributions :as contributions]))

(contributions/register!
 {:qs/module 1
  :id "{{name}}"
  :title "{{Name}}"
  :version "0.1.0"
  :api 1
  :plugin-id "{{name}}"
  :views []})

(commands/register!
 {:id "{{name}}:hello"
  :title "{{Name}}: hello"
  :category "{{Name}}"
  :scope "global"
  :handler (fn [_ _]
             {:effects [{:effect "notify" :message "hello from {{name}}"}]})})
