(ns quicksilver.store.schema
  (:require [datalevin.core :as d]
            [malli.core :as m]
            [malli.error :as me]
            [quicksilver.log.api :as log])
  (:import [java.io File]
           [java.nio.file Path]))

(def datalevin-schema
  {:log/id {:db/valueType :db.type/uuid
            :db/unique :db.unique/identity}
   :log/at {:db/valueType :db.type/instant}
   :log/sys-at {:db/valueType :db.type/instant}
   :log/tz {:db/valueType :db.type/string}
   :log/day {:db/valueType :db.type/string}
   :log/kind {:db/valueType :db.type/keyword}
   :log/body {:db/valueType :db.type/string
              :db/fulltext true}
   :log/tags {:db/valueType :db.type/keyword
              :db/cardinality :db.cardinality/many}
   :log/props {}
   :day/key {:db/valueType :db.type/string
             :db/unique :db.unique/identity}
   :day/focus {:db/valueType :db.type/string}
   :day/updated-at {:db/valueType :db.type/instant}
   :day/tz {:db/valueType :db.type/string}})

(def day-key [:re #"^\d{4}-\d{2}-\d{2}$"])

(def path-like
  [:or
   :string
   [:fn {:error/message "expected a string, java.io.File, or java.nio.file.Path"}
    (fn [value]
      (or (instance? File value)
          (instance? Path value)))]])

(def conn
  [:fn {:error/message "expected a Datalevin connection"} d/conn?])

(defn- conn-or-db? [value]
  (or (d/conn? value)
      (d/db? value)))

(def conn-or-db
  [:fn {:error/message "expected a Datalevin connection or database"} conn-or-db?])

(def write-options
  [:map
   [:now {:optional true} inst?]
   [:zone-id {:optional true} [:string {:min 1}]]])

(def day-view-options
  [:map
   [:zone-id {:optional true} [:string {:min 1}]]
   [:include-retroactive? {:optional true} :boolean]])

(def query-logs-options
  [:map
   [:axis {:optional true} [:enum :valid :recorded]]
   [:from {:optional true} inst?]
   [:to {:optional true} inst?]
   [:tags {:optional true} [:set :keyword]]
   [:text {:optional true} [:string {:min 1}]]
   [:prop-filter {:optional true} [:or [:map-of :keyword :any] fn?]]
   [:limit {:optional true} [:int {:min 1}]]])

(def export-day-options
  [:map
   [:zone-id {:optional true} [:string {:min 1}]]])

(def day-input
  [:map
   [:day/key day-key]
   [:day/focus {:optional true} [:maybe :string]]
   [:day/tz {:optional true} [:maybe :string]]
   [:now {:optional true} [:maybe inst?]]])

(def day-entity
  [:map
   [:day/key day-key]
   [:day/focus {:optional true} :string]
   [:day/updated-at inst?]
   [:day/tz [:string {:min 1}]]])

(def stored-log-entry log/log-entry)

(def error-envelope
  [:map
   [:ok [:= false]]
   [:error [:map
            [:code [:enum :qs/invalid-input :qs/unauthorized :qs/not-found :qs/internal]]
            [:message :string]
            [:details :map]]]])

(def stats
  [:map
   [:logs nat-int?]
   [:days nat-int?]
   [:tx-id :int]])

(def append-result
  [:or
   [:map
    [:ok [:= true]]
    [:data [:map
            [:inserted nat-int?]
            [:skipped nat-int?]
            [:entries [:vector stored-log-entry]]]]
    [:meta [:map [:tx-id :int]]]]
   error-envelope])

(def set-day-focus-result
  [:or
   [:map
    [:ok [:= true]]
    [:data day-entity]
    [:meta [:map [:tx-id :int]]]]
   error-envelope])

(def day-view
  [:map
   [:day day-key]
   [:zone-id [:string {:min 1}]]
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

(def export-day-result
  [:map
   [:ok [:= true]]
   [:data [:map
           [:path :string]
           [:day day-key]]]
   [:meta [:map [:tx-id :int]]]])

(def export-edn-result
  [:map
   [:ok [:= true]]
   [:data [:map
           [:path :string]
           [:logs nat-int?]
           [:days nat-int?]]]
   [:meta [:map [:tx-id :int]]]])

(def import-edn-result
  [:or
   [:map
    [:ok [:= true]]
    [:data [:map
            [:logs [:map
                    [:inserted nat-int?]
                    [:skipped nat-int?]]]
            [:days [:map [:restored nat-int?]]]]]
    [:meta [:map [:tx-id :int]]]]
   error-envelope])

(def log-dump
  [:map
   [:version [:= 1]]
   [:exported-at inst?]
   [:logs [:vector stored-log-entry]]
   [:days [:vector day-entity]]])

(def export-snapshot-result
  [:map
   [:ok [:= true]]
   [:data log-dump]
   [:meta [:map [:tx-id :int]]]])

(def backup-options
  [:map
   [:require-checksum? {:optional true} :boolean]])

(def backup-result
  [:or
   [:map
    [:ok [:= true]]
    [:data [:map
            [:logs nat-int?]
            [:days nat-int?]
            [:sha256 [:re #"^[0-9a-f]{64}$"]]]]
    [:meta [:map [:tx-id :int]]]]
   error-envelope])

(def ^:private day-input-validator (m/validator day-input))
(def ^:private day-input-explainer (m/explainer day-input))
(def ^:private query-options-validator (m/validator query-logs-options))
(def ^:private query-options-explainer (m/explainer query-logs-options))
(def ^:private log-dump-validator (m/validator log-dump))
(def ^:private log-dump-explainer (m/explainer log-dump))

(defn valid-day-input? [input]
  (day-input-validator input))

(defn explain-day-input [input]
  (some-> (day-input-explainer input) me/humanize))

(defn valid-query-options? [options]
  (query-options-validator options))

(defn explain-query-options [options]
  (some-> (query-options-explainer options) me/humanize))

(defn valid-log-dump? [dump]
  (log-dump-validator dump))

(defn explain-log-dump [dump]
  (some-> (log-dump-explainer dump) me/humanize))
