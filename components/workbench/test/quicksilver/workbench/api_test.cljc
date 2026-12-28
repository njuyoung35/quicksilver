(ns quicksilver.workbench.api-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [malli.core :as m]
            [quicksilver.log.api :as log]
            [quicksilver.workbench.api :as workbench]
            [quicksilver.workbench.schema :as schema]))

(def ^:private state-valid? (m/validator schema/workbench-state))
(def ^:private hiccup-valid? (m/validator workbench/hiccup))

(def ^:private now #inst "2026-12-27T03:00:00Z")
(def ^:private event-id #uuid "019c9000-0000-7000-8000-000000000001")

(defn- apply-patch [state actions]
  (reduce (fn [state action]
            (if (= :state/apply (first action))
              (merge state (second action))
              state))
          state actions))

(defn- effect-actions [actions]
  (remove #(= :state/apply (first %)) actions))

(defn- initial []
  (workbench/initial-state {:mode :capture
                            :theme :dark
                            :zone "Asia/Seoul"
                            :display-zone "Asia/Seoul"
                            :today "2026-12-27"
                            :viewport :desktop
                            :url "http://127.0.0.1:18081"
                            :online? true}))

(defn- today-initial []
  (workbench/initial-state {:mode :today
                            :theme :dark
                            :zone "Asia/Seoul"
                            :display-zone "Asia/Seoul"
                            :today "2026-12-27"
                            :viewport :desktop
                            :url "http://127.0.0.1:18081"
                            :online? true}))

(defn- entry [body & [options]]
  (let [result (log/normalize-entry
                (merge {:log/body body :log/at now} options)
                {:now now :zone-id "Asia/Seoul"})]
    (:data result)))

(defn- outbox-item [payload status]
  {:outbox/id (:log/id payload)
   :outbox/server "http://127.0.0.1:18081"
   :outbox/body (:log/body payload)
   :outbox/status status
   :outbox/attempts 0
   :outbox/error nil
   :outbox/created-at now
   :outbox/updated-at now
   :outbox/next-attempt-at nil
   :outbox/day "2026-12-27"})

(def ^:private day-data
  {:day "2026-12-27"
   :zone-id "Asia/Seoul"
   :focus "오늘 해야 할 일"
   :entries [(entry "오늘의 기록")]
   :checkpoints [(entry "점심 체크포인트" {:log/kind :checkpoint})]
   :retroactive-recorded [(entry "지난주 기록" {:log/at #inst "2026-12-20T03:00:00Z"})]})

(defn- checked-connection []
  {:connection/health :ok
   :connection/auth-mode :enabled
   :connection/read-role :read
   :connection/append-role nil
   :connection/read-configured? true
   :connection/append-configured? false
   :connection/error nil})

(defn- connected-today []
  (let [state (today-initial)
        actions (workbench/expand state [:connection/checked (checked-connection)])]
    {:state (apply-patch state actions)
     :load-actions actions}))

(deftest initial-state-and-render-are-pure-and-valid-test
  (let [state (initial)
        view (workbench/render state)]
    (is (state-valid? state))
    (is (= 1 (:workbench/version state)))
    (is (= :capture (:mode state)))
    (is (= :dark (:theme state)))
    (is (true? (:ui/sidebar-open? (:ui state))))
    (is (false? (:connection/read-configured? (:connection state))))
    (is (false? (:connection/open? (:connection state))))
    (is (hiccup-valid? view))
    (is (= :div (first view)))
    (is (str/includes? (pr-str view) ":main"))
    (is (str/includes? (pr-str view) "Asia/Seoul"))
    (is (not (str/includes? (pr-str view) "read-token\"")))
    (is (not (str/includes? (pr-str view) "append-token\""))))
  (testing "defaults and desktop/tablet sidebar policy"
    (let [default (workbench/initial-state)
          tablet (workbench/initial-state {:viewport :tablet})
          mobile (workbench/initial-state {:viewport :mobile})]
      (is (= :today (:mode default)))
      (is (= "UTC" (get-in default [:session :session/zone])))
      (is (false? (get-in tablet [:ui :ui/sidebar-open?])))
      (is (false? (get-in mobile [:ui :ui/sidebar-open?]))))))

(deftest ui-state-actions-preserve-secret-boundary-test
  (let [state (initial)
        configured (workbench/expand state [:connection/configure "read-token-value" "append-token-value"])
        patch (second (first configured))]
    (is (= [:session/login
            {:remember? true
             :read-token "read-token-value"
             :append-token "append-token-value"}]
           (vec (first (effect-actions configured)))))
    (is (not (str/includes? (pr-str patch) "read-token-value")))
    (is (not (str/includes? (pr-str patch) "append-token-value")))
    (let [checking (apply-patch state configured)
          checked (workbench/expand checking
                                    [:connection/checked
                                     {:connection/health :ok
                                      :connection/auth-mode :enabled
                                      :connection/read-role :read
                                      :connection/append-role :append
                                      :connection/read-configured? true
                                      :connection/append-configured? true
                                      :connection/error nil}])
          ready (apply-patch checking checked)]
      (is (true? (get-in checking [:connection :connection/busy?])))
      (is (false? (get-in ready [:connection :connection/open?])))
      (is (= :read (get-in ready [:connection :connection/read-role])))
      (is (= :append (get-in ready [:connection :connection/append-role])))
      (is (not (str/includes? (pr-str ready) "read-token-value")))
      (is (not (str/includes? (pr-str ready) "append-token-value")))
      (testing "opening and closing the connection dialog only changes UI state"
        (let [opened (apply-patch ready (workbench/expand ready [:ui/open-connection]))]
          (is (true? (get-in opened [:connection :connection/open?])))
          (is (hiccup-valid? (workbench/render opened)))
          (is (str/includes? (pr-str (workbench/render opened)) "event/form.read-token"))
          (is (str/includes? (pr-str (workbench/render opened)) "event/form.remember"))))))
  (testing "this-time-only login and logout stay effect-only"
    (let [state (initial)
          ephemeral (workbench/expand state [:connection/configure "read-token-value" "" false])
          actions (workbench/expand state [:connection/clear])]
      (is (= [:session/login
              {:remember? false
               :read-token "read-token-value"}]
             (vec (first (effect-actions ephemeral)))))
      (is (= [[:session/logout]] (vec (effect-actions actions))))))
  (testing "startup restore updates roles without forcing the dialog open"
    (let [state (initial)
          restored (apply-patch state
                                (workbench/expand state
                                                  [:connection/checked
                                                   {:connection/health :ok
                                                    :connection/auth-mode :enabled
                                                    :connection/read-role :read
                                                    :connection/append-role :append
                                                    :connection/read-configured? true
                                                    :connection/append-configured? true
                                                    :connection/error nil
                                                    :connection/restore? true}]))]
      (is (false? (get-in restored [:connection :connection/open?])))
      (is (true? (get-in restored [:connection :connection/read-configured?]))))
    (let [state (initial)
          failed (apply-patch state
                              (workbench/expand state
                                                [:connection/checked
                                                 {:connection/health :error
                                                  :connection/auth-mode :unknown
                                                  :connection/read-role nil
                                                  :connection/append-role nil
                                                  :connection/read-configured? false
                                                  :connection/append-configured? false
                                                  :connection/error "서버에 연결할 수 없습니다."
                                                  :connection/restore? true}]))]
      (is (false? (get-in failed [:connection :connection/open?])))
      (is (= "서버에 연결할 수 없습니다."
             (get-in failed [:connection :connection/error])))))
  (is (= [[:session/restore]] (vec (effect-actions (workbench/expand (initial) [:connection/restore]))))))

(deftest capture-lifecycle-preserves-uuid-draft-and-failure-test
  (let [state (initial)
        typed (apply-patch state (workbench/expand state [:capture/input "first line"]))
        submitting (workbench/expand typed [:capture/submit])
        preparing (apply-patch typed submitting)
        payload {:log/id event-id
                 :log/at now
                 :log/tz "Asia/Seoul"
                 :log/kind :entry
                 :log/body "first line"}
        prepared (workbench/expand preparing [:capture/prepared payload])
        queueing (apply-patch preparing prepared)
        item (outbox-item payload :queued)
        queued-actions (workbench/expand queueing [:outbox/enqueued item])
        queued (apply-patch queueing queued-actions)
        sending (apply-patch queued (workbench/expand queued [:outbox/sending event-id]))
        acked (apply-patch sending
                           (workbench/expand sending
                                             [:outbox/ack event-id 1 0 "2026-12-27" now]))]
    (is (= [[:capture/prepare {:body "first line"}]] (vec (effect-actions submitting))))
    (is (= :preparing (get-in preparing [:capture :capture/status])))
    (is (= [[:outbox/enqueue payload]] (vec (effect-actions prepared))))
    (is (= :queuing (get-in queueing [:capture :capture/status])))
    (is (= payload (get-in queueing [:capture :capture/pending])))
    (is (= :queued (get-in queued [:capture :capture/status])))
    (is (= event-id (get-in queued [:outbox :outbox/items 0 :outbox/id])))
    (is (= :sending (get-in sending [:capture :capture/status])))
    (is (= "" (get-in acked [:capture :capture/draft])))
    (is (= :saved (get-in acked [:capture :capture/status])))
    (is (= [] (get-in acked [:outbox :outbox/items])))
    (is (= event-id (get-in acked [:outbox :outbox/receipt :outbox/id])))
    (is (= {:log/id event-id :inserted 1 :skipped 0}
           (get-in acked [:capture :capture/receipt])))
    (testing "editing while pending does not let an older ACK erase the new draft"
      (let [edited (apply-patch sending
                                (workbench/expand sending [:capture/input "new draft"]))
            acked-later (apply-patch edited
                                     (workbench/expand edited
                                                       [:outbox/ack event-id 1 0 "2026-12-27" now]))]
        (is (= "new draft" (get-in acked-later [:capture :capture/draft])))
        (is (= :editing (get-in acked-later [:capture :capture/status])))
        (is (nil? (get-in acked-later [:capture :capture/error])))))
    (testing "failure keeps payload and retry reuses the same UUID/at"
      (let [failure {:kind :timeout :message "timeout"}
            failed (apply-patch sending
                                (workbench/expand sending
                                                  [:outbox/failed event-id :retryable failure 1 now]))
            ready (assoc-in failed [:connection :connection/append-configured?] true)
            retried (workbench/expand ready [:capture/retry])]
        (is (= failure (get-in failed [:capture :capture/error])))
        (is (= "first line" (get-in failed [:capture :capture/draft])))
        (is (= payload (get-in failed [:capture :capture/pending])))
        (is (= event-id (get-in failed [:outbox :outbox/items 0 :outbox/id])))
        (is (= [[:outbox/flush {:mode :manual :ids [event-id]}]]
               (vec (effect-actions retried))))
        (is (= :sending (get-in (apply-patch ready retried) [:capture :capture/status])))))
    (testing "a stale ACK is ignored"
      (is (= [] (workbench/expand sending [:capture/ack (random-uuid) 1 0])))
      (is (= [] (workbench/expand sending [:capture/ack event-id 0 0]))))))

(deftest outbox-loading-retry-auth-remove-and-view-test
  (let [state (initial)
        typed (apply-patch state (workbench/expand state [:capture/input "queue me"]))
        preparing (apply-patch typed (workbench/expand typed [:capture/submit]))
        payload {:log/id event-id
                 :log/at now
                 :log/tz "Asia/Seoul"
                 :log/kind :entry
                 :log/body "queue me"}
        queueing (apply-patch preparing (workbench/expand preparing [:capture/prepared payload]))
        item (outbox-item payload :auth)
        auth-item (assoc item :outbox/error {:kind :auth :message "reauth" :status 401})
        loaded (apply-patch (assoc state :capture (:capture queueing))
                            (workbench/expand state [:outbox/loaded [auth-item]]))
        queued (apply-patch queueing
                            (workbench/expand queueing
                                              [:outbox/enqueued (outbox-item payload :queued)]))
        failed (apply-patch queued
                            (workbench/expand queued
                                              [:outbox/failed event-id :auth
                                               {:kind :auth :message "reauth" :status 401}
                                               1 nil]))
        ready (assoc-in failed [:connection :connection/append-configured?] true)
        retried (workbench/expand ready [:outbox/retry event-id])
        remove-requests (workbench/expand failed [:outbox/remove event-id])
        removed (apply-patch failed (workbench/expand failed [:outbox/removed event-id]))
        view (workbench/render (assoc loaded :mode :capture))]
    (is (= :ready (get-in loaded [:outbox :outbox/status])))
    (is (= 1 (count (get-in loaded [:outbox :outbox/items]))))
    (is (hiccup-valid? view))
    (is (str/includes? (pr-str view) "이 기기의 대기열"))
    (is (str/includes? (pr-str view) "재인증 필요"))
    (is (str/includes? (pr-str view) "기기 데이터를 삭제하면"))
    (is (= :error (get-in failed [:capture :capture/status])))
    (is (= :auth (get-in failed [:outbox :outbox/items 0 :outbox/status])))
    (is (= [[:outbox/flush {:mode :manual :ids [event-id]}]]
           (vec (effect-actions retried))))
    (is (= [[:outbox/remove-request event-id]] (vec (effect-actions remove-requests))))
    (is (= 1 (count (get-in failed [:outbox :outbox/items]))))
    (is (= [] (get-in removed [:outbox :outbox/items])))
    (is (= [] (workbench/expand state [:outbox/retry (random-uuid)])))
    (testing "activation drains only when the network and append role are ready"
      (let [ready-state (assoc-in queued [:connection :connection/append-configured?] true)
            online-state (assoc-in ready-state [:ui :ui/online?] true)
            offline-state (assoc-in ready-state [:ui :ui/online?] false)]
        (is (= [[:outbox/flush {:mode :auto :ids []}]]
               (vec (workbench/expand online-state [:outbox/drain]))))
        (is (= [] (workbench/expand offline-state [:outbox/drain])))))
    (testing "deletion failure keeps the item visible and reports the error"
      (let [failed-delete (apply-patch failed
                                       (workbench/expand failed
                                                         [:outbox/remove-failed
                                                          "삭제하지 못했습니다."]))]
        (is (= 1 (count (get-in failed-delete [:outbox :outbox/items]))))
        (is (= "삭제하지 못했습니다."
               (get-in failed-delete [:outbox :outbox/error])))))))

(deftest background-ack-preserves-selected-today-date-test
  (let [state (-> (initial)
                  (assoc-in [:connection :connection/read-configured?] true)
                  (assoc-in [:today :today/day] "2026-12-20"))
        typed (apply-patch state (workbench/expand state [:capture/input "capture on another day"]))
        preparing (apply-patch typed (workbench/expand typed [:capture/submit]))
        payload {:log/id event-id
                 :log/at now
                 :log/tz "Asia/Seoul"
                 :log/kind :entry
                 :log/body "capture on another day"}
        prepared (workbench/expand preparing [:capture/prepared payload])
        queueing (apply-patch preparing prepared)
        acked (apply-patch queueing
                           (workbench/expand queueing [:capture/ack event-id 1 0]))
        effects (effect-actions (workbench/expand queueing [:capture/ack event-id 1 0]))]
    (is (= "2026-12-20" (get-in acked [:today :today/day])))
    (is (not-any? #(= :http/load-day (first %)) effects))
    (is (= "" (get-in acked [:capture :capture/draft])))
    (is (= :saved (get-in acked [:capture :capture/status])))
    (testing "same-day ACK still refreshes the selected Today view"
      (let [same-day (assoc-in queueing [:today :today/day] "2026-12-27")
            same-effects (effect-actions
                          (workbench/expand same-day [:capture/ack event-id 1 0]))]
        (is (some #(= :http/load-day (first %)) same-effects))
        (is (= "2026-12-27" (get-in same-day [:today :today/day])))))))

(deftest empty-submit-validation-and-busy-submit-are-distinct-test
  (let [state (initial)
        empty-actions (workbench/expand state [:capture/submit])
        blank (apply-patch state empty-actions)
        typed (apply-patch state (workbench/expand state [:capture/input "x"]))
        preparing (apply-patch typed (workbench/expand typed [:capture/submit]))
        busy (workbench/expand preparing [:capture/submit])]
    (is (= 1 (count empty-actions)))
    (is (= [:state/apply] [(ffirst empty-actions)]))
    (is (= :validation (get-in blank [:capture :capture/error :kind])))
    (is (= [] busy))))

(deftest today-request-loading-race-and-render-test
  (let [{:keys [state load-actions]} (connected-today)
        request (first (effect-actions load-actions))
        loaded (apply-patch state (workbench/expand state [:today/loaded 1 day-data]))
        next-load-actions (workbench/expand loaded [:today/load "2026-12-28"])
        next-state (apply-patch loaded next-load-actions)
        stale (apply-patch next-state (workbench/expand next-state [:today/loaded 1 day-data]))
        stale-render (workbench/render loaded)
        empty-data (assoc day-data :focus nil :entries [] :checkpoints [] :retroactive-recorded [])
        empty-state (apply-patch state (workbench/expand state [:today/loaded 1 empty-data]))]
    (is (= :http/load-day (first request)))
    (is (= {:request-id 1
            :day "2026-12-27"
            :zone "Asia/Seoul"
            :include-retroactive? false}
           (second request)))
    (is (= :loading (get-in state [:today :today/status])))
    (is (str/includes? (pr-str (workbench/render state)) "today-view"))
    (is (= 1 (get-in state [:today :today/request-id])))
    (is (get-in loaded [:today :today/data]))
    (is (= :loaded (get-in loaded [:today :today/status])))
    (is (hiccup-valid? stale-render))
    (is (str/includes? (pr-str stale-render) "오늘의 기록"))
    (is (str/includes? (pr-str stale-render) "점심 체크포인트"))
    (is (str/includes? (pr-str stale-render) "지난주 기록"))
    (is (str/includes? (pr-str stale-render) "적재"))
    (is (= :loading (get-in next-state [:today :today/status])))
    (is (= "2026-12-28" (get-in next-state [:today :today/day])))
    (is (= 2 (get-in next-state [:today :today/request-id])))
    (is (nil? (get-in stale [:today :today/data])))
    (is (= "2026-12-28" (get-in stale [:today :today/day])))
    (is (= :empty (if (str/includes? (pr-str (workbench/render empty-state)) "today-empty")
                    :empty :missing)))
    (is (hiccup-valid? (workbench/render empty-state)))))

(deftest today-date-filter-and-error-actions-test
  (let [{:keys [state]} (connected-today)
        previous-actions (workbench/expand state [:today/prev])
        previous (apply-patch state previous-actions)
        next-actions (workbench/expand previous [:today/next])
        next-day (apply-patch previous next-actions)
        retro (apply-patch state (workbench/expand state [:today/retroactive-toggle]))
        zone-actions (workbench/expand state [:today/load "2026-12-28" "Europe/Berlin"])
        zone-state (apply-patch state zone-actions)
        failed (apply-patch state
                            (workbench/expand state
                                              [:today/failed 1
                                               {:kind :auth
                                                :message "읽기 토큰이 없거나 거부되었습니다."}]))
        failed-view (workbench/render failed)]
    (is (= "2026-12-26" (get-in previous [:today :today/day])))
    (is (= "2026-12-27" (get-in next-day [:today :today/day])))
    (is (= :http/load-day (ffirst (effect-actions previous-actions))))
    (is (true? (get-in retro [:today :today/include-retroactive?])))
    (is (= "Europe/Berlin" (get-in zone-state [:today :today/zone])))
    (is (= "Europe/Berlin" (:zone (second (first (effect-actions zone-actions))))))
    (is (true? (:include-retroactive?
                (second (first (effect-actions (workbench/expand state [:today/retroactive-toggle])))))))
    (is (= :error (get-in failed [:today :today/status])))
    (is (str/includes? (pr-str failed-view) "today-error"))
    (is (str/includes? (pr-str failed-view) "data-error-kind \"auth\""))
    (is (str/includes? (pr-str failed-view) "다시 시도"))))
