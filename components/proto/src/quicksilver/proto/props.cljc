(ns quicksilver.proto.props
  (:require [malli.core :as m]
            [malli.error :as me]
            [quicksilver.proto.schema :as schema]))

(def ^:private props-explainer (m/explainer [:maybe schema/props-schema]))

(defn explain-props [props]
  (some-> (props-explainer props) me/humanize))

(defn- prop-type [value]
  (cond
    (nil? value) :nil
    (boolean? value) :boolean
    (string? value) :string
    (keyword? value) :keyword
    (symbol? value) :symbol
    (uuid? value) :uuid
    (inst? value) :instant
    (integer? value) :integer
    (number? value) :number
    (map? value) :map
    (vector? value) :vector
    (set? value) :set
    (sequential? value) :sequential
    :else :other))

(defn summarize-props [props-maps]
  (reduce (fn [summary props]
            (reduce-kv (fn [acc prop-key value]
                         (-> acc
                             (update-in [prop-key :count] (fnil inc 0))
                             (update-in [prop-key :types (prop-type value)] (fnil inc 0))))
                       summary
                       (or props {})))
          {} props-maps))
