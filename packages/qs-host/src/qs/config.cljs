(ns qs.config
  "Configuration for one quicksilver server instance.

  Precedence, lowest to highest: built-in defaults, `<root>/server.json`, the
  explicit config passed by the DSH row or the dev entry."
  (:require [clojure.string :as str]
            [qs.fs :as fs]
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

(defn- observation-spaces [value]
  (when-not (or (nil? value)
                (and (vector? value)
                     (every? #(and (string? %) (not (str/blank? %)) (<= (count %) 128)
                                    (not (contains? #{"." ".."} %))
                                    (not (re-find #"[/\\\x00-\x1f\x7f-\x9f]" %))) value)))
    (throw (js/Error. "quicksilver: fileObservationSpaces must contain explicit space names")))
  (set value))

(defn- revision-spaces [value]
  (when-not (or (nil? value)
                (and (vector? value)
                     (every? #(and (string? %) (not (str/blank? %)) (<= (count %) 128)
                                    (not (contains? #{"." ".."} %))
                                    (not (re-find #"[/\\\x00-\x1f\x7f-\x9f]" %))) value)))
    (throw (js/Error. "quicksilver: revisionSpaces must contain explicit space names")))
  (set value))

(defn- duration-option [value fallback]
  (let [number (cond
                 (number? value) value
                 (string? value) (js/parseInt value 10)
                 (nil? value) fallback
                 :else (throw (js/Error. "quicksilver: revision duration must be a positive integer")))]
    (when-not (and (integer? number) (pos? number))
      (throw (js/Error. "quicksilver: revision duration must be a positive integer")))
    number))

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
     :file-observation-spaces (observation-spaces (:fileObservationSpaces explicit))
     :revision-spaces (revision-spaces (:revisionSpaces explicit))
     :revision-quiet-ms (duration-option (:revisionQuietMs explicit) 30000)
     :revision-max-ms (duration-option (:revisionMaxMs explicit) 300000)
     :revision-poll-ms (duration-option (:revisionPollMs explicit) 1000)
     :profile (:profile explicit)
     :client-dir (:clientDir explicit)}))
