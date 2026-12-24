(ns quicksilver.evt.gc
  (:require [quicksilver.evt.normalize :as normalize]
            [quicksilver.evt.policy :as policy]))

(def ^:private millis-per-day 86400000)

(defn- date-at-ms [millis]
  #?(:clj (java.util.Date. millis) :cljs (js/Date. millis)))

(defn- uuid-value [value]
  (try
    #?(:clj (parse-uuid value)
       :cljs (uuid value))
    (catch #?(:clj Exception :cljs :default) _ nil)))

(defn- protected-id-set [ids]
  (into #{} (keep (fn [value]
                    (cond
                      (uuid? value) value
                      (string? value) (uuid-value value)
                      :else nil)))
        ids))

(defn- disposition [event rule protected allow-purge-archived? expired?]
  (cond
    (true? (:evt/pinned? event)) :protected-pin
    (contains? protected (:evt/id event)) :protected-ref
    (not expired?) :keep
    (= :zst (:archive rule)) (if allow-purge-archived? :delete :archive-required)
    :else :delete))

(defn plan-evt-gc
  "Plan expiry dispositions. Pins and protected references always win; expired
   zst events require explicit archive purge permission before deletion."
  [events {:keys [now policy protected-ids allow-purge-archived?]}]
  (let [now-ms (inst-ms now)
        policy-table (or policy policy/default-policy)
        protected (protected-id-set protected-ids)
        purge? (true? allow-purge-archived?)
        items (mapv (fn [event]
                      (let [rule (policy/resolve-policy (:evt/kind event) policy-table)
                            retain-days (:retain-days rule)
                            expires-ms (when (some? retain-days)
                                         (+ (inst-ms (:evt/at event))
                                            (* retain-days millis-per-day)))
                            expired? (boolean (and expires-ms (<= expires-ms now-ms)))]
                        {:evt-id (:evt/id event)
                         :kind (:evt/kind event)
                         :disposition (disposition event rule protected purge? expired?)
                         :expires-at (some-> expires-ms date-at-ms)}))
                    (normalize/sort-events events))
        counts (frequencies (map :disposition items))]
    {:now now
     :scanned (count items)
     :keep-count (get counts :keep 0)
     :protected-by-pin (get counts :protected-pin 0)
     :protected-by-ref (get counts :protected-ref 0)
     :archive-required (get counts :archive-required 0)
     :delete-ids (into [] (comp (filter #(= :delete (:disposition %))) (map :evt-id)) items)
     :items items}))
