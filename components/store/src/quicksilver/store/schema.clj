(ns quicksilver.store.schema
  (:require [malli.core :as m]
            [malli.error :as me]
            [quicksilver.log.api :as log]))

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

(def day-input
  [:map
   [:day/key day-key]
   [:day/focus {:optional true} [:maybe :string]]
   [:day/tz {:optional true} [:maybe :string]]
   [:now {:optional true} [:maybe inst?]]])

(def day-entity
  [:map
   [:day/key day-key]
   [:day/focus {:optional true} [:maybe :string]]
   [:day/updated-at inst?]
   [:day/tz [:string {:min 1}]]])

(def log-query-options
  [:map
   [:axis {:optional true} [:maybe [:enum :valid :recorded]]]
   [:from {:optional true} [:maybe inst?]]
   [:to {:optional true} [:maybe inst?]]
   [:tags {:optional true} [:maybe [:set :keyword]]]
   [:text {:optional true} [:maybe [:string {:min 1}]]]
   [:prop-filter {:optional true} [:maybe [:or [:map-of :keyword :any] fn?]]]
   [:limit {:optional true} [:maybe [:int {:min 1}]]]])

(def log-dump
  [:map
   [:version [:= 1]]
   [:exported-at inst?]
   [:logs [:vector log/log-entry]]
   [:days [:vector day-entity]]])

(def ^:private day-input-validator (m/validator day-input))
(def ^:private day-input-explainer (m/explainer day-input))
(def ^:private query-options-validator (m/validator log-query-options))
(def ^:private query-options-explainer (m/explainer log-query-options))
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
