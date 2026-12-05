(ns qs-plugin.{{ns}}
  "{{Name}} — quicksilver feature plugin.

  Keep domain logic and commands here. Effects (files, network, third-party
  libraries) belong on the JS edge; emit them as data.")

(defn activate []
  (js/console.log "[{{name}}] activated"))

(defn deactivate []
  (js/console.log "[{{name}}] deactivated"))
