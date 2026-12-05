(ns qs-plugin.hello
  "Example feature plugin. quicksilver loads this namespace on activation;
  the plugin API (server context, space access, routes) arrives in a later
  milestone. Keep this file as the reference shape for new plugins.")

(defn activate []
  (js/console.log "[hello] activated"))

(defn deactivate []
  (js/console.log "[hello] deactivated"))
