(ns quicksilver.horizon.project
  (:require [clojure.set :as set]
            [quicksilver.horizon.schema :as schema]
            [quicksilver.proto.api :as proto]))

(def ^:private day-ms 86400000)
(def ^:private instant-fields
  [:ttt/entered-at :ttt/touched-at :ttt/until :ttt/due-at :facts/last-mention-at])

(defn- edn-facts [facts]
  (reduce (fn [row field]
            (if-some [instant (get row field)]
              (assoc row field (proto/->date instant))
              row))
          facts
          instant-fields))

(defn- millis-between [start end]
  #?(:clj (-' (inst-ms end) (inst-ms start))
     :cljs (- (inst-ms end) (inst-ms start))))

(defn- elapsed-days [start now]
  (long (quot (max 0 (millis-between start now)) day-ms)))

(defn- effective-touch [touched mentioned]
  (if (and mentioned (< (inst-ms touched) (inst-ms mentioned))) mentioned touched))

(defn- in-bounds? [value {minimum :min maximum :max :as bounds}]
  (or (nil? bounds)
      (and (some? value)
           (or (nil? minimum) (<= minimum value))
           (or (nil? maximum) (<= value maximum)))))

(defn- matches? [facts metrics {:keys [states rule tags-all idle-days age-days due-in-days mention-count-30d]}]
  (and (or (nil? states) (contains? states (:ttt/state facts)))
       (or (nil? rule) (= rule (:ttt/rule facts)))
       (or (nil? tags-all) (set/subset? tags-all (get facts :facts/tags #{})))
       (in-bounds? (:idle-days metrics) idle-days)
       (in-bounds? (:age-days metrics) age-days)
       (in-bounds? (:due-in-days metrics) due-in-days)
       (in-bounds? (get facts :facts/mention-count-30d 0) mention-count-30d)))

(defn project-entity [input now {:lens/keys [rules default show]}]
  (let [{:ttt/keys [touched-at entered-at due-at] :facts/keys [last-mention-at] :as facts} (edn-facts input)
        touched (effective-touch touched-at last-mention-at)
        metrics {:effective-touched-at touched
                 :idle-days (elapsed-days touched now)
                 :age-days (elapsed-days entered-at now)
                 :due-in-days (when due-at (/ (double (millis-between now due-at)) day-ms))}
        selected (some #(when (matches? facts metrics (:when %)) %) rules)
        tier (get selected :tier default)]
    (assoc (merge facts metrics)
           :tier tier
           :rank (get schema/tier-rank tier)
           :visible? (contains? show tier)
           :flags (get selected :flags #{}))))

(def ^:private zero-tier-counts (zipmap (keys schema/tier-rank) (repeat 0)))

(defn- summarize [rows visible-count {:lens/keys [id wip-max]}]
  (let [counts (merge zero-tier-counts (frequencies (map :tier rows)))
        focus-wip (:focus counts)]
    {:lens-id id
     :total (count rows)
     :visible visible-count
     :counts-by-tier counts
     :focus-wip focus-wip
     :wip-max wip-max
     :wip-overflow? (and (some? wip-max) (> focus-wip wip-max))
     :flagged-count (count (filter (comp seq :flags) rows))}))

(defn project-horizon [facts-seq now policy {:keys [include-hidden?]}]
  (let [rows (mapv #(project-entity % now policy) facts-seq)
        visible (filterv :visible? rows)
        shown (if include-hidden? rows visible)]
    {:items (vec (sort-by (juxt :rank :idle-days (comp str :entity/id)) shown))
     :summary (summarize rows (count visible) policy)}))
