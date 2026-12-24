(ns quicksilver.ttt.engine
  (:require [quicksilver.proto.api :as proto]
            [quicksilver.ttt.schema :as schema])
  #?(:clj (:import [java.util Date])))

(def ^:private millis-per-day 86400000)
(def ^:private max-instant-ms #?(:clj Long/MAX_VALUE :cljs 8640000000000000))

(defn- date-at-ms [millis]
  #?(:clj (Date. millis) :cljs (js/Date. millis)))

(defn- after-days [instant days]
  (let [start (inst-ms instant)
        offset (* days millis-per-day)]
    ;; A deadline beyond the host's instant range cannot be reached or encoded.
    (when (<= start (- max-instant-ms offset))
      (+ start offset))))

(defn- rule-for [{:ttt/keys [state rule]} rules]
  (get-in rules [rule state]))

(defn- next-deadline [{:ttt/keys [state entered-at touched-at until]}
                      {:keys [to on-until? on-age-days on-idle-days]}]
  (when (and to (not (schema/terminal-state? state)))
    (let [until-ms (when (and on-until? until) (inst-ms until))
          age-ms (when on-age-days (after-days entered-at on-age-days))
          idle-ms (when on-idle-days (after-days touched-at on-idle-days))]
      ;; Stable sort: do not grant an idle extension if a hard deadline ties it.
      (first (sort-by :due-ms
                      (cond-> []
                        (some? until-ms) (conj {:due-ms until-ms :reason :until-reached})
                        (some? age-ms) (conj {:due-ms age-ms :reason :age-expired})
                        (some? idle-ms) (conj {:due-ms idle-ms :reason :idle-expired})))))))

(defn compute-due-at [fact rules]
  (some-> (next-deadline fact (rule-for fact rules)) :due-ms date-at-ms))

(defn- with-due-at [record rules]
  (let [fact (dissoc record :ttt/due-at)]
    (if-let [due (compute-due-at fact rules)]
      (assoc fact :ttt/due-at due)
      fact)))

(defn- start-record [target {:keys [state rule until props]} now rules]
  (cond
    (not (contains? rules rule))
    (proto/err :qs/invalid-input "Unknown TTT rule" {:rule rule})

    (and (= :snoozed state) (not (and until (< (inst-ms now) (inst-ms until)))))
    (proto/err :qs/invalid-input "Snoozed state requires an until instant after now" {:state state})

    (and (schema/terminal-state? state) until)
    (proto/err :qs/invalid-input "Terminal state forbids until" {:state state})

    :else
    (let [instant (proto/->date now)
          fact (cond-> {:ttt/target target :ttt/state state :ttt/rule rule
                        :ttt/entered-at instant :ttt/touched-at instant}
                 until (assoc :ttt/until (proto/->date until))
                 props (assoc :ttt/props props))]
      (proto/ok (with-due-at fact rules)))))

(defn plan-set [target input now rules]
  (if-let [validation (schema/set-input-errors input)]
    (proto/err :qs/invalid-input "Invalid TTT set input" {:validation validation})
    (start-record target input now rules)))

(defn plan-transition [{:ttt/keys [target state rule props]} input now rules]
  (if-let [validation (schema/transition-input-errors input)]
    (proto/err :qs/invalid-input "Invalid TTT transition input" {:validation validation})
    (let [{:keys [to until unseal?]} input]
      (if (and (= :sealed state) (not unseal?))
        (proto/err :qs/conflict "Sealed state requires explicit unseal" {:state state})
        (start-record target {:state to
                              :rule (get input :rule rule)
                              :until (when-not (schema/terminal-state? to) until)
                              :props (get input :props props)}
                      now rules)))))

(defn plan-touch [{:ttt/keys [state] :as record} now rules]
  (if (contains? #{:inbox :active} state)
    (proto/ok (with-due-at (assoc record :ttt/touched-at (proto/->date now)) rules))
    (proto/err :qs/conflict "TTT state cannot be touched" {:state state})))

(defn- mention-extension [record mention now-ms idle-days rules]
  (when (and mention (< (inst-ms (:ttt/touched-at record)) (inst-ms mention)))
    (let [renewed-idle (after-days mention idle-days)]
      (when (or (nil? renewed-idle) (< now-ms renewed-idle))
        (with-due-at (assoc record :ttt/touched-at (proto/->date mention)) rules)))))

(defn- transition-item [{:ttt/keys [state until] :as record} to reason now rules]
  ;; A policy cannot invent a snooze date; only an explicit, still-future until can be reused.
  (let [input (cond-> {:to to}
                (and (= :snoozed to) until) (assoc :until until))]
    (when-let [next-record (:data (plan-transition record input now rules))]
      {:action :transition :from state :to to :reason reason :next-record next-record})))

(defn- tick-entry [{:keys [record last-mention-at]} now rules]
  (let [{:keys [to on-idle-days] :as rule} (rule-for record rules)
        {:keys [due-ms reason]} (next-deadline record rule)
        now-ms (inst-ms now)]
    (when (and (some? due-ms) (<= due-ms now-ms))
      (if-let [extended (when (= :idle-expired reason)
                          (mention-extension record last-mention-at now-ms on-idle-days rules))]
        {:action :extend :reason :recent-mention :next-record extended}
        (transition-item record to reason now rules)))))

(defn plan-janitor-tick [due-entries now rules]
  (into [] (keep #(tick-entry % now rules)) due-entries))
