(ns quicksilver.server.schema
  (:require [integrant.core :as ig]
            [malli.core :as m]
            [malli.error :as me]
            [quicksilver.log.api :as log])
  (:import [java.time LocalDate]
           [java.time.format DateTimeParseException]
           [org.httpkit.server HttpServer]))

(def day-key
  [:and
   [:re #"^\d{4}-\d{2}-\d{2}$"]
   [:fn {:error/message "expected a valid calendar date"}
    (fn [value]
      (and (string? value)
           (try
             (LocalDate/parse value)
             true
             (catch DateTimeParseException _ false))))]])

(def zone-id
  [:fn {:error/message "expected a valid IANA time zone id"} log/valid-zone-id?])

(defn- store-connection? [value]
  (and (instance? clojure.lang.IDeref value)
       (some? @value)))

(def store-connection
  [:fn {:error/message "expected an open Datalevin connection"} store-connection?])

(def ring-handler-fn
  [:fn {:error/message "expected a Ring handler function"} fn?])

(def http-server
  [:fn {:error/message "expected a running http-kit server"}
   (fn [value] (instance? HttpServer value))])

(def http-component
  [:map
   [:server http-server]
   [:host [:string {:min 1}]]
   [:port [:int {:min 0 :max 65535}]]])

(def system-handle
  [:map
   [:qs.server/store store-connection]
   [:qs.server/handler ring-handler-fn]
   [:qs.server/http http-component]])

(def server-config
  [:map
   [:db-path [:string {:min 1}]]
   [:host [:string {:min 1}]]
   [:port [:int {:min 0 :max 65535}]]])

(def config-overrides
  [:map
   [:db-path {:optional true} [:string {:min 1}]]
   [:host {:optional true} [:string {:min 1}]]
   [:port {:optional true} [:int {:min 0 :max 65535}]]])

(def integrant-ref
  [:fn {:error/message "expected an Integrant reference"} ig/ref?])

(def integrant-config
  [:map
   [:qs.server/store [:map
                      [:db-path [:string {:min 1}]]]]
   [:qs.server/handler [:map
                        [:conn integrant-ref]]]
   [:qs.server/http [:map
                     [:handler integrant-ref]
                     [:host [:string {:min 1}]]
                     [:port [:int {:min 0 :max 65535}]]]]])

(def error-envelope
  [:map
   [:ok [:= false]]
   [:error [:map
            [:code [:enum :qs/invalid-input :qs/unauthorized :qs/not-found :qs/internal-error]]
            [:message :string]
            [:details :map]]]])

(defn- success-envelope [data-schema]
  [:map
   [:ok [:= true]]
   [:data data-schema]
   [:meta [:map [:tx-id :int]]]])

(def health-data
  [:map
   [:status [:= :ok]]])

(def stats-data
  [:map
   [:logs nat-int?]
   [:days nat-int?]])

(def day-entity
  [:map
   [:day/key day-key]
   [:day/focus {:optional true} :string]
   [:day/updated-at inst?]
   [:day/tz [:string {:min 1}]]])

(def stored-log-entry log/log-entry)

(def day-view
  [:map
   [:day day-key]
   [:zone-id zone-id]
   [:focus [:maybe :string]]
   [:day-entity [:maybe day-entity]]
   [:entries [:vector stored-log-entry]]
   [:checkpoints [:vector stored-log-entry]]
   [:retroactive-recorded [:vector stored-log-entry]]])

(def prop-summary
  [:map-of :keyword
   [:map
    [:count pos-int?]
    [:types [:map-of :keyword pos-int?]]]])

(def append-data
  [:map
   [:inserted nat-int?]
   [:skipped nat-int?]
   [:entries [:vector stored-log-entry]]])

(def response-envelope
  [:or
   (success-envelope health-data)
   (success-envelope stats-data)
   (success-envelope day-view)
   (success-envelope [:vector stored-log-entry])
   (success-envelope prop-summary)
   (success-envelope append-data)
   (success-envelope day-entity)
   error-envelope])

(def log-entry-body log/log-entry-input)

(def log-entries-body [:vector log-entry-body])

(def day-focus-input
  [:map
   [:day/key day-key]
   [:day/focus {:optional true} [:maybe :string]]
   [:day/tz {:optional true} [:maybe zone-id]]
   [:now {:optional true} [:maybe inst?]]])

(def day-view-query
  [:map
   [:zone-id {:optional true} zone-id]
   [:include-retroactive? {:optional true} :boolean]])

(def query-logs-query
  [:map
   [:axis {:optional true} [:enum :valid :recorded]]
   [:from {:optional true} inst?]
   [:to {:optional true} inst?]
   [:tags {:optional true} [:set :keyword]]
   [:text {:optional true} [:string {:min 1}]]
   [:limit {:optional true} [:int {:min 1}]]])

(def ^:private day-key-validator (m/validator day-key))
(def ^:private day-key-explainer (m/explainer day-key))
(def ^:private day-view-query-validator (m/validator day-view-query))
(def ^:private day-view-query-explainer (m/explainer day-view-query))
(def ^:private query-logs-query-validator (m/validator query-logs-query))
(def ^:private query-logs-query-explainer (m/explainer query-logs-query))
(def ^:private log-entry-body-validator (m/validator log-entry-body))
(def ^:private log-entry-body-explainer (m/explainer log-entry-body))
(def ^:private log-entries-body-validator (m/validator log-entries-body))
(def ^:private log-entries-body-explainer (m/explainer log-entries-body))
(def ^:private day-focus-input-validator (m/validator day-focus-input))
(def ^:private day-focus-input-explainer (m/explainer day-focus-input))
(def ^:private response-envelope-validator (m/validator response-envelope))
(def ^:private response-envelope-explainer (m/explainer response-envelope))
(def ^:private server-config-validator (m/validator server-config))
(def ^:private server-config-explainer (m/explainer server-config))
(def ^:private config-overrides-validator (m/validator config-overrides))
(def ^:private config-overrides-explainer (m/explainer config-overrides))

(defn valid-day-key? [value]
  (day-key-validator value))

(defn explain-day-key [value]
  (some-> (day-key-explainer value) me/humanize))

(defn valid-day-view-query? [value]
  (day-view-query-validator value))

(defn explain-day-view-query [value]
  (some-> (day-view-query-explainer value) me/humanize))

(defn valid-query-logs-query? [value]
  (query-logs-query-validator value))

(defn explain-query-logs-query [value]
  (some-> (query-logs-query-explainer value) me/humanize))

(defn valid-log-entry-body? [value]
  (log-entry-body-validator value))

(defn explain-log-entry-body [value]
  (some-> (log-entry-body-explainer value) me/humanize))

(defn valid-log-entries-body? [value]
  (log-entries-body-validator value))

(defn explain-log-entries-body [value]
  (some-> (log-entries-body-explainer value) me/humanize))

(defn valid-day-focus-input? [value]
  (day-focus-input-validator value))

(defn explain-day-focus-input [value]
  (some-> (day-focus-input-explainer value) me/humanize))

(defn valid-response-envelope? [value]
  (response-envelope-validator value))

(defn explain-response-envelope [value]
  (some-> (response-envelope-explainer value) me/humanize))

(defn valid-server-config? [value]
  (server-config-validator value))

(defn explain-server-config [value]
  (some-> (server-config-explainer value) me/humanize))

(defn valid-config-overrides? [value]
  (config-overrides-validator value))

(defn explain-config-overrides [value]
  (some-> (config-overrides-explainer value) me/humanize))
