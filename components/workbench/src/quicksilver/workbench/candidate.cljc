(ns quicksilver.workbench.candidate
  "Pure candidate projection over session-local plan facts, the versioned planning
  rule, and server-stored observation logs. No clock, network, or persistence."
  (:require [clojure.string :as str]
            [quicksilver.log.api :as log]
            [quicksilver.planning.api :as planning]
            [quicksilver.workbench.date :as date]))

(def precheck-title "10분 읽기 점검")
(def precheck-minutes 10)
(def main-fallback-title "본 검사")
(def selected-comparison :planning/selected-observations)

(defn action-title [candidate kind]
  (case kind
    :main (let [title (str/trim (:candidate/name candidate))]
            (if (str/blank? title) main-fallback-title title))
    :precheck precheck-title))

(defn action-estimate [candidate kind]
  (case kind
    :main (:candidate/estimate-min candidate)
    :precheck precheck-minutes))

(defn action-continuous? [candidate kind]
  (case kind
    :main (boolean (:candidate/continuous? candidate))
    :precheck false))

(defn action-task-id [candidate kind]
  (case kind
    :main (:candidate/main-task-id candidate)
    :precheck (:candidate/precheck-task-id candidate)))

(defn action-kind-label [kind]
  (case kind
    :main "본 검사"
    :precheck "사전 점검"
    "행동"))

(defn- candidate-pair [candidate start-key end-key]
  (let [start (get candidate start-key)
        finish (get candidate end-key)]
    (cond
      (and (nil? start) (nil? finish))
      {:pair/state :empty}

      (and (date/valid-local-time? start)
           (date/valid-local-time? finish)
           (date/ordered-local-times? start finish))
      {:pair/state :ok
       :pair/interval [start finish]}

      :else
      {:pair/state :error})))

(defn- occupied-specs [candidate]
  (cond-> [[:prep "준비" :candidate/prep-start :candidate/prep-end]
           [:appointment1 "약속 1" :candidate/appointment1-start :candidate/appointment1-end]
           [:appointment2 (if (:candidate/demo? candidate) "통화" "약속 2")
            :candidate/appointment2-start :candidate/appointment2-end]
           [:finish "마무리" :candidate/finish-start :candidate/finish-end]]
    (:candidate/call-cancelled? candidate)
    (->> (remove (fn [[spec _ _ _]] (= spec :appointment2))))))

