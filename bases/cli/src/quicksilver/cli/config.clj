(ns quicksilver.cli.config
  "XDG configuration loading and effective setting resolution for the CLI."
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.string :as str])
  (:import [java.time ZoneId]))

(def setting-keys
  "Settings that can be observed and changed through config.edn."
  [:url :tz :format :limit :token])

(def default-url "http://127.0.0.1:18081")
(def default-format :pretty)
(def format-values #{:pretty :edn :tsv})
(def env-names {:url "QS_URL" :tz "QS_TZ" :format "QS_FORMAT" :token "QS_TOKEN"})

(def ^:private allowed-keys
  (set setting-keys))

(def ^:private template-lines
  ["{;; Quicksilver CLI configuration."
   " ;; Precedence: CLI flags > QS_* environment variables > this file > defaults."
   " ;; :url \"http://127.0.0.1:18081\""
   " ;; :tz \"Asia/Seoul\""
   " ;; :format :pretty"
   " ;; :limit 100"
   " ;; :token \"<bearer-token>\" ; prefer QS_TOKEN; keep this file mode 600"
   " }"])

(defn config-error [message]
  (throw (ex-info message {:type ::config-error})))

(defn config-error? [exception]
  (= ::config-error (:type (ex-data exception))))

(defn config-path
  "Resolve the config file path from QS_CONFIG or the XDG base directory."
  [env]
  (or (not-empty (get env "QS_CONFIG"))
      (let [base (or (not-empty (get env "XDG_CONFIG_HOME"))
                     (str (or (not-empty (get env "HOME"))
                              (System/getProperty "user.home"))
                          "/.config"))]
        (str (str/replace base #"/+$" "") "/quicksilver/config.edn"))))

(defn- valid-zone? [value]
  (and (string? value)
       (try
         (ZoneId/of value)
         true
         (catch Exception _
           false))))

(defn- invalid-value [context setting expected value]
  (config-error (str "Invalid value for " context " (" setting "): "
                     (pr-str value) ". Expected " expected ".")))

(defn- normalize-url [value context]
  (if (and (string? value) (not (str/blank? value)))
    value
    (invalid-value context :url "a non-empty string" value)))

(defn- normalize-tz [value context]
  (if (valid-zone? value)
    value
    (invalid-value context :tz "an IANA time zone id" value)))

(defn- normalize-format-value [value context]
  (let [normalized (cond
                     (keyword? value) value
                     (string? value) (keyword (str/replace (str/lower-case (str/trim value)) #"^:" ""))
                     :else value)]
    (if (contains? format-values normalized)
      normalized
      (invalid-value context :format ":pretty, :edn, or :tsv" value))))

(defn- normalize-limit [value context allow-string?]
  (let [parsed (cond
                 (and (integer? value) (pos? value)) value
                 (and allow-string? (string? value))
                 (try
                   (let [limit (Long/parseLong (str/trim value))]
                     (when (pos? limit) limit))
                   (catch NumberFormatException _
                     nil))
                 :else nil)]
    (if (some? parsed)
      parsed
      (invalid-value context :limit "a positive integer" value))))

(defn- normalize-token [value context]
  (if (and (string? value) (not (str/blank? value)))
    value
    (config-error (str "Invalid value for " context " (:token). Expected a non-empty string."))))

(defn- normalize-file-value [setting value path]
  (let [context (str "config file " path)]
    (case setting
      :url (normalize-url value context)
      :tz (normalize-tz value context)
      :format (normalize-format-value value context)
      :limit (normalize-limit value context false)
      :token (normalize-token value context))))

(defn- read-config-values [path]
  (let [contents (try
                   (slurp path)
                   (catch Exception _
                     (config-error (str "Could not read config file " path))))
        data (try
               (edn/read-string contents)
               (catch Exception _
                 (config-error (str "Invalid EDN in config file " path))))]
    (when-not (map? data)
      (config-error (str "Config file " path " must contain an EDN map")))
    (let [unknown (->> (keys data)
                       (remove allowed-keys)
                       (sort-by str)
                       vec)]
      (when (seq unknown)
        (config-error (str "Unknown config key(s) in " path ": "
                           (str/join ", " (map pr-str unknown))))))
    (reduce (fn [acc [k v]]
              (assoc acc k (normalize-file-value k v path)))
            {}
            data)))

(defn load-config
  "Load the user config file. A missing file is not an error."
  [env]
  (let [path (config-path env)
        exists? (fs/exists? path)
        values (if exists? (read-config-values path) {})]
    {:path path
     :exists? exists?
     :values values}))

(defn- env-value [env setting]
  (some-> (get env (get env-names setting)) not-empty))

(defn- flag-present? [flags setting]
  (some? (get flags setting)))

(defn- default-value [setting]
  (case setting
    :url default-url
    :tz (str (ZoneId/systemDefault))
    :format default-format
    :limit nil
    :token nil))

(defn- resolve-one [env file-values flags setting]
  (cond
    (and (not= :token setting) (flag-present? flags setting))
    {:value (let [context (str "CLI option --" (name setting))
                  value (get flags setting)]
              (case setting
                :url (normalize-url value context)
                :tz (normalize-tz value context)
                :format (normalize-format-value value context)
                :limit (normalize-limit value context true)))
     :source :flag}

    (and (contains? env-names setting) (some? (env-value env setting)))
    {:value (let [context (str "environment variable " (get env-names setting))
                  value (env-value env setting)]
              (case setting
                :url (normalize-url value context)
                :tz (normalize-tz value context)
                :format (normalize-format-value value context)
                :token (normalize-token value context)))
     :source :env}

    (contains? file-values setting)
    {:value (get file-values setting)
     :source :file}

    :else
    {:value (default-value setting)
     :source :default}))

(defn mask-token
  "Mask a bearer token for config display without revealing its full value."
  [token]
  (cond
    (nil? token) nil
    (and (string? token) (>= (count token) 12))
    (str (subs token 0 4) "..." (subs token (- (count token) 4)))
    :else "***"))

(defn mask-settings
  "Return resolved settings with only the token value masked."
  [resolved]
  (if (contains? (:settings resolved) :token)
    (update-in resolved [:settings :token :value] mask-token)
    resolved))

(defn resolve-settings
  "Resolve effective settings with precedence flag > env > file > default."
  [env flags]
  (let [{:keys [path exists? values]} (load-config env)]
    {:path path
     :exists? exists?
     :settings (reduce (fn [acc setting]
                         (assoc acc setting (resolve-one env values flags setting)))
                       (array-map)
                       setting-keys)}))

(defn init-config!
  "Create a commented config.edn template with mode 600.

  Existing files are left untouched unless `force?` is true."
  [env force?]
  (let [path (config-path env)
        existed? (fs/exists? path)]
    (if (and existed? (not force?))
      {:ok false
       :reason :exists
       :path path}
      (try
        (when-let [parent (fs/parent path)]
          (fs/create-dirs parent))
        (if existed?
          (fs/set-posix-file-permissions path "rw-------")
          (fs/create-file path {:posix-file-permissions "rw-------"}))
        (fs/write-lines path template-lines)
        (fs/set-posix-file-permissions path "rw-------")
        {:ok true
         :path path
         :updated? existed?}
        (catch Exception exception
          (config-error (str "Could not write config file " path ": "
                             (or (ex-message exception) "I/O error"))))))))
