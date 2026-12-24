(ns quicksilver.proto.api
  (:require [malli.core :as m]
            [quicksilver.proto.props :as props]
            [quicksilver.proto.schema :as schema]
            [quicksilver.proto.time :as time]))

(def non-blank-string schema/non-blank-string)
(def iso-day schema/iso-day)
(def iana-tz schema/iana-tz)
(def tags schema/tags)
(def props-schema schema/props-schema)
(def timestamp schema/timestamp)
(def error-code schema/error-code)
(def error-body schema/error-body)
(def error-envelope schema/error-envelope)
(def prop-summary schema/prop-summary)

(defn result-envelope
  "Build a Malli result schema for data-schema. By default transaction metadata
   is optional; a supplied meta-schema makes metadata required on success."
  ([data-schema] (schema/result-envelope data-schema))
  ([data-schema meta-schema] (schema/result-envelope data-schema meta-schema)))

(defn ok
  "Wrap data in a success envelope; the caller's result schema defines its data and metadata."
  ([data] {:ok true :data data})
  ([data metadata] {:ok true :data data :meta metadata}))

(m/=> err
      [:function
       [:=> [:cat schema/error-code :string] schema/error-envelope]
       [:=> [:cat schema/error-code :string schema/props-schema] schema/error-envelope]])
(defn err
  "Wrap a domain error; omitted keyword-keyed details default to an empty map."
  ([code message] (err code message {}))
  ([code message details] {:ok false :error {:code code :message message :details details}}))

;; These predicates test raw values, including non-string zones and non-instant times.
(m/=> iana-tz? [:=> [:cat :any] :boolean])
(defn iana-tz? [zone-id]
  (time/iana-tz? zone-id))

(m/=> valid-instant? [:=> [:cat :any] :boolean])
(defn valid-instant? [value]
  (time/valid-instant? value))

(m/=> ->date [:=> [:cat schema/timestamp] schema/timestamp])
(defn ->date
  "Convert an instant to a host Date at millisecond precision."
  [instant]
  (time/->date instant))

;; Keep host zone parsing and allow extended years in the projection; callers can
;; use iana-tz and iso-day to constrain the zones and days they store.
(m/=> zoned-day [:=> [:cat schema/timestamp :string] :string])
(defn zoned-day [instant zone-id]
  (time/zoned-day instant zone-id))

(m/=> local-hm [:=> [:cat schema/timestamp :string] schema/local-hm])
(defn local-hm [instant zone-id]
  (time/local-hm instant zone-id))

;; Raw props must return the domain error envelope, not an instrumentation error.
(m/=> normalize-props [:=> [:cat :any] schema/props-result])
(defn normalize-props
  "Default nil to an empty props map, preserve valid maps, and explain invalid props."
  [props]
  (if-let [validation (props/explain-props props)]
    (err :qs/invalid-input "Invalid props" {:validation validation})
    (ok (or props {}))))

(m/=> summarize-props [:=> [:cat [:seqable [:maybe schema/props-schema]]] schema/prop-summary])
(defn summarize-props
  "Count occurrences and value types per property key across a collection of maps."
  [props-maps]
  (props/summarize-props props-maps))
