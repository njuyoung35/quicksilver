(ns quicksilver.workbench.candidate-test
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [malli.core :as m]
            [quicksilver.log.api :as log]
            [quicksilver.workbench.api :as workbench]
            [quicksilver.workbench.candidate :as candidate]
            [quicksilver.workbench.schema :as schema]))

(def ^:private state-valid? (m/validator schema/workbench-state))
(def ^:private hiccup-valid? (m/validator workbench/hiccup))
(def ^:private knowledge (edn/read-string (slurp "docs/knowledge/planning.edn")))
(def ^:private now #inst "2026-12-27T03:00:00Z")

(def ^:private fixture-instants
  {"19:00" #inst "2026-12-27T10:00:00Z"
   "19:15" #inst "2026-12-27T10:15:00Z"
   "19:40" #inst "2026-12-27T10:40:00Z"
   "20:10" #inst "2026-12-27T11:10:00Z"
   "20:00" #inst "2026-12-27T11:00:00Z"
   "20:20" #inst "2026-12-27T11:20:00Z"
   "20:50" #inst "2026-12-27T11:50:00Z"
   "21:00" #inst "2026-12-27T12:00:00Z"})

(defn- apply-actions [state actions]
  (reduce (fn [state action]
            (if (= :state/apply (first action))
              (merge state (second action))
              state))
          state actions))

(defn- effect-actions [actions]
  (remove #(= :state/apply (first %)) actions))

(defn- effect-of [actions kind]
  (first (filter #(= kind (first %)) (effect-actions actions))))

(defn- base-state []
  (let [state (workbench/initial-state
               {:mode :lab
                :theme :dark
                :zone "Asia/Seoul"
                :display-zone "Asia/Seoul"
                :today "2026-12-27"
                :viewport :desktop
                :url "http://127.0.0.1:18081"
                :online? true})]
    (apply-actions state (workbench/expand state [:knowledge/loaded knowledge]))))

(defn- resolved [state request]
  (apply-actions
   state
   (workbench/expand state
                     [:candidate/window-resolved (:request-id request)
                      {:candidate/bounds (mapv fixture-instants (:window request))
                       :candidate/occupied (mapv #(mapv fixture-instants %) (:occupied request))}])))

(defn- demo-state []
  (let [state (base-state)
        actions (workbench/expand state [:candidate/load-demo])
        demo (apply-actions state actions)
        request (second (effect-of actions :host/resolve-candidate-window))]
    (is request)
    (resolved demo request)))

(defn- without-call [state]
  (let [cancelled (apply-actions state
                                 (workbench/expand state
                                                   [:candidate/set :candidate/call-cancelled? true]))
        actions (workbench/expand cancelled [:candidate/evaluate])
        request (second (effect-of actions :host/resolve-candidate-window))]
    (is request)
    (resolved (apply-actions cancelled actions) request)))

(defn- observation-log [id status minutes]
  (let [result (log/normalize-entry
                {:log/id id
                 :log/at now
                 :log/tz "Asia/Seoul"
                 :log/kind :entry
                 :log/body (str "관측 " status " " minutes)
                 :log/props (cond-> {:planning/outcome status
                                     :planning/action-kind :main
                                     :planning/action "검사 오류 재현"}
                              minutes (assoc :planning/spent-min minutes))}
                {:now now :zone-id "Asia/Seoul"})]
    (:data result)))

(defn- with-observations [state logs]
  (-> state
      (assoc-in [:observations :observations/status] :loaded)
      (assoc-in [:observations :observations/request-id] 1)
      (assoc-in [:observations :observations/data] logs)))

(defn- select-observations [state ids]
  (reduce (fn [state id]
            (apply-actions state
                           (workbench/expand state [:candidate/toggle-observation id])))
          state ids))

(deftest knowledge-load-and-validation-test
  (let [state (workbench/initial-state {:mode :today :today "2026-12-27"})
        loading-actions (workbench/expand state [:knowledge/load])
        loading (apply-actions state loading-actions)
        loaded (apply-actions loading (workbench/expand loading [:knowledge/loaded knowledge]))
        invalid (apply-actions loaded
                               (workbench/expand loaded
                                                 [:knowledge/loaded {:knowledge/version 2
                                                                     :rule/now {}}]))]
    (is (= :loading (get-in loading [:knowledge :knowledge/status])))
    (is (= :http/load-knowledge (ffirst (effect-actions loading-actions))))
    (is (= :loaded (get-in loaded [:knowledge :knowledge/status])))
    (is (= 1 (get-in loaded [:knowledge :knowledge/version])))
    (is (= :rule/now (get-in loaded [:knowledge :knowledge/rule :rule/id])))
    (is (state-valid? loaded))
    (is (= :error (get-in invalid [:knowledge :knowledge/status])))
    (is (string? (get-in invalid [:knowledge :knowledge/error])))))

(deftest demo-candidate-is-55-and-30-minutes-blocked-test
  (let [state (demo-state)
        projection (candidate/project state)
        main (:project/main projection)
        precheck (:project/precheck projection)
        window (:project/window projection)
        view (workbench/render state)]
    (is (state-valid? state))
    (is (hiccup-valid? view))
    (is (= "검사 오류 재현" (:candidate/title main)))
    (is (= 35 (:candidate/estimate-min main)))
    (is (= :blocked (:decision/state (:candidate/decision main))))
    (is (= [{:decision/condition :window
             :decision/expected :fits
             :decision/observed :too-short}]
           (:decision/blockers (:candidate/decision main))))
    (is (= :eligible (:decision/state (:candidate/decision precheck))))
    (is (= 55 (get-in window [:window/summary :window/total-minutes])))
    (is (= 30 (get-in window [:window/summary :window/longest :window/minutes])))
    (is (= 75 (get-in window [:window/summary :window/occupied-raw-minutes])))
    (is (= 65 (get-in window [:window/summary :window/occupied-minutes])))
    (is (= 10 (get-in window [:window/summary :window/occupied-overlap-minutes])))
    (is (= "10분 읽기 점검" (:candidate/title precheck)))
    (is (str/includes? (pr-str view) "가상 예시 · 실제 일정 아님"))
    (is (str/includes? (pr-str view) "55분"))
    (testing "the separate precheck action has no main execution record"
      (is (nil? (:candidate/record precheck))))))

(deftest call-cancelled-and-unknown-equipment-fixture-test
  (let [state (without-call (demo-state))
        projection (candidate/project state)
        main (:project/main projection)
        unknown (apply-actions state
                               (workbench/expand state
                                                 [:candidate/set :candidate/equipment :unknown]))
        unknown-main (:project/main (candidate/project unknown))]
    (is (= :eligible (:decision/state (:candidate/decision main))))
    (is (= :fits (:candidate/window-condition main)))
    (is (= 65 (get-in projection [:project/window :window/summary :window/total-minutes])))
    (is (= 40 (get-in projection [:project/window :window/summary :window/longest :window/minutes])))
    (is (= :unknown (:decision/state (:candidate/decision unknown-main))))
    (is (= [{:decision/condition :resources
             :decision/expected :ready
             :decision/observed :unknown
             :decision/reason :unknown}]
           (:decision/unknowns (:candidate/decision unknown-main))))
    (testing "an explicit unmet prerequisite with a fits window is blocked"
      (let [unmet (apply-actions state
                                 (workbench/expand state
                                                   [:candidate/set :candidate/prerequisites :unmet]))
            decision (:candidate/decision (:project/main (candidate/project unmet)))]
        (is (= :blocked (:decision/state decision)))
        (is (= [{:decision/condition :prerequisites
                 :decision/expected :met
                 :decision/observed :unmet}]
               (:decision/blockers decision)))))))

(deftest estimate-summary-uses-only-selected-verified-completed-observations-test
  (let [ids [(random-uuid) (random-uuid) (random-uuid) (random-uuid)]
        [id30 id35 id50 id20] ids
        logs [(observation-log id30 :completed 30)
              (observation-log id35 :completed 35)
              (observation-log id50 :completed 50)
              (observation-log id20 :incomplete 20)]
        state (with-observations (demo-state) logs)
        selected (select-observations state [id30 id35 id50 id20])
        summary (:project/estimate (candidate/project selected))
        only-incomplete (select-observations state [id20])
        unknown (:project/estimate (candidate/project only-incomplete))]
    (is (= :known (:estimate/state summary)))
    (is (= 3 (:estimate/sample-count summary)))
    (is (= 35 (:estimate/median-minutes summary)))
    (is (= 30 (:estimate/min-minutes summary)))
    (is (= 50 (:estimate/max-minutes summary)))
    (is (= 1 (get-in summary [:estimate/exclusion-counts :not-completed])))
    (is (= #{id30 id35 id50} (set (:estimate/evidence-ids summary))))
    (is (= :unknown (:estimate/state unknown)))
    (is (= 1 (get-in unknown [:estimate/exclusion-counts :not-completed])))
    (testing "without a user selection no success estimate is made"
      (is (nil? (:project/estimate (candidate/project state)))))))

(deftest repeated-observation-selection-and-malformed-props-do-not-duplicate-evidence-test
  (let [valid-id (random-uuid)
        malformed-id (random-uuid)
        valid (observation-log valid-id :completed 30)
        malformed (assoc (observation-log malformed-id :completed 20)
                         :log/props {:planning/outcome "completed"
                                     :planning/spent-min "20"})
        state (with-observations (demo-state) [valid malformed])
        once (select-observations state [valid-id malformed-id])
        repeated (select-observations once [valid-id])
        readded (select-observations repeated [valid-id])
        summary (:project/estimate (candidate/project readded))]
    (is (= [valid-id malformed-id]
           (get-in once [:candidate :candidate/observation-ids])))
    (is (= [malformed-id]
           (get-in repeated [:candidate :candidate/observation-ids]))
        "toggling an existing observation removes it rather than adding a duplicate")
    (is (= [malformed-id valid-id]
           (get-in readded [:candidate :candidate/observation-ids]))
        "re-adding yields one entry per observation")
    (is (= 1 (:estimate/sample-count summary)))
    (is (= [valid-id] (vec (:estimate/evidence-ids summary))))
    (is (= 1 (get-in summary [:estimate/exclusion-counts :not-completed])))))

(deftest candidate-selection-defer-and-record-context-test
  (let [state (demo-state)
        selected (apply-actions state (workbench/expand state [:candidate/select :precheck]))
        deferred (apply-actions selected (workbench/expand selected [:candidate/defer]))
        reconsidered (apply-actions deferred (workbench/expand deferred [:candidate/reconsider]))
        actual (apply-actions state (workbench/expand state [:candidate/reset]))
        typed-name (apply-actions actual
                                  (workbench/expand actual
                                                    [:candidate/set :candidate/name "실제 점검"]))
        typed-estimate (apply-actions typed-name
                                      (workbench/expand typed-name
                                                        [:candidate/set :candidate/estimate-min "25"]))
        record-actions (workbench/expand typed-estimate [:candidate/record :precheck])
        recording (apply-actions typed-estimate record-actions)]
    (is (= :precheck (get-in selected [:candidate :candidate/selected])))
    (is (str/includes? (pr-str (workbench/render selected)) "선택됨"))
    (is (true? (get-in deferred [:candidate :candidate/deferred?])))
    (is (false? (get-in reconsidered [:candidate :candidate/deferred?])))
    (is (str/includes? (pr-str (workbench/render deferred)) "나중에 보기로 표시"))
    (is (= :capture (:mode recording)))
    (is (= :precheck (get-in recording [:candidate :candidate/selected])))
    (is (= "10분 읽기 점검" (get-in recording [:capture :capture/context :capture/action-title])))
    (is (= :precheck (get-in recording [:capture :capture/context :capture/action-kind])))
    (is (= "실제 점검" (get-in recording [:candidate :candidate/name])))
    (testing "demo fixtures cannot record a real outcome"
      (let [blocked-actions (workbench/expand state [:candidate/record :main])]
        (is (= [] (effect-actions blocked-actions)))
        (is (empty? (filter #(= :state/apply (first %)) blocked-actions)))))))

(deftest capture-props-and-resume-view-test
  (let [state (demo-state)
        reset (apply-actions state (workbench/expand state [:candidate/reset]))
        typed (apply-actions reset
                             (workbench/expand reset [:candidate/set :candidate/name "오류 재현"]))
        record-actions (workbench/expand typed [:candidate/record :precheck])
        capture-state (apply-actions typed record-actions)
        spent (apply-actions capture-state
                             (workbench/expand capture-state [:capture/spent-changed "10"]))
        outcome (apply-actions spent
                               (workbench/expand spent [:capture/outcome-changed "completed"]))
        memo (apply-actions outcome
                            (workbench/expand outcome
                                              [:capture/resume-changed "다음에는 오류 재현부터"]))
        typed-body (apply-actions memo
                                  (workbench/expand memo
                                                    [:capture/input "사전 점검을 마쳤다"]))
        submit (workbench/expand typed-body [:capture/submit])
        prepare (second (effect-of submit :capture/prepare))
        props (:props prepare)]
    (is (= "사전 점검을 마쳤다" (:body prepare)))
    (is (= {:planning/spent-min 10
            :planning/outcome :completed
            :planning/resume "다음에는 오류 재현부터"
            :planning/action-kind :precheck
            :planning/action "10분 읽기 점검"}
           props))
    (is (str/includes? (pr-str (workbench/render (assoc capture-state :mode :capture)))
                       "capture-context"))
    (testing "empty optional values do not create props keys"
      (let [plain-state (workbench/initial-state
                         {:mode :capture
                          :zone "Asia/Seoul"
                          :display-zone "Asia/Seoul"
                          :today "2026-12-27"})
            plain (apply-actions plain-state
                                 (workbench/expand plain-state
                                                   [:capture/input "한 줄 기록"]))
            plain-submit (workbench/expand plain [:capture/submit])
            plain-prepare (second (effect-of plain-submit :capture/prepare))]
        (is (= [:capture/prepare {:body "한 줄 기록"}]
               (first (effect-actions plain-submit))))
        (is (not (contains? plain-prepare :props)))))
    (testing "an acknowledged record clears the draft and context only when unchanged"
      (let [payload {:log/id (random-uuid)
                     :log/at now
                     :log/tz "Asia/Seoul"
                     :log/kind :entry
                     :log/body "사전 점검을 마쳤다"
                     :log/props props}
            pending (apply-actions typed-body
                                   (workbench/expand typed-body [:capture/prepared payload]))
            acked (apply-actions pending
                                 (workbench/expand pending
                                                   [:capture/ack (:log/id payload) 1 0]))
            edited (apply-actions pending
                                  (workbench/expand pending
                                                    [:capture/resume-changed "다른 재개 메모"]))
            acked-later (apply-actions edited
                                       (workbench/expand edited
                                                         [:capture/ack (:log/id payload) 1 0]))
            retry (apply-actions typed-body
                                 (workbench/expand typed-body [:capture/prepared payload]))
            failed (apply-actions retry
                                  (workbench/expand retry
                                                    [:capture/fail
                                                     (:log/id payload)
                                                     {:kind :timeout
                                                      :message "timeout"}]))
            retried (apply-actions failed (workbench/expand failed [:capture/retry]))]
        (is (= "" (get-in acked [:capture :capture/draft])))
        (is (= "" (get-in acked [:capture :capture/spent-min])))
        (is (nil? (get-in acked [:capture :capture/context])))
        (is (= :saved (get-in acked [:capture :capture/status])))
        (is (= "사전 점검을 마쳤다" (get-in acked-later [:capture :capture/draft])))
        (is (= "다른 재개 메모" (get-in acked-later [:capture :capture/resume])))
        (is (= :precheck (get-in acked-later [:capture :capture/context :capture/action-kind])))
        (is (= :editing (get-in acked-later [:capture :capture/status])))
        (is (= payload (get-in retry [:capture :capture/pending])))
        (is (= [[:outbox/enqueue payload]] (vec (effect-actions (workbench/expand failed [:capture/retry])))))
        (is (= :queuing (get-in retried [:capture :capture/status])))))))

(deftest resume-view-and-obligation-fixture-test
  (let [id (random-uuid)
        completed (observation-log id :completed 10)
        precheck (assoc completed :log/props
                        (assoc (:log/props completed)
                               :planning/resume "오류 재현부터"
                               :planning/action-kind :precheck))
        state (-> (demo-state)
                  (assoc :mode :resume)
                  (with-observations [precheck])
                  (assoc-in [:connection :connection/read-configured?] true))
        view (workbench/render state)
        projection (candidate/project state)]
    (is (hiccup-valid? view))
    (is (str/includes? (pr-str view) "resume-view"))
    (is (str/includes? (pr-str view) "오류 재현부터"))
    (is (str/includes? (pr-str view) "다음 재개 지점"))
    (is (= 1 (count (candidate/resume-records state))))
    (is (= :loaded (get-in state [:observations :observations/status])))
    (testing "the main task has no synthesized execution record"
      (is (nil? (:candidate/record (:project/main projection))))
      (is (= :precheck (:planning/action-kind (:log/props (first (candidate/resume-records state)))))))))
(deftest resume-memo-first-and-malformed-props-are-safe-test
  (let [memo-id (random-uuid)
        no-memo-id (random-uuid)
        malformed-id (random-uuid)
        memo (assoc-in (observation-log memo-id :completed 10)
                       [:log/props :planning/resume]
                       "명시적 재개 메모")
        no-memo (observation-log no-memo-id :incomplete 20)
        malformed (assoc (observation-log malformed-id :completed 5)
                         :log/props {:planning/resume 123
                                     :planning/action-kind "bogus"
                                     :planning/outcome :mystery
                                     :planning/action 42})
        state (-> (demo-state)
                  (assoc :mode :resume)
                  (with-observations [no-memo malformed memo])
                  (assoc-in [:connection :connection/read-configured?] true))
        records (candidate/resume-records state)
        view (workbench/render state)]
    (is (= memo-id (:log/id (first records))))
    (is (= #{memo-id no-memo-id malformed-id} (set (map :log/id records))))
    (is (true? (candidate/resume-memo? memo)))
    (is (false? (candidate/resume-memo? malformed)))
    (is (hiccup-valid? view))
    (is (str/includes? (pr-str view) "명시적 재개 메모"))
    (is (str/includes? (pr-str view) "관측 :completed 5"))
    (is (str/includes? (pr-str view) "resume-scope"))
    (is (not (str/includes? (pr-str view) "123분")))))

(deftest observations-load-race-is-ignored-test
  (let [state (-> (base-state)
                  (assoc-in [:connection :connection/read-configured?] true)
                  (assoc-in [:observations :observations/status] :loading)
                  (assoc-in [:observations :observations/request-id] 2)
                  (assoc-in [:observations :observations/sequence] 2))
        old-log (observation-log (random-uuid) :completed 30)
        stale (apply-actions state (workbench/expand state [:observations/loaded 1 [old-log]]))
        fresh (apply-actions state (workbench/expand state [:observations/loaded 2 [old-log]]))]
    (is (= [] (:observations/data (get stale :observations))))
    (is (= :loading (get-in stale [:observations :observations/status])))
    (is (= 1 (count (get-in fresh [:observations :observations/data]))))
    (is (= :loaded (get-in fresh [:observations :observations/status])))))
