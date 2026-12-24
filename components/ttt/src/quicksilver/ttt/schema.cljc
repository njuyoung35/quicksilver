(ns quicksilver.ttt.schema
  (:require [malli.core :as m]
            [malli.error :as me]
            [quicksilver.proto.api :as proto]))

(def ttt-state [:enum :inbox :active :snoozed :sealed :archived])

(defn terminal-state? [state]
  (contains? #{:sealed :archived} state))

(def ^:private fact-entries
  [[:ttt/target :uuid]
   [:ttt/state ttt-state]
   [:ttt/rule :keyword]
   [:ttt/entered-at proto/timestamp]
   [:ttt/touched-at proto/timestamp]
   [:ttt/until {:optional true} proto/timestamp]
   [:ttt/props {:optional true} proto/props-schema]])

(defn- until-matches-state? [fact]
  (and (map? fact)
       (let [state (:ttt/state fact)]
         (cond
           (= :snoozed state) (contains? fact :ttt/until)
           (terminal-state? state) (not (contains? fact :ttt/until))
           :else true))))

(defn- fact-schema [entries]
  [:and
   (into [:map {:closed true}] entries)
   [:fn {:error/message "is required for snoozed state and forbidden for terminal states"
         :error/path [:ttt/until]}
    until-matches-state?]])

(def ttt-fact (fact-schema fact-entries))
(def ttt-record (fact-schema (conj fact-entries [:ttt/due-at {:optional true} proto/timestamp])))

(def ^:private trigger-days [:int {:min 1 :max 3650}])

(defn- trigger-has-destination? [rule]
  (or (some? (:to rule))
      (not (or (:on-idle-days rule) (:on-age-days rule) (:on-until? rule)))))

(def state-rule
  [:and
   [:map {:closed true}
    [:on-idle-days {:optional true} trigger-days]
    [:on-age-days {:optional true} trigger-days]
    [:on-until? {:optional true} :boolean]
    [:to {:optional true} ttt-state]
    [:immutable? {:optional true} :boolean]]
   [:fn {:error/message "is required when a trigger is enabled" :error/path [:to]}
    trigger-has-destination?]])

(def ttt-rule [:map-of ttt-state state-rule])
(def ttt-rule-set [:map-of :keyword ttt-rule])

(def set-input
  [:map {:closed true}
   [:state ttt-state]
   [:rule :keyword]
   [:until {:optional true} proto/timestamp]
   [:props {:optional true} proto/props-schema]])

(def transition-input
  [:map {:closed true}
   [:to ttt-state]
   [:rule {:optional true} :keyword]
   [:until {:optional true} proto/timestamp]
   [:unseal? {:optional true} :boolean]
   [:props {:optional true} proto/props-schema]])

(def record-result (proto/result-envelope ttt-record))
(def optional-timestamp [:maybe proto/timestamp])
(def timestamp proto/timestamp)

(def janitor-entries
  [:seqable
   [:map {:closed true}
    [:record ttt-record]
    [:last-mention-at {:optional true} optional-timestamp]]])

(def janitor-item
  [:or
   [:map {:closed true}
    [:action [:= :extend]]
    [:reason [:= :recent-mention]]
    [:next-record ttt-record]]
   [:map {:closed true}
    [:action [:= :transition]]
    [:from ttt-state]
    [:to ttt-state]
    [:reason [:enum :idle-expired :age-expired :until-reached]]
    [:next-record ttt-record]]])

(def janitor-plan [:vector janitor-item])

(defn- input-errors [input-schema]
  (let [valid? (m/validator input-schema)
        explain (m/explainer input-schema)]
    (fn [input]
      (when-not (valid? input)
        (me/humanize (explain input))))))

(def set-input-errors (input-errors set-input))
(def transition-input-errors (input-errors transition-input))