(defn window-input
  "Validate local candidate inputs. The host converts the returned labels through
  the session IANA zone. A missing window is not an error: no established window
  fact is simply :unknown."
  [candidate]
  (let [bounds (candidate-pair candidate :candidate/window-start :candidate/window-end)
        occupied (map (fn [[spec label start-key end-key]]
                        (assoc (candidate-pair candidate start-key end-key)
                               :spec spec
                               :label label))
                      (occupied-specs candidate))
        bad-occupied (first (filter #(= :error (:pair/state %)) occupied))]
    (concat
     (when (= :error (:pair/state bounds))
       [{:input-error "가용 구간의 시작과 끝을 HH:mm 형식으로 올바르게 입력해 주세요."}])
     (when bad-occupied
       [{:input-error (str (:label bad-occupied) " 시간의 시작과 끝을 HH:mm 형식으로 올바르게 입력해 주세요.")}])
     (if (or (= :error (:pair/state bounds)) bad-occupied)
       []
       [{:window-input (cond-> {}
                         (= :ok (:pair/state bounds))
                         (assoc :window/bounds (:pair/interval bounds))
                         (some #(= :ok (:pair/state %)) occupied)
                         (assoc :window/occupied
                                (vec (keep #(when (= :ok (:pair/state %))
                                              (:pair/interval %))
                                           occupied))))}]))))

(defn- clean-window-input [input]
  (first (filter #(contains? % :window-input) input)))

(defn- input-error [input]
  (some :input-error input))

(defn host-window-request
  "Return {:request ...} for a complete local window, :missing when no window fact
  exists, or {:error ...} for malformed local time labels."
  [state request-id]
  (let [candidate (:candidate state)
        input (window-input candidate)
        problem (input-error input)]
    (cond
      problem {:error problem}

      :else
      (let [input-data (:window-input (clean-window-input input))
            bounds (:window/bounds input-data)
            occupied (:window/occupied input-data)]
        (if (nil? bounds)
          {:missing true}
          {:request {:request-id request-id
                     :day (get-in state [:session :session/today])
                     :zone (get-in state [:session :session/zone])
                     :window bounds
                     :occupied (or occupied [])}})))))

(defn resolved-window [state]
  (when (= :resolved (get-in state [:candidate :candidate/window-status]))
    (:candidate/resolved (:candidate state))))

(defn- resource-condition [candidate]
  (case (:candidate/equipment candidate)
    :ready :ready
    :unavailable :unavailable
    :unknown :unknown
    :unknown))

(defn- situation [state kind window-condition]
  (let [candidate (:candidate state)]
    {:membership :present
     :revision :current
     :plan-state :adopted
     :task-state :open
     :prerequisites (:candidate/prerequisites candidate)
     :resources (resource-condition candidate)
     :window window-condition
     :situation/context {:situation/plan (:candidate/plan-id candidate)
                         :situation/plan-revision (:candidate/plan-revision-id candidate)
                         :situation/task (action-task-id candidate kind)}}))

(defn- fit-condition [fit]
  (if fit
    (case (:window/state fit)
      :fits :fits
      :too-short :too-short
      :unknown)
    :unknown))

(defn- window-projection [state]
  (let [resolved (resolved-window state)
        candidate (:candidate state)
        main-estimate (:candidate/estimate-min candidate)]
    (if-not resolved
      {:window/available nil
       :window/summary nil
       :window/main-fit nil
       :window/precheck-fit nil
       :window/main-condition :unknown
       :window/precheck-condition :unknown
       :window/error nil}
      (let [{:keys [candidate/bounds candidate/occupied]} resolved
            available (planning/available-windows bounds occupied)
            summary (planning/summarize-windows bounds occupied)
            main-fit (when main-estimate
                       (planning/fit-window bounds occupied main-estimate))
            precheck-fit (planning/fit-window bounds occupied precheck-minutes)
            error (some #(when (and (map? %) (false? (:ok %))) %)
                        [available summary main-fit precheck-fit])]
        {:window/available (when-not (false? (:ok available)) available)
         :window/summary (when-not (false? (:ok summary)) summary)
         :window/main-fit (when (and main-fit (not (false? (:ok main-fit)))) main-fit)
         :window/precheck-fit (when (and precheck-fit (not (false? (:ok precheck-fit)))) precheck-fit)
         :window/main-condition (fit-condition
                                 (when (and main-fit (not (false? (:ok main-fit)))) main-fit))
         :window/precheck-condition (fit-condition
                                     (when (and precheck-fit (not (false? (:ok precheck-fit)))) precheck-fit))
         :window/error error}))))

(defn- decision [state kind window-fact]
  (let [rule (get-in state [:knowledge :knowledge/rule])]
    (when (and (some? rule) (= :loaded (get-in state [:knowledge :knowledge/status])))
      (planning/evaluate rule (situation state kind window-fact)))))

(defn- observation-status [value]
  (if (contains? #{:completed :incomplete :not-started} value)
    value
    :missing))

(defn- log->observation [entry]
  (let [props (:log/props entry)
        outcome (:planning/outcome props)
        spent (:planning/spent-min props)]
    {:observation/id (:log/id entry)
     :observation/comparison selected-comparison
     :observation/status (observation-status outcome)
     :observation/duration-minutes (when (and (integer? spent) (pos? spent)) spent)
     :observation/evidence-verified? (contains? #{:completed :incomplete :not-started} outcome)}))

(defn- selected-observations [state]
  (let [selected (set (get-in state [:candidate :candidate/observation-ids]))
        logs (get-in state [:observations :observations/data])]
    (->> logs
         (filter #(contains? selected (:log/id %)))
         (mapv log->observation))))

(defn- estimate-projection [state]
  (let [selected (get-in state [:candidate :candidate/observation-ids])]
    (when (seq selected)
      (planning/estimate-summary (selected-observations state)))))

(defn- planning-logs [state]
  (->> (get-in state [:observations :observations/data])
       (filter (fn [entry]
                 (let [props (:log/props entry)]
                   (some #(contains? props %) [:planning/spent-min
                                               :planning/outcome
                                               :planning/resume
                                               :planning/action-kind]))))))

(defn- latest-action-record [state kind]
  (let [logs (->> (planning-logs state)
                  (filter #(= kind (:planning/action-kind (:log/props %)))))]
    (last (log/sort-timeline logs))))

(defn- action-projection [state kind projection]
  (let [candidate (:candidate state)
        condition (case kind
                    :main (:window/main-condition projection)
                    :precheck (:window/precheck-condition projection))
        fit (case kind
              :main (:window/main-fit projection)
              :precheck (:window/precheck-fit projection))]
    {:candidate/kind kind
     :candidate/title (action-title candidate kind)
     :candidate/estimate-min (action-estimate candidate kind)
     :candidate/continuous? (action-continuous? candidate kind)
     :candidate/task-id (action-task-id candidate kind)
     :candidate/window-condition condition
     :candidate/fit fit
     :candidate/decision (decision state kind condition)
     :candidate/record (latest-action-record state kind)}))

(defn observation-candidates [state]
  (->> (planning-logs state)
       (filter (fn [entry]
                 (let [props (:log/props entry)]
                   (or (contains? props :planning/outcome)
                       (contains? props :planning/spent-min)))))
       log/sort-timeline
       reverse
       vec))

(defn resume-memo? [entry]
  (let [resume (:planning/resume (:log/props entry))]
    (and (string? resume) (not (str/blank? resume)))))

(defn resume-records [state]
  (let [logs (planning-logs state)
        ordered (fn [entries] (reverse (log/sort-timeline entries)))]
    (vec (concat (ordered (filter resume-memo? logs))
                 (ordered (remove resume-memo? logs))))))

(defn project
  "Compute the candidate's planning evidence from state. The rule is the loaded
  Version 1 knowledge rule; window facts come only from a host-resolved local
  window; estimates come only from observations the user selected."
  [state]
  (let [window (window-projection state)
        estimate (estimate-projection state)]
    {:project/window window
     :project/main (action-projection state :main window)
     :project/precheck (action-projection state :precheck window)
     :project/estimate estimate
     :project/knowledge (get state :knowledge)
     :project/candidate (:candidate state)
     :project/observations (get state :observations)
     :project/plan {:plan-id (get-in state [:candidate :candidate/plan-id])
                    :plan-revision-id (get-in state [:candidate :candidate/plan-revision-id])}}))

(defn log-local-day-time
  "Return the recorded local day and HH:mm label plus the source zone for one log."
  [entry view-zone]
  (let [day (log/instant->day (:log/at entry) (:log/tz entry))
        projection (log/day->view-model day [entry] {:zone-id view-zone})
        item (first (concat (:entries projection) (:checkpoints projection)))]
    {:log/day day
     :local-time (:local-time item)
     :different-zone? (:different-zone? item)}))
