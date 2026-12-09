(ns qs.config
  "Configuration for one quicksilver server instance.

  Precedence, lowest to highest: built-in defaults, `<root>/server.json`, the
  explicit config passed by the DSH row or the dev entry."
  (:require [qs.fs :as fs]
            ["node:path" :as path]))

(def defaults
  {:host "0.0.0.0"
   :port 18081
   :root "/var/lib/qs"})

(defn- as-port [value]
  (let [port (cond
               (number? value) value
               (string? value) (js/parseInt value 10)
               :else nil)]
    (when-not (and (integer? port) (<= 0 port 65535))
      (throw (js/Error. (str "quicksilver: port must be an integer from 0 to 65535 (0 selects an ephemeral port): "
                             (pr-str value)))))
    port))

(defn normalize
  "Returns a complete config map for the server."
  [raw]
  (let [explicit (js->clj raw :keywordize-keys true)
        root (or (:root explicit) (:root defaults))
        server-file (path/join root "server.json")
        from-file (if (fs/exists? server-file)
                    (select-keys (fs/read-json server-file) [:host :port])
                    {})
        merged (merge defaults from-file explicit)]
    {:host (or (:host merged) (:host defaults))
     :port (as-port (or (:port merged) (:port defaults)))
     :root root
     :plugins-dir (:pluginsDir explicit)
     :registry-file (:registryFile explicit)
     :spaces-file (:spacesFile explicit)
     :ui-mode (:uiMode explicit)
     :client-dir (:clientDir explicit)
     :lab-dir (:labDir explicit)}))
