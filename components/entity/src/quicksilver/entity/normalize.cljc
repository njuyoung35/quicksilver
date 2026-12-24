(ns quicksilver.entity.normalize
  (:require [clojure.string :as str]
            [quicksilver.id.api :as id]
            [quicksilver.proto.api :as proto])
  #?(:clj (:import [java.util Locale])))

;; The shared class keeps trimming and whitespace folding consistent on JVM and JS.
(def ^:private space-chars "\\s\\u0085\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff")
(def ^:private spaces (re-pattern (str "[" space-chars "]+")))
(def ^:private trimmed-sign
  (let [edge (str "[" space-chars "]*")
        text (str "[^" space-chars "]")]
    (re-pattern (str edge "(" text "(?:[\\s\\S]*" text ")?)" edge))))
(def ^:private uri-prefix #"^([A-Za-z][A-Za-z0-9+.-]*)://")
(def ^:private max-v7-ms 0xffffffffffff)

(defn trim-sign [value]
  (or (second (re-matches trimmed-sign value)) ""))

(defn uuid-string? [value]
  (some? (re-matches #"[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}" value)))

(defn uri-sign? [value]
  (some? (re-find uri-prefix value)))

;; clojure.string does not accept an explicit locale; canonical keys must not
;; depend on the JVM's default locale.
(defn- lower-case [value]
  #?(:clj (String/.toLowerCase value Locale/ROOT)
     :cljs (str/lower-case value)))

(defn- upper-case [value]
  #?(:clj (String/.toUpperCase value Locale/ROOT)
     :cljs (str/upper-case value)))

(defn- normalize-code [value]
  (let [code (upper-case value)]
    (when (and (<= 2 (count code) 64)
               (re-matches #"[A-Z][A-Z0-9]*(?:[-_][A-Z0-9]+)*" code)
               (re-find #"[0-9_-]" code)
               (not (uuid-string? code)))
      code)))

(defn- normalize-handle [value]
  (let [handle (lower-case (if (str/starts-with? value "@") (subs value 1) value))]
    (when (re-matches #"[a-z0-9][a-z0-9._-]{0,62}" handle)
      handle)))

(defn- normalize-uri [value]
  (when-let [[prefix scheme] (re-find uri-prefix value)]
    (let [remainder (subs value (count prefix))]
      (when (and (seq remainder) (not (re-find spaces remainder)))
        ;; Preserve userinfo, explicit port, and everything after the authority.
        (let [[_ userinfo host port suffix]
              (re-matches #"([^/?#]*@)?(\[[^/?#\]]*\]|[^:/?#]*)(:[^/?#]*)?([/?#].*)?" remainder)]
          (str (lower-case scheme) "://" userinfo (lower-case host) port suffix))))))

(defn normalize-sign [scheme value]
  (when (string? value)
    (let [value (trim-sign value)]
      (case scheme
        :code (normalize-code value)
        :handle (normalize-handle value)
        :uri (normalize-uri value)
        (:label :nick) (when (seq value) (lower-case (str/replace value spaces " ")))
        nil))))

(defn unique-key [{:desig/keys [scheme norm retired-at]}]
  (case scheme
    :code (str "code:" norm)
    (:handle :uri) (when (nil? retired-at) (str (name scheme) ":" norm))
    nil))

(defn- create-record [input id-key now fields]
  (if-not (proto/valid-instant? now)
    (proto/err :qs/invalid-input "Invalid normalization time" {:field :now})
    (let [epoch-ms (inst-ms now)
          record-id (or (get input id-key)
                        (when (<= 0 epoch-ms max-v7-ms) (id/uuid-v7 epoch-ms)))]
      (if record-id
        (proto/ok (fields (assoc input id-key record-id) (proto/->date now)))
        (proto/err :qs/invalid-input "Normalization time is outside the UUIDv7 timestamp range"
                   {:field :now})))))

(defn anchor [input now]
  (create-record input :anchor/id now
                 (fn [record date]
                   (assoc record
                          :anchor/status :active
                          :anchor/created-at date
                          :anchor/updated-at date))))

(defn desig [input now]
  (create-record input :desig/id now
                 (fn [{:desig/keys [scheme value primary?] :as record} date]
                   (assoc record
                          :desig/norm (normalize-sign scheme value)
                          :desig/primary? (true? primary?)
                          :desig/valid-from date))))
