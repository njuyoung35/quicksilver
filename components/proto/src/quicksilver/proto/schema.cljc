(ns quicksilver.proto.schema
  (:require [clojure.string :as str]
            [quicksilver.proto.time :as time]))

(def non-blank-string
  [:and :string
   [:fn {:error/message "must not be blank"}
    (fn [value] (and (string? value) (not (str/blank? value))))]])

(def iso-day
  "Four-digit YYYY-MM-DD shape, not calendar validation."
  [:re #"^\d{4}-\d{2}-\d{2}$"])

(def iana-tz
  [:fn {:error/message "must be a valid IANA time zone"} time/iana-tz?])

(def tags [:set :keyword])
(def props-schema [:map-of :keyword :any])

(def timestamp
  [:fn {:error/message "must be a valid instant"} time/valid-instant?])

(def error-code [:enum :qs/invalid-input :qs/not-found :qs/conflict :qs/internal])

(def error-body
  [:map {:closed true}
   [:code error-code]
   [:message :string]
   [:details props-schema]])

(def error-envelope
  [:map {:closed true}
   [:ok [:= false]]
   [:error error-body]])

(defn- result-with-meta [data-schema meta-entry]
  [:or
   [:map {:closed true} [:ok [:= true]] [:data data-schema] meta-entry]
   error-envelope])

(defn result-envelope
  ([data-schema]
   (result-with-meta data-schema [:meta {:optional true} [:map [:tx-id :int]]]))
  ([data-schema meta-schema]
   (result-with-meta data-schema [:meta meta-schema])))

(def prop-summary
  [:map-of :keyword [:map [:count pos-int?] [:types [:map-of :keyword pos-int?]]]])

(def props-result (result-envelope props-schema))
(def local-hm [:re #"^\d{2}:\d{2}$"])
