(ns quicksilver.entity.schema
  (:require [malli.core :as m]
            [malli.error :as me]
            [quicksilver.entity.normalize :as normalize]
            [quicksilver.proto.api :as proto]))

(defn anchor-id? [value]
  (and (uuid? value)
       (some? (re-matches #"[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-7[0-9A-Fa-f]{3}-[89ABab][0-9A-Fa-f]{3}-[0-9A-Fa-f]{12}"
                          (str value)))))

(def anchor-id [:fn {:error/message "must be an RFC 9562 UUIDv7"} anchor-id?])
(def anchor-status [:enum :active :merged :archived])
(def desig-scheme [:enum :code :handle :label :nick :uri])

(def anchor-input
  [:map {:closed true}
   [:anchor/id {:optional true} anchor-id]
   [:anchor/tags {:optional true} proto/tags]
   [:anchor/props {:optional true} proto/props-schema]])

(defn- valid-merge? [anchor]
  (and (map? anchor)
       (if (= :merged (:anchor/status anchor))
         (and (some? (:anchor/merged-into anchor))
              (not= (:anchor/id anchor) (:anchor/merged-into anchor)))
         (not (contains? anchor :anchor/merged-into)))))

(def anchor
  [:and
   [:map {:closed true}
    [:anchor/id anchor-id]
    [:anchor/status anchor-status]
    [:anchor/created-at proto/timestamp]
    [:anchor/updated-at proto/timestamp]
    [:anchor/merged-into {:optional true} anchor-id]
    [:anchor/tags {:optional true} proto/tags]
    [:anchor/props {:optional true} proto/props-schema]]
   [:fn {:error/message "only a merged anchor must point to a different anchor"
         :error/path [:anchor/merged-into]}
    valid-merge?]])

(defn- canonical-norm [desig]
  (normalize/normalize-sign (:desig/scheme desig) (:desig/value desig)))

(def desig-input
  [:and
   [:map {:closed true}
    [:desig/id {:optional true} anchor-id]
    [:desig/target anchor-id]
    [:desig/scheme desig-scheme]
    [:desig/value proto/non-blank-string]
    [:desig/primary? {:optional true :default false} :boolean]
    [:desig/props {:optional true} proto/props-schema]]
   [:fn {:error/message "invalid designation value for its scheme"
         :error/path [:desig/value]}
    (comp some? canonical-norm)]])

(def desig
  [:and
   [:map {:closed true}
    [:desig/id anchor-id]
    [:desig/target anchor-id]
    [:desig/scheme desig-scheme]
    [:desig/value proto/non-blank-string]
    [:desig/norm proto/non-blank-string]
    [:desig/primary? :boolean]
    [:desig/valid-from proto/timestamp]
    [:desig/retired-at {:optional true} proto/timestamp]
    [:desig/props {:optional true} proto/props-schema]]
   [:fn {:error/message "must match the canonical designation value"
         :error/path [:desig/norm]}
    (fn [record] (= (:desig/norm record) (canonical-norm record)))]
   [:fn {:error/message "a retired designation cannot be primary"
         :error/path [:desig/primary?]}
    (fn [record] (not (and (some? (:desig/retired-at record)) (:desig/primary? record))))]])

(def anchor-normalization (proto/result-envelope anchor))
(def desig-normalization (proto/result-envelope desig))
(def canonical-sign proto/non-blank-string)
(def sign [:or :uuid :string])

(def unique-key-input
  [:map
   [:desig/scheme desig-scheme]
   [:desig/norm canonical-sign]
   [:desig/retired-at {:optional true} [:maybe proto/timestamp]]])

(def sign-candidates
  [:vector
   [:or
    [:map {:closed true} [:scheme [:= :id]] [:value :uuid]]
    [:map {:closed true} [:scheme desig-scheme] [:value canonical-sign]]]])

(def desig-candidates [:maybe [:seqable desig]])

(def desig-selection
  [:or
   [:map {:closed true} [:status [:= :selected]] [:desig desig]]
   [:map {:closed true} [:status [:enum :ambiguous :not-found]]]])

(def anchor-lookup [:=> [:cat :uuid] [:maybe anchor]])
(def desig-lookup [:=> [:cat desig-scheme canonical-sign] desig-candidates])

(def max-merge-hops 16)
(def ^:private redirect-chain [:vector {:min 1 :max (inc max-merge-hops)} anchor-id])

(def merge-chain-result
  (proto/result-envelope
   [:map {:closed true} [:anchor anchor] [:redirect-chain redirect-chain]]))

(def resolve-result
  [:or
   [:map {:closed true}
    [:status [:enum :resolved :redirected]]
    [:anchor anchor]
    [:matched-desig [:maybe desig]]
    [:redirect-chain redirect-chain]
    [:via [:enum :direct-id :active :retired-desig :merged-anchor]]]
   [:map {:closed true}
    [:status [:enum :ambiguous :not-found]]
    [:anchor :nil]
    [:matched-desig :nil]
    [:redirect-chain [:vector {:max 0} anchor-id]]
    [:via :nil]]])

(def resolve-outcome [:or resolve-result proto/error-envelope])

(defn- input-errors [input-schema]
  (let [valid? (m/validator input-schema)
        explain (m/explainer input-schema)]
    (fn [input]
      (when-not (valid? input)
        (me/humanize (explain input))))))

(def anchor-input-errors (input-errors anchor-input))
(def desig-input-errors (input-errors desig-input))
