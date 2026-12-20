(ns quicksilver.log.schema
  (:require [clojure.string :as str]
            [malli.core :as m]
            [malli.error :as me]))

(def log-kind [:enum :entry :checkpoint])

(defn valid-instant? [value]
  (and (inst? value)
       #?(:clj (try
                 (integer? (inst-ms value))
                 (catch ArithmeticException _ false))
          :cljs (js/Number.isFinite (inst-ms value)))))

(def timestamp
  [:fn {:error/message "must be a valid instant"} valid-instant?])

(def day [:re #"^\d{4}-\d{2}-\d{2}$"])
(def ^:private zone-identifier [:string {:min 1}])
(def ^:private body-schema
  [:and :string
   [:fn {:error/message "must not be blank"}
    (fn [body] (and (string? body) (not (str/blank? body))))]])
(def ^:private tags [:set :keyword])
(def ^:private props [:map-of :keyword :any])

(def log-entry-input
  [:map
   [:log/id {:optional true} :uuid]
   [:log/at {:optional true} timestamp]
   [:log/sys-at {:optional true} timestamp]
   [:log/tz {:optional true} zone-identifier]
   [:log/day {:optional true} day]
   [:log/kind {:optional true :default :entry} log-kind]
   [:log/body body-schema]
   [:log/tags {:optional true} tags]
   [:log/props {:optional true} props]])

(def log-entry
  [:map
   [:log/id :uuid]
   [:log/at timestamp]
   [:log/sys-at timestamp]
   [:log/tz zone-identifier]
   [:log/day day]
   [:log/kind log-kind]
   [:log/body body-schema]
   [:log/tags {:optional true} tags]
   [:log/props {:optional true} props]])

(def ^:private input-validator (m/validator log-entry-input))
(def ^:private input-explainer (m/explainer log-entry-input))

(defn validate-input [input]
  (input-validator input))

(defn explain-input [input]
  (some-> (input-explainer input) me/humanize))
