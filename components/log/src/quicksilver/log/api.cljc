(ns quicksilver.log.api
  (:require [malli.core :as m]
            [quicksilver.log.core :as core]
            [quicksilver.log.format :as fmt]
            [quicksilver.log.id :as id]
            [quicksilver.log.schema :as schema]))

(def log-kind schema/log-kind)
(def log-entry-input schema/log-entry-input)
(def log-entry schema/log-entry)
(def migration-namespace-uuid id/migration-namespace-uuid)

(def ^:private normalization-result
  [:or
   [:map [:ok [:= true]] [:data log-entry]]
   [:map
    [:ok [:= false]]
    [:error [:map [:code [:= :qs/invalid-input]] [:message :string] [:details :map]]]]])

(def ^:private timeline-entry
  [:map [:log/at schema/timestamp] [:log/sys-at schema/timestamp] [:log/id :uuid]])

(def ^:private view-options
  [:maybe [:map [:zone-id {:optional true} [:maybe :string]]]])

(def ^:private view-entry
  [:map
   [:log/id :uuid]
   [:log/kind log-kind]
   [:log/body :string]
   [:log/tz :string]
   [:log/tags [:vector :keyword]]
   [:local-time [:or [:= :day] [:re #"^\d{2}:\d{2}$"]]]
   [:different-zone? :boolean]
   [:retroactive? :boolean]
   [:recorded-day [:maybe schema/day]]])

(def ^:private day-view
  [:map
   [:day schema/day]
   [:zone-id :string]
   [:entries [:vector view-entry]]
   [:checkpoints [:vector view-entry]]])

(m/=> validate-input [:=> [:cat :any] :boolean])
(defn validate-input [input]
  (schema/validate-input input))

(m/=> explain-input [:=> [:cat :any] [:maybe [:or :map [:vector :string]]]])
(defn explain-input [input]
  (schema/explain-input input))

(m/=> uuid-v7
      [:function
       [:=> [:cat] :uuid]
       [:=> [:cat [:and integer? [:>= 0] [:<= 0xffffffffffff]]] :uuid]])
(defn uuid-v7
  ([] (id/uuid-v7))
  ([timestamp-ms] (id/uuid-v7 timestamp-ms)))

(m/=> uuid-v5 [:=> [:cat :uuid :string] :uuid])
(defn uuid-v5 [namespace-uuid name-string]
  (id/uuid-v5 namespace-uuid name-string))

(m/=> migration-id [:=> [:cat [:or :string :keyword] :string] :uuid])
(defn migration-id [source source-key]
  (id/migration-id source source-key))

(m/=> valid-zone-id? [:=> [:cat :any] :boolean])
(defn valid-zone-id? [zone-id]
  (core/valid-zone-id? zone-id))

;; This helper can return extended years; normalization bounds stored days.
(m/=> instant->day [:=> [:cat schema/timestamp :string] :string])
(defn instant->day [instant zone-id]
  (core/instant->day instant zone-id))

;; Invalid entries and option values are reported in the domain envelope.
(m/=> normalize-entry
      [:function
       [:=> [:cat :any] normalization-result]
       [:=> [:cat :any [:maybe :map]] normalization-result]])
(defn normalize-entry
  "Normalize a log. :now and :zone-id can be injected; only backup restore opts into :preserve-sys-at?."
  ([entry] (core/normalize-entry entry))
  ([entry options] (core/normalize-entry entry options)))

(m/=> sort-timeline [:=> [:cat [:seqable timeline-entry]] [:vector timeline-entry]])
(defn sort-timeline [entries]
  (core/sort-timeline entries))

(m/=> summarize-prop-keys
      [:=>
       [:cat [:seqable [:map [:log/props {:optional true} [:maybe [:map-of :keyword :any]]]]]]
       [:map-of :keyword [:map [:count pos-int?] [:types [:map-of :keyword pos-int?]]]]])
(defn summarize-prop-keys
  "Return {:count n :types {type n}} for each observed property key."
  [entries]
  (core/summarize-prop-keys entries))

(m/=> retroactive?
      [:=> [:cat [:map [:log/at schema/timestamp] [:log/sys-at schema/timestamp] [:log/tz :string]]] :boolean])
(defn retroactive? [entry]
  (fmt/retroactive? entry))

(m/=> day->view-model
      [:function
       [:=> [:cat schema/day [:seqable log-entry]] day-view]
       [:=> [:cat schema/day [:seqable log-entry] view-options] day-view]])
(defn day->view-model
  "Build EDN for a body-local day. The view's :zone-id only affects zone annotations."
  ([day entries] (fmt/day->view-model day entries))
  ([day entries options] (fmt/day->view-model day entries options)))

(m/=> render-md [:=> [:cat day-view] :string])
(defn render-md [view-model]
  (fmt/render-md view-model))

(m/=> format-day->md
      [:function
       [:=> [:cat schema/day [:seqable log-entry]] :string]
       [:=> [:cat schema/day [:seqable log-entry] view-options] :string]])
(defn format-day->md
  ([day entries] (fmt/format-day->md day entries))
  ([day entries options] (fmt/format-day->md day entries options)))
