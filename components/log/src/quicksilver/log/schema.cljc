(ns quicksilver.log.schema
  (:require [clojure.string :as str]
            [malli.core :as m]
            [malli.error :as me]))

(def LogKind [:enum :entry :checkpoint])

(defn valid-instant? [value]
  (and (inst? value)
       #?(:clj (try
                 (integer? (inst-ms value))
                 (catch ArithmeticException _ false))
          :cljs (js/Number.isFinite (inst-ms value)))))

(def ^:private Timestamp
  [:fn {:error/message "must be a valid instant"} valid-instant?])

(def ^:private Day [:re #"^\d{4}-\d{2}-\d{2}$"])
(def ^:private ZoneIdentifier [:string {:min 1}])
(def ^:private Body
  [:and :string
   [:fn {:error/message "must not be blank"}
    (fn [body] (and (string? body) (not (str/blank? body))))]])
(def ^:private Tags [:set :keyword])
(def ^:private Props [:map-of :keyword :any])

(def LogEntryInput
  [:map
   [:log/id {:optional true} :uuid]
   [:log/at {:optional true} Timestamp]
   [:log/sys-at {:optional true} Timestamp]
   [:log/tz {:optional true} ZoneIdentifier]
   [:log/day {:optional true} Day]
   [:log/kind {:optional true :default :entry} LogKind]
   [:log/body Body]
   [:log/tags {:optional true} Tags]
   [:log/props {:optional true} Props]])

(def LogEntry
  [:map
   [:log/id :uuid]
   [:log/at Timestamp]
   [:log/sys-at Timestamp]
   [:log/tz ZoneIdentifier]
   [:log/day Day]
   [:log/kind LogKind]
   [:log/body Body]
   [:log/tags {:optional true} Tags]
   [:log/props {:optional true} Props]])

(def ^:private input-validator (m/validator LogEntryInput))
(def ^:private input-explainer (m/explainer LogEntryInput))

(defn validate-input [input]
  (input-validator input))

(defn explain-input [input]
  (some-> (input-explainer input) me/humanize))
