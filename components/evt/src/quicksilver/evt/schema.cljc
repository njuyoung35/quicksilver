(ns quicksilver.evt.schema
  (:require [malli.core :as m]
            [malli.error :as me]
            [quicksilver.proto.api :as proto]))

(def evt-kind
  [:fn {:error/message "must be a namespace-qualified keyword"}
   (fn [value]
     (and (keyword? value)
          (some? (namespace value))))])

(def archive-mode [:enum :zst :none])

(def evt
  [:map {:closed true}
   [:evt/id :uuid]
   [:evt/at proto/timestamp]
   [:evt/sys-at proto/timestamp]
   [:evt/kind evt-kind]
   [:evt/source proto/non-blank-string]
   [:evt/summary proto/non-blank-string]
   [:evt/refs {:optional true} [:set :uuid]]
   [:evt/run {:optional true} :uuid]
   [:evt/pinned? {:optional true} :boolean]
   [:evt/props {:optional true} proto/props-schema]])

(def evt-input
  [:map {:closed true}
   [:evt/id {:optional true} :uuid]
   [:evt/dedupe-key {:optional true} proto/non-blank-string]
   [:evt/at {:optional true} proto/timestamp]
   [:evt/kind evt-kind]
   [:evt/source proto/non-blank-string]
   [:evt/summary proto/non-blank-string]
   [:evt/refs {:optional true} [:set :uuid]]
   [:evt/run {:optional true} :uuid]
   [:evt/pinned? {:optional true} :boolean]
   [:evt/props {:optional true} proto/props-schema]])

(def evt-retention-rule
  [:map {:closed true}
   [:archive archive-mode]
   [:retain-days {:optional true} [:maybe [:int {:min 1 :max 3650}]]]])

(def evt-policy-table [:map-of :keyword evt-retention-rule])

(def evt-gc-disposition
  [:enum :keep :protected-pin :protected-ref :archive-required :delete])

(def evt-gc-item
  [:map {:closed true}
   [:evt-id :uuid]
   [:kind evt-kind]
   [:disposition evt-gc-disposition]
   [:expires-at [:maybe proto/timestamp]]])

(def evt-gc-report
  [:map {:closed true}
   [:now proto/timestamp]
   [:scanned [:int {:min 0}]]
   [:keep-count [:int {:min 0}]]
   [:protected-by-pin [:int {:min 0}]]
   [:protected-by-ref [:int {:min 0}]]
   [:archive-required [:int {:min 0}]]
   [:delete-ids [:vector :uuid]]
   [:items [:vector evt-gc-item]]])

(def evt-gc-options
  [:map
   [:now proto/timestamp]
   [:policy {:optional true} [:maybe evt-policy-table]]
   [:protected-ids {:optional true} [:maybe [:seqable [:or :uuid :string]]]]
   [:allow-purge-archived? {:optional true} [:maybe :boolean]]])

(def evt-normalization (proto/result-envelope evt))

(defn- input-errors [input-schema]
  (let [valid? (m/validator input-schema)
        explain (m/explainer input-schema)]
    (fn [input]
      (when-not (valid? input)
        (me/humanize (explain input))))))

(def evt-input-errors (input-errors evt-input))
