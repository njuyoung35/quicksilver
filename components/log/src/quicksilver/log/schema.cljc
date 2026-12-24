(ns quicksilver.log.schema
  (:require [malli.core :as m]
            [malli.error :as me]
            [quicksilver.proto.api :as proto]))

(def log-kind [:enum :entry :checkpoint])

(defn valid-instant? [value]
  (proto/valid-instant? value))

(def timestamp proto/timestamp)
(def day proto/iso-day)
(def ^:private day-validator (m/validator day))

(defn valid-day? [value]
  (day-validator value))

;; Keep the legacy schema permissive; normalization reports invalid IANA zones.
(def ^:private zone-identifier [:string {:min 1}])

(def log-entry-input
  [:map
   [:log/id {:optional true} :uuid]
   [:log/at {:optional true} timestamp]
   [:log/sys-at {:optional true} timestamp]
   [:log/tz {:optional true} zone-identifier]
   [:log/day {:optional true} day]
   [:log/kind {:optional true :default :entry} log-kind]
   [:log/body proto/non-blank-string]
   [:log/tags {:optional true} proto/tags]
   [:log/props {:optional true} proto/props-schema]])

(def log-entry
  [:map
   [:log/id :uuid]
   [:log/at timestamp]
   [:log/sys-at timestamp]
   [:log/tz zone-identifier]
   [:log/day day]
   [:log/kind log-kind]
   [:log/body proto/non-blank-string]
   [:log/tags {:optional true} proto/tags]
   [:log/props {:optional true} proto/props-schema]])

(def prop-summary-entry
  [:map [:log/props {:optional true} [:maybe proto/props-schema]]])

(def prop-summary proto/prop-summary)

(def ^:private input-validator (m/validator log-entry-input))
(def ^:private input-explainer (m/explainer log-entry-input))

(defn validate-input [input]
  (input-validator input))

(defn explain-input [input]
  (some-> (input-explainer input) me/humanize))
