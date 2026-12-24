(ns quicksilver.horizon.schema
  (:require [quicksilver.proto.api :as proto]
            [quicksilver.ttt.api :as ttt]))

(def ^:private tiers [:focus :surface :horizon :reference :deep])
(def tier (into [:enum] tiers))
(def tier-rank (zipmap tiers (range 1 (inc (count tiers)))))
(def timestamp proto/timestamp)

(def entity-facts
  [:map {:closed true}
   [:entity/id :uuid]
   [:ttt/state ttt/ttt-state]
   [:ttt/entered-at timestamp]
   [:ttt/touched-at timestamp]
   [:ttt/rule {:optional true} :keyword]
   [:ttt/until {:optional true} timestamp]
   [:ttt/due-at {:optional true} timestamp]
   [:facts/tags {:optional true} proto/tags]
   [:facts/last-mention-at {:optional true} timestamp]
   [:facts/mention-count-30d {:optional true} nat-int?]
   [:facts/display-sign {:optional true} proto/non-blank-string]])

(defn- bounds-schema [endpoint]
  [:and
   [:map {:closed true} [:min {:optional true} endpoint] [:max {:optional true} endpoint]]
   [:fn {:error/message "min must be less than or equal to max"}
    (fn [{minimum :min maximum :max}]
      (or (nil? minimum) (nil? maximum) (<= minimum maximum)))]])

(def ^:private nonnegative-bounds (bounds-schema nat-int?))
(def ^:private signed-bounds (bounds-schema :int))
(def ^:private flags [:set :keyword])

(def match-when
  [:map {:closed true}
   [:states {:optional true} [:set {:min 1} ttt/ttt-state]]
   [:rule {:optional true} :keyword]
   [:tags-all {:optional true} proto/tags]
   [:idle-days {:optional true} nonnegative-bounds]
   [:age-days {:optional true} nonnegative-bounds]
   [:due-in-days {:optional true} signed-bounds]
   [:mention-count-30d {:optional true} nonnegative-bounds]])

(def lens-rule
  [:map {:closed true}
   [:when match-when]
   [:tier tier]
   [:flags {:optional true} flags]])

(def lens-policy
  [:map {:closed true}
   [:lens/id :keyword]
   [:lens/desc proto/non-blank-string]
   [:lens/rules [:vector lens-rule]]
   [:lens/default tier]
   [:lens/show [:set tier]]
   [:lens/wip-max {:optional true} nat-int?]])

(def projected-entity
  (into entity-facts
        [[:effective-touched-at timestamp]
         [:idle-days nat-int?]
         [:age-days nat-int?]
         [:due-in-days [:maybe :double]]
         [:tier tier]
         [:rank [:int {:min 1 :max (count tiers)}]]
         [:visible? :boolean]
         [:flags flags]]))

(def facts-seq [:seqable entity-facts])
(def horizon-options [:maybe [:map {:closed true} [:include-hidden? {:optional true} :boolean]]])

(def horizon-summary
  [:map {:closed true}
   [:lens-id :keyword]
   [:total nat-int?]
   [:visible nat-int?]
   [:counts-by-tier [:map-of {:min (count tiers) :max (count tiers)} tier nat-int?]]
   [:focus-wip nat-int?]
   [:wip-max [:maybe nat-int?]]
   [:wip-overflow? :boolean]
   [:flagged-count nat-int?]])

(def horizon-view
  [:map {:closed true}
   [:items [:vector projected-entity]]
   [:summary horizon-summary]])
