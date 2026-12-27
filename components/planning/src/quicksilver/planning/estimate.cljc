(ns quicksilver.planning.estimate
  (:require [quicksilver.planning.schema :as schema]
            [quicksilver.proto.api :as proto]))

(def ^:private empty-status-counts
  {:completed 0
   :incomplete 0
   :not-started 0
   :missing 0})

(def ^:private empty-exclusion-counts
  {:not-completed 0
   :unverified-evidence 0
   :missing-duration 0})

(defn- invalid-input [message value]
  (proto/err :qs/invalid-input message
             {:validation (schema/explain schema/observations value)}))

(defn- exclusion-reason [observation]
  (cond
    (not= :completed (:observation/status observation)) :not-completed
    (not (true? (:observation/evidence-verified? observation))) :unverified-evidence
    (nil? (:observation/duration-minutes observation)) :missing-duration
    :else nil))

(defn- median-minutes [durations]
  (let [sorted (vec (sort durations))
        duration-count (count sorted)]
    (if (odd? duration-count)
      (nth sorted (quot duration-count 2))
      (/ (+ (nth sorted (dec (quot duration-count 2)))
            (nth sorted (quot duration-count 2)))
         2.0))))

(defn- accumulate [acc observation]
  (let [status (:observation/status observation)
        acc (update-in acc [:status-counts status] inc)
        reason (exclusion-reason observation)]
    (if reason
      (-> acc
          (update-in [:exclusion-counts reason] inc)
          (update :exclusions conj
                  {:observation/id (:observation/id observation)
                   :observation/status status
                   :estimate/reason reason}))
      (update acc :samples conj
              {:observation/id (:observation/id observation)
               :observation/duration-minutes (:observation/duration-minutes observation)}))))

(defn- sorted-by-id [items]
  (vec (sort-by (comp str :observation/id) items)))

(defn estimate-summary
  "Return an estimate summary from homogeneous observations. Only :completed
   observations with verified evidence and a positive duration become samples.
   Excluded observations retain their reason; no valid sample yields :unknown."
  [observations]
  (if (schema/explain schema/observations observations)
    (invalid-input "Invalid observations" observations)
    (let [observations (vec observations)
          comparisons (set (map :observation/comparison observations))]
      (if (< 1 (count comparisons))
        (proto/err :qs/conflict
                   "Observations must share one comparison condition"
                   {:comparisons (vec (sort-by str comparisons))})
        (let [{:keys [samples exclusions status-counts exclusion-counts]}
              (reduce accumulate
                      {:samples []
                       :exclusions []
                       :status-counts empty-status-counts
                       :exclusion-counts empty-exclusion-counts}
                      observations)
              durations (mapv :observation/duration-minutes samples)
              sorted-samples (sorted-by-id samples)
              sorted-exclusions (vec
                                 (sort-by (fn [exclusion]
                                            [(str (:observation/id exclusion))
                                             (str (:estimate/reason exclusion))])
                                          exclusions))
              known? (seq samples)]
          {:estimate/state (if known? :known :unknown)
           :estimate/comparison (first comparisons)
           :estimate/sample-count (count samples)
           :estimate/median-minutes (when known? (median-minutes durations))
           :estimate/min-minutes (when known? (apply min durations))
           :estimate/max-minutes (when known? (apply max durations))
           :estimate/evidence-ids (mapv :observation/id sorted-samples)
           :estimate/status-counts status-counts
           :estimate/exclusion-counts exclusion-counts
           :estimate/exclusions sorted-exclusions})))))
