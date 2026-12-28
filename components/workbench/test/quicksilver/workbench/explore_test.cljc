(ns quicksilver.workbench.explore-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [malli.core :as m]
            [quicksilver.log.api :as log]
            [quicksilver.workbench.api :as workbench]
            [quicksilver.workbench.schema :as schema]))

(def ^:private state-valid? (m/validator schema/workbench-state))
(def ^:private now #inst "2026-12-27T03:00:00Z")
(def ^:private day "2026-12-27")
(def ^:private anchor-id #uuid "019c9000-0000-7000-8000-000000000010")
(def ^:private desig-id #uuid "019c9000-0000-7000-8000-000000000011")

(defn- apply-patch [state actions]
  (reduce (fn [state action]
            (if (= :state/apply (first action))
              (merge state (second action))
              state))
          state actions))

(defn- effects [actions]
  (remove #(= :state/apply (first %)) actions))

(defn- entry [body & [options]]
  (:data (log/normalize-entry
          (merge {:log/body body :log/at now} options)
          {:now now :zone-id "Asia/Seoul"})))

(def ^:private day-data
  {:day day
   :zone-id "Asia/Seoul"
   :focus "오늘의 초점"
   :entries [(entry "오늘의 기록 @daily")]
   :checkpoints [(entry "체크포인트" {:log/kind :checkpoint})]
   :retroactive-recorded [(entry "지난주 기록" {:log/at #inst "2026-12-20T03:00:00Z"})]})

(def ^:private anchor
  {:anchor/id anchor-id
   :anchor/status :active
   :anchor/created-at now
   :anchor/updated-at now
   :anchor/tags #{:test}})

(def ^:private desig
  {:desig/id desig-id
   :desig/target anchor-id
   :desig/scheme :handle
   :desig/value "@daily"
   :desig/norm "daily"
   :desig/primary? true
   :desig/valid-from now})

(defn- state [mode]
  (-> (workbench/initial-state {:mode mode
                                :theme :dark
                                :zone "Asia/Seoul"
                                :display-zone "Asia/Seoul"
                                :today day
                                :viewport :desktop
                                :url "http://127.0.0.1:18081"
                                :online? true})
      (assoc :mode mode)
      (assoc-in [:connection :connection/read-configured?] true)
      (assoc-in [:connection :connection/health] :ok)))

(deftest calendar-request-selection-late-response-and-partial-week-test
  (let [ready (state :today)
        actions (workbench/expand ready [:ui/mode-changed :calendar])
        loading (apply-patch ready actions)
        request-id (get-in loading [:calendar :calendar/request-id])]
    (is (state-valid? loading))
    (is (= :calendar (:mode loading)))
    (is (= :loading (get-in loading [:calendar :calendar/status])))
    (is (= :http/load-calendar (ffirst (effects actions))))
    (let [selected (assoc-in loading [:calendar :calendar/selected-id]
                             (-> day-data :entries first :log/id))
          loaded (apply-patch selected
                              (workbench/expand selected [:calendar/loaded request-id day-data]))]
      (is (state-valid? loaded))
      (is (= :loaded (get-in loaded [:calendar :calendar/status])))
      (is (= day (get-in loaded [:calendar :calendar/day])))
      (is (= [:ui/scroll-to] (mapv first (effects (workbench/expand selected
                                                                    [:calendar/loaded request-id day-data])))))
      (testing "an older request-id cannot replace the current day"
        (let [newer (apply-patch loaded
                                 (workbench/expand loaded [:calendar/date-changed "2026-12-28"]))
              late (workbench/expand newer [:calendar/loaded request-id day-data])]
          (is (= "2026-12-28" (get-in newer [:calendar :calendar/day])))
          (is (empty? late))))
      (testing "the week distinguishes loaded days from one failed day"
        (let [days (mapv #(str "2026-12-" (if (< % 10) (str "0" %) %)) (range 21 28))
              views (mapv (fn [d] (assoc day-data :day d)) (take 6 days))
              errors [{:day (last days) :error {:kind :server :message "일부 실패" :status nil}}]
              week-state (-> loading
                             (assoc-in [:calendar :calendar/day] "2026-12-24")
                             (assoc-in [:calendar :calendar/view] :week))
              week-actions (workbench/expand week-state
                                             [:calendar/week-loaded request-id views errors])
              partial-state (apply-patch week-state week-actions)]
          (is (state-valid? partial-state))
          (is (= :partial (get-in partial-state [:calendar :calendar/status])))
          (is (= 7 (count (get-in partial-state [:calendar :calendar/week]))))
          (is (= :error (get-in partial-state [:calendar :calendar/week 6 :calendar/status])))
          (is (str/includes? (pr-str (workbench/render partial-state)) "일부 날짜를 불러오지 못했습니다")))))))

(deftest effort-resolve-ambiguity-detail-and-calendar-return-test
  (let [ready (state :effort)
        typed (apply-patch ready
                           (workbench/expand ready [:effort/query-changed "@daily"]))
        searching (workbench/expand typed [:effort/search])
        pending (apply-patch typed searching)
        request-id (get-in pending [:effort :effort/query-request-id])
        resolved {:status :resolved
                  :anchor anchor
                  :matched-desig desig
                  :redirect-chain [anchor-id]
                  :via :active}
        resolved-actions (workbench/expand pending [:effort/resolved request-id resolved])
        resolved-state (apply-patch pending resolved-actions)]
    (is (state-valid? pending))
    (is (= :http/resolve-anchor (ffirst (effects searching))))
    (is (= anchor-id (get-in resolved-state [:effort :effort/selected-id])))
    (is (= :loading (get-in resolved-state [:effort :effort/detail-status])))
    (is (= #{:http/load-anchor-detail :http/load-refs}
           (set (map first (effects resolved-actions)))))
    (let [detail {:anchor anchor :desigs [desig] :absorbed-desigs []}
          loaded (apply-patch resolved-state
                              (workbench/expand resolved-state
                                                [:effort/detail-loaded
                                                 (get-in resolved-state [:effort :effort/detail-request-id])
                                                 detail]))]
      (is (state-valid? loaded))
      (is (= :loaded (get-in loaded [:effort :effort/detail-status]))))
    (testing "ambiguous candidates stay selectable without inventing an anchor"
      (let [ambig {:status :ambiguous
                   :anchor nil
                   :matched-desig nil
                   :redirect-chain []
                   :via nil}
            ambiguous (apply-patch pending
                                   (workbench/expand pending [:effort/resolved request-id ambig]))
            candidates (apply-patch ambiguous
                                    (workbench/expand ambiguous
                                                      [:effort/candidates request-id [desig]]))
            chosen (apply-patch candidates
                                (workbench/expand candidates [:effort/select-candidate desig]))]
        (is (state-valid? chosen))
        (is (= [desig] (get-in candidates [:effort :effort/candidates])))
        (is (= anchor-id (get-in chosen [:effort :effort/selected-id])))))
    (testing "returning to Calendar restores the original date and record"
      (let [calendar (-> resolved-state
                         (assoc-in [:calendar :calendar/day] "2026-12-26")
                         (assoc-in [:calendar :calendar/selected-id]
                                   (-> day-data :entries first :log/id))
                         (assoc-in [:calendar :calendar/return]
                                   {:calendar/day "2026-12-26"
                                    :calendar/selected-id (-> day-data :entries first :log/id)}))
            returning (apply-patch calendar (workbench/expand calendar [:effort/return-calendar]))]
        (is (= :calendar (:mode returning)))
        (is (= "2026-12-26" (get-in returning [:calendar :calendar/day])))
        (is (= :http/load-calendar (ffirst (effects (workbench/expand calendar
                                                                      [:effort/return-calendar])))))))))

(deftest calendar-client-occurrence-key-preserves-only-the-selected-row-test
  (let [ready (state :calendar)
        loading (apply-patch ready (workbench/expand ready [:ui/mode-changed :calendar]))
        request-id (get-in loading [:calendar :calendar/request-id])
        duplicate (entry "같은 로그 두 출현" {:log/at #inst "2026-12-21T03:00:00Z"})
        duplicate-id (:log/id duplicate)
        days (mapv #(str "2026-12-" %) (range 21 28))
        view-for (fn [view-day entries retro]
                   {:day view-day
                    :zone-id "Asia/Seoul"
                    :focus nil
                    :entries entries
                    :checkpoints []
                    :retroactive-recorded retro})
        views (mapv (fn [week-day]
                      (cond
                        (= week-day "2026-12-21") (view-for week-day [duplicate] [])
                        (= week-day "2026-12-27") (view-for week-day [] [duplicate])
                        :else (view-for week-day [] [])))
                    days)
        week-state (-> loading
                       (assoc-in [:calendar :calendar/day] "2026-12-27")
                       (assoc-in [:calendar :calendar/view] :week))
        loaded (apply-patch week-state
                            (workbench/expand week-state
                                              [:calendar/week-loaded request-id views []]))
        selected-entry (apply-patch loaded
                                    (workbench/expand loaded
                                                      [:calendar/select-log
                                                       duplicate-id
                                                       {:calendar/log-id duplicate-id
                                                        :calendar/day "2026-12-21"
                                                        :calendar/facet :entries}]))
        selected-retro (apply-patch loaded
                                    (workbench/expand loaded
                                                      [:calendar/select-log
                                                       duplicate-id
                                                       {:calendar/log-id duplicate-id
                                                        :calendar/day "2026-12-27"
                                                        :calendar/facet :retroactive}]))
        entry-view (pr-str (workbench/render selected-entry))
        retro-view (pr-str (workbench/render selected-retro))]
    (is (state-valid? selected-entry))
    (is (= 2 (count (re-seq #":data-testid \"calendar-record\"" entry-view))))
    (is (= 1 (count (re-seq #":data-selected \"true\"" entry-view))))
    (is (= 1 (count (re-seq #":data-testid \"calendar-detail\"" entry-view))))
    (is (= 1 (count (re-seq #":data-testid \"calendar-detail-item\"" entry-view))))
    (is (= "2026-12-21" (get-in selected-entry [:calendar :calendar/selected-key :calendar/day])))
    (is (= :entries (get-in selected-entry [:calendar :calendar/selected-key :calendar/facet])))
    (is (= "2026-12-27" (get-in selected-retro [:calendar :calendar/selected-key :calendar/day])))
    (is (= :retroactive (get-in selected-retro [:calendar :calendar/selected-key :calendar/facet])))
    (is (= 1 (count (re-seq #":data-selected \"true\"" retro-view))))
    (is (some #(and (= :ui/scroll-to (first %))
                    (= (str "2026-12-21|entries|" duplicate-id)
                       (get-in % [1 :calendar-key])))
              (effects (workbench/expand loaded
                                         [:calendar/select-log
                                          duplicate-id
                                          {:calendar/log-id duplicate-id
                                           :calendar/day "2026-12-21"
                                           :calendar/facet :entries}]))))))

(deftest calendar-today-uses-the-host-current-day-test
  (let [calendar-state (state :calendar)
        actions (workbench/expand calendar-state [:calendar/go-today])
        changed (apply-patch calendar-state
                             (workbench/expand calendar-state
                                               [:session/today-changed "2026-12-29"]))]
    (is (= [:host/current-day] (first (effects actions))))
    (is (= "2026-12-29" (get-in changed [:session :session/today])))
    (is (state-valid? changed))))

(deftest horizon-is-read-only-and-keeps-query-scope-test
  (let [ready (state :today)
        actions (workbench/expand ready [:ui/mode-changed :horizon])
        loading (apply-patch ready actions)
        request-id (get-in loading [:horizon :horizon/request-id])
        data {:items []
              :summary {:lens-id :work
                        :total 0
                        :visible 0
                        :counts-by-tier {:focus 0 :surface 0 :horizon 0 :reference 0 :deep 0}
                        :focus-wip 0
                        :wip-max nil
                        :wip-overflow? false
                        :flagged-count 0}
              :lens {:lens/id :work :lens/desc "지금 할 일"}
              :as-of now}
        queue {:as-of now :items [] :count 0}]
    (is (state-valid? loading))
    (is (= :horizon (:mode loading)))
    (is (= :http/load-horizon (ffirst (effects actions))))
    (let [with-data (apply-patch loading
                                 (workbench/expand loading [:horizon/loaded request-id data]))
          loaded (apply-patch with-data
                              (workbench/expand with-data [:horizon/queue-loaded request-id queue]))
          switched (apply-patch loaded
                                (workbench/expand loaded [:horizon/lens-changed :review]))]
      (is (state-valid? loaded))
      (is (= :loaded (get-in loaded [:horizon :horizon/status])))
      (is (= :loaded (get-in loaded [:horizon :horizon/queue-status])))
      (is (= :review (get-in switched [:horizon :horizon/lens])))
      (is (= :http/load-horizon
             (ffirst (effects (workbench/expand loaded [:horizon/lens-changed :review])))))
      (is (str/includes? (pr-str (workbench/render loaded)) "horizon-summary"))
      (is (str/includes? (pr-str (workbench/render loaded)) "horizon-queue"))
      (is (str/includes? (pr-str (workbench/render loaded)) "읽기 전용"))
      (is (not (str/includes? (pr-str (workbench/render loaded)) "cmd/ttt")))
      (is (not (str/includes? (pr-str (workbench/render loaded)) "cmd/anchor"))))))

(deftest exploration-needs-read-and-modes-are-real-test
  (let [no-read (workbench/initial-state {:mode :calendar
                                          :theme :dark
                                          :zone "Asia/Seoul"
                                          :display-zone "Asia/Seoul"
                                          :today day
                                          :viewport :desktop
                                          :url "http://127.0.0.1:18081"
                                          :online? true})
        changed (workbench/expand no-read [:ui/mode-changed :calendar])]
    (is (state-valid? no-read))
    (is (empty? (effects changed)))
    (is (not-any? #(= :http/resolve-anchor (first %))
                  (workbench/expand no-read [:effort/search])))
    (is (str/includes? (pr-str (workbench/render no-read)) "mode-needs-read"))
    (is (str/includes? (pr-str (workbench/render no-read)) "읽기 토큰"))
    (testing "rendering every mode is valid Hiccup"
      (doseq [mode [:calendar :effort :horizon]]
        (let [rendered (state mode)
              view (workbench/render rendered)]
          (is (state-valid? rendered))
          (is (str/includes? (pr-str view) (str ":data-testid \"" (name mode) "-view\""))))))))
