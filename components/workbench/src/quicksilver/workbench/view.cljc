(ns quicksilver.workbench.view
  "Pure Hiccup rendering for the M5 Capture foundation."
  (:require [clojure.string :as str]
            #?(:clj [clojure.math :as math])
            [quicksilver.entity.api :as entity]
            [quicksilver.log.api :as log]
            [quicksilver.ui.api :as ui]
            [quicksilver.workbench.candidate :as candidate-api]
            [quicksilver.workbench.date :as date]))

(defn- mode-label [mode]
  (case mode
    :today "Today"
    :capture "Capture"
    :resume "Resume"
    :calendar "Calendar"
    :effort "Effort"
    :horizon "Horizon"
    :lab "실험"
    (name mode)))

(defn- weekday-label [weekday]
  (nth ["월" "화" "수" "목" "금" "토" "일"] weekday ""))

(defn- day-label [day]
  (if-let [[year month date] (date/parse-day day)]
    (str year "년 " month "월 " date "일 (" (weekday-label (date/day-of-week day)) ")")
    day))

(defn- short-id [id]
  (let [text (str id)]
    (if (> (count text) 8) (str (subs text 0 8) "…") text)))

(defn- role-label [role]
  (case role
    :read "읽기 (read)"
    :append "추가 (append)"
    :admin "관리자 (admin)"
    nil "확인되지 않음"
    (str role)))

(defn- connection-label [connection]
  (case (:connection/health connection)
    :ok "서버 연결됨"
    :error "서버 연결 오류"
    "확인 중"))

(defn- auth-mode-label [connection]
  (case (:connection/auth-mode connection)
    :enabled "활성"
    :disabled "비활성"
    "미확인"))

(defn- token-summary [connection]
  (let [read? (:connection/read-configured? connection)
        append? (:connection/append-configured? connection)]
    (cond
      (and read? append?) "읽기·추가 토큰 메모리 보관 중"
      read? "읽기 토큰만 메모리 보관 중"
      append? "추가 토큰만 메모리 보관 중"
      :else "토큰 없음")))

(defn- capture-busy? [capture]
  (contains? #{:preparing :queuing :sending} (:capture/status capture)))

(defn- connection-status-badge [{:keys [connection ui]}]
  (let [online? (:ui/online? ui)
        health (:connection/health connection)]
    (ui/badge {:class (str "qs-badge-connection"
                           (when-not online? " is-offline")
                           (when (= :ok health) " is-ok"))
               :data-testid "connection-status"
               :title (token-summary connection)}
              (if online? (connection-label connection) "오프라인"))))

(defn- titlebar [state]
  (let [ui (:ui state)
        mobile? (= :mobile (:ui/viewport ui))]
    [:header {:class "qs-titlebar"}
     [:div {:class "qs-titlebar-brand"}
      [:span {:class "qs-brand-mark" :aria-hidden "true"} "Q"]
      (when-not mobile?
        (ui/button {:class (str "qs-sidebar-toggle"
                                (when (:ui/sidebar-open? ui) " is-open"))
                    :aria-label (if (:ui/sidebar-open? ui) "사이드바 접기" "사이드바 열기")
                    :aria-expanded (str (boolean (:ui/sidebar-open? ui)))
                    :data-testid "sidebar-toggle"
                    :on {:click [:ui/toggle-sidebar]}}
                   ["☰"]))
      [:span {:class "qs-titlebar-title"} "Quicksilver"]
      (when-not mobile?
        [:span {:class "qs-titlebar-mode"} (mode-label (:mode state))])]
     [:div {:class "qs-titlebar-actions"}
      (ui/button {:class "qs-button qs-button-quiet"
                  :aria-label "실험 기능"
                  :data-testid "open-lab"
                  :on {:click [:ui/mode-changed :lab]}}
                 ["실험"])
      (ui/button {:class "qs-button qs-button-quiet"
                  :aria-label "연결 설정"
                  :data-testid "connection-open"
                  :on {:click [:ui/open-connection]}}
                 [(connection-status-badge state)])
      (ui/button {:class "qs-button qs-button-quiet"
                  :aria-label (str "테마 전환 (현재 " (name (:theme state)) ")")
                  :data-testid "theme-toggle"
                  :on {:click [:ui/theme-toggle]}}
                 [(if (= :dark (:theme state)) "☀" "☾")])]]))

(defn- outbox-pending-count [state]
  (count (get-in state [:outbox :outbox/items])))

(defn- activity-button [state mode glyph label testid]
  (let [pending (if (= mode :capture) (outbox-pending-count state) 0)]
    (ui/button {:class (str "qs-activity-item" (when (= mode (:mode state)) " is-active"))
                :aria-current (when (= mode (:mode state)) "page")
                :aria-label (if (pos? pending) (str label " (" pending "건 대기)") label)
                :data-testid testid
                :on {:click [:ui/mode-changed mode]}}
               [[:span {:class "qs-activity-glyph" :aria-hidden "true"} glyph]
                [:span {:class "qs-activity-label"} label]
                (when (pos? pending)
                  [:span {:class "qs-nav-badge" :data-testid "capture-pending-count"}
                   (str pending)])])))

(defn- activity-bar [state]
  [:nav {:class "qs-activity" :aria-label "주요 작업"}
   (activity-button state :today "◷" "오늘" "activity-today")
   (activity-button state :capture "✎" "기록" "activity-capture")
   (activity-button state :resume "↺" "재개" "activity-resume")
   (activity-button state :calendar "▦" "일정" "activity-calendar")
   (activity-button state :effort "◇" "작업" "activity-effort")
   (activity-button state :horizon "↗" "시야" "activity-horizon")])

(defn- mobile-mode-switch [state]
  (let [button (fn [mode glyph label testid]
                 (ui/button {:class (str "qs-top-mode" (when (= mode (:mode state)) " is-active"))
                             :aria-current (when (= mode (:mode state)) "page")
                             :aria-label label
                             :data-testid testid
                             :on {:click [:ui/mode-changed mode]}}
                            [[:span {:class "qs-top-mode-glyph" :aria-hidden "true"} glyph]
                             [:span {:class "qs-top-mode-label"} label]]))]
    [:nav {:class "qs-top-modes" :aria-label "탐색 모드"}
     (button :calendar "▦" "일정" "top-calendar")
     (button :effort "◇" "작업" "top-effort")
     (button :horizon "↗" "시야" "top-horizon")]))

(defn- calendar-day-button [state day]
  (let [selected? (= day (get-in state [:today :today/day]))
        today? (= day (get-in state [:session :session/today]))
        [_ _ date] (date/parse-day day)]
    [:button {:type "button"
              :class (str "qs-calendar-day"
                          (when selected? " is-selected")
                          (when today? " is-today"))
              :aria-current (when selected? "date")
              :aria-label (day-label day)
              :title (day-label day)
              :data-testid (str "calendar-" day)
              :on {:click [:today/load day]}}
     [:span {:class "qs-calendar-weekday"}
      (weekday-label (date/day-of-week day))]
     [:span {:class "qs-calendar-date"} date]]))

(defn- today-sidebar [state]
  (let [today (:today state)
        connection (:connection state)
        week (date/week-dates (:today/day today))]
    [:aside {:class "qs-sidebar" :aria-label "Today 보조 정보"}
     [:div {:class "qs-sidebar-inner"}
      [:div {:class "qs-sidebar-heading"} "Today"]
      [:p {:class "qs-sidebar-copy"}
       "날짜를 고르고 그 날의 기록·체크포인트·적재일을 확인합니다."]
      [:section {:class "qs-sidebar-section" :aria-labelledby "qs-sidebar-week"}
       [:h2 {:id "qs-sidebar-week" :class "qs-sidebar-section-title"} "선택한 주"]
       (into [:div {:class "qs-calendar-week"}]
             (map #(calendar-day-button state %) week))]
      [:section {:class "qs-sidebar-section"}
       [:h2 {:class "qs-sidebar-section-title"} "조회 조건"]
       [:p {:class "qs-meta-text"} (day-label (:today/day today))]
       [:p {:class "qs-meta-text"}
        (str "시간대: " (:today/zone today) " · 원본 :log/tz는 유지됩니다.")]
       (ui/button {:class "qs-button qs-button-secondary"
                   :data-testid "sidebar-today"
                   :on {:click [:today/go-today]}}
                  ["오늘로 이동"])]
      [:section {:class "qs-sidebar-section" :aria-labelledby "qs-sidebar-connection"}
       [:h2 {:id "qs-sidebar-connection" :class "qs-sidebar-section-title"} "연결"]
       [:p {:class "qs-meta-text"} (token-summary connection)]
       [:p {:class "qs-meta-text"}
        (str "읽기 역할: " (role-label (:connection/read-role connection)))]
       [:p {:class "qs-meta-text"}
        (str "추가 역할: " (role-label (:connection/append-role connection)))]
       (ui/button {:class "qs-button qs-button-secondary"
                   :on {:click [:ui/open-connection]}}
                  ["연결 설정"])]]]))

(declare capture-sidebar resume-sidebar capture-outbox-view calendar-sidebar effort-sidebar horizon-sidebar lab-sidebar)

(defn- sidebar [state]
  (case (:mode state)
    :today (today-sidebar state)
    :resume (resume-sidebar state)
    :calendar (calendar-sidebar state)
    :effort (effort-sidebar state)
    :horizon (horizon-sidebar state)
    :lab (lab-sidebar state)
    (capture-sidebar state)))

(defn- capture-sidebar [state]
  (let [connection (:connection state)
        capture (:capture state)]
    [:aside {:class "qs-sidebar" :aria-label "Capture 보조 정보"}
     [:div {:class "qs-sidebar-inner"}
      [:div {:class "qs-sidebar-heading"} "Capture"]
      [:p {:class "qs-sidebar-copy"}
       "한 줄 기록은 로컬 시각과 시간대·본문을 먼저 고정해 기기에 저장한 뒤 서버로 전송합니다. 서버 확인 전에는 목록에 넣지 않습니다."]
      [:section {:class "qs-sidebar-section" :aria-labelledby "qs-sidebar-connection"}
       [:h2 {:id "qs-sidebar-connection" :class "qs-sidebar-section-title"} "연결"]
       [:p {:class "qs-meta-text"} (token-summary connection)]
       [:p {:class "qs-meta-text"}
        (str "읽기 역할: " (role-label (:connection/read-role connection)))]
       [:p {:class "qs-meta-text"}
        (str "추가 역할: " (role-label (:connection/append-role connection)))]
       (ui/button {:class "qs-button qs-button-secondary"
                   :on {:click [:ui/open-connection]}}
                  ["연결 설정"])]
      [:section {:class "qs-sidebar-section"}
       [:h2 {:class "qs-sidebar-section-title"} "입력"]
       [:p {:class "qs-meta-text"} "Enter는 줄바꿈, Ctrl/⌘ + Enter는 저장입니다."]
       [:p {:class "qs-meta-text"}
        "실패한 요청은 같은 UUID·시각·본문으로 다시 보냅니다. 기기 대기열은 사이트 데이터 삭제 시 사라질 수 있습니다."]
       [:p {:class "qs-meta-text"}
        "실제 소요·결과·재개 메모는 선택 기록에만 넣고, 비워 둔 값은 :log/props에 기록하지 않습니다."]]
      (when (:capture/error capture)
        [:div {:class "qs-sidebar-section"}
         [:h2 {:class "qs-sidebar-section-title"} "마지막 오류"]
         [:p {:class "qs-error-text" :role "alert"}
          (:message (:capture/error capture))]])]]))

(defn- capture-receipt-view [capture]
  (when-let [{:keys [log/id inserted skipped]} (:capture/receipt capture)]
    [:div {:class "qs-receipt" :role "status" :data-testid "capture-receipt"
           :data-log-id (str id)}
     [:div {:class "qs-receipt-title"} "저장 확인"]
     [:div {:class "qs-receipt-detail"}
      (str "log " id " · inserted " inserted " · skipped " skipped)]
     (when (pos? skipped)
       [:p {:class "qs-meta-text"}
        "이 UUID와 payload는 서버에 이미 저장되어 있어 다시 쓰지 않고 확인만 했습니다."])]))

(defn- capture-status [state]
  (let [capture (:capture state)
        status (:capture/status capture)
        error (:capture/error capture)
        pending (:capture/pending capture)]
    [:div {:class "qs-capture-status" :data-testid "capture-status"}
     (cond
       (= status :preparing)
       [:p {:class "qs-status-line" :aria-live "polite"} "요청을 준비하는 중…"]

       (= status :queuing)
       [:p {:class "qs-status-line" :aria-live "polite"} "이 기기에 저장하는 중…"]

       (= status :queued)
       [:p {:class "qs-status-line" :aria-live "polite"}
        "이 기기에 저장했습니다. 서버 전송을 기다립니다."]

       (= status :sending)
       [:p {:class "qs-status-line" :aria-live "polite"}
        (str "저장 중…" (when pending (str " " (:log/id pending))))]

       (= status :error)
       [:div {:class "qs-error-box" :role "alert"}
        [:p {:class "qs-status-line"} "저장하지 못했습니다."]
        [:p {:class "qs-error-text"} (:message error)]
        [:div {:class "qs-capture-actions"}
         (ui/button {:class "qs-button qs-button-secondary"
                     :data-testid "capture-retry"
                     :on {:click [:capture/retry]}}
                    ["같은 요청 다시 보내기"])
         (when (= :auth (:kind error))
           (ui/button {:class "qs-button qs-button-secondary"
                       :on {:click [:ui/open-connection]}}
                      ["연결 설정"]))]]

       (= status :saved)
       [:p {:class "qs-status-line" :aria-live "polite"}
        "서버가 저장을 확인했습니다."]

       :else
       [:p {:class "qs-meta-text" :aria-live "polite"}
        (if (str/blank? (:capture/draft capture))
          "아직 기록이 없습니다. 짧은 한 줄부터 시작해도 됩니다."
          "저장하지 않은 초안이 이 페이지에만 있습니다. 페이지를 닫으면 사라집니다.")])
     (capture-receipt-view capture)]))

(defn- outbox-status-label [status]
  (case status
    :queued "이 기기에 저장됨"
    :sending "전송 중"
    :retryable "자동 재시도 대기"
    :auth "재인증 필요"
    :invalid "전송 보류"
    "대기 중"))

(defn- outbox-item-view [item]
  (let [status (:outbox/status item)
        error (:outbox/error item)]
    [:li {:class "qs-outbox-item" :data-testid "outbox-item"
          :data-log-id (str (:outbox/id item))}
     [:div {:class "qs-outbox-item-head"}
      [:p {:class "qs-outbox-body"} (:outbox/body item)]
      (ui/badge {:class "qs-outbox-badge"} (outbox-status-label status))]
     [:p {:class "qs-meta-text"}
      (str "log " (:outbox/id item) " · " (:outbox/day item))]
     (when error
       [:p {:class "qs-error-text" :role "alert"} (:message error)])
     (when (:outbox/next-attempt-at item)
       [:p {:class "qs-meta-text"}
        (str "다음 자동 재시도: " (.toLocaleTimeString (:outbox/next-attempt-at item) "ko-KR"))])
     [:div {:class "qs-outbox-actions"}
      (ui/button {:class "qs-button qs-button-secondary"
                  :disabled (= status :sending)
                  :data-testid "outbox-retry"
                  :on {:click [:outbox/retry (:outbox/id item)]}}
                 ["다시 시도"])
      (ui/button {:class "qs-button qs-button-quiet"
                  :disabled (= status :sending)
                  :data-testid "outbox-remove"
                  :on {:click [:outbox/remove (:outbox/id item)]}}
                 ["대기열에서 삭제"])]]))

(defn- capture-outbox-view [state]
  (let [outbox (:outbox state)
        items (:outbox/items outbox)
        receipt (:outbox/receipt outbox)]
    (ui/card {:class "qs-outbox-card"}
             [[:div {:class "qs-section-heading"}
               [:h2 {:class "qs-section-title"} "이 기기의 대기열"]
               [:span {:class "qs-count-badge" :data-testid "outbox-count"}
                (str (count items) "건")]]
              [:p {:class "qs-meta-text" :data-testid "outbox-note"}
               "서버가 확인하기 전까지 이 브라우저에 남습니다. 사이트 데이터나 기기 데이터를 삭제하면 대기 항목도 유실될 수 있습니다."]
              (cond
                (= :loading (:outbox/status outbox))
                [:p {:class "qs-meta-text"} "대기열을 불러오는 중…"]

                (= :error (:outbox/status outbox))
                [:p {:class "qs-error-text" :role "alert"} (:outbox/error outbox)]

                (empty? items)
                [:p {:class "qs-meta-text" :data-testid "outbox-empty"} "대기 중인 기록이 없습니다."]

                :else
                (into [:ul {:class "qs-outbox-list"}]
                      (map outbox-item-view items)))
              (when (and (:outbox/error outbox)
                         (not= :error (:outbox/status outbox)))
                [:p {:class "qs-error-text" :role "alert" :data-testid "outbox-error"}
                 (:outbox/error outbox)])
              (when receipt
                [:div {:class "qs-receipt" :role "status" :data-testid "outbox-receipt"
                       :data-log-id (str (:outbox/id receipt))}
                 [:div {:class "qs-receipt-title"} "서버 저장 확인"]
                 [:div {:class "qs-receipt-detail"}
                  (str "log " (:outbox/id receipt) " · " (:outbox/day receipt)
                       " · inserted " (:outbox/inserted receipt)
                       " · skipped " (:outbox/skipped receipt))]
                 [:p {:class "qs-meta-text"}
                  "서버가 같은 UUID의 저장을 확인해 대기열에서 제거했습니다."]])])))

(defn- capture-context-view [capture]
  (when-let [context (:capture/context capture)]
    [:div {:class "qs-callout qs-capture-context" :data-testid "capture-context"}
     [:p {:class "qs-callout-text"}
      (str "선택한 후보: " (:capture/action-title context)
           " · " (candidate-api/action-kind-label (:capture/action-kind context)))]
     [:p {:class "qs-meta-text"}
      "계획·예상 소요는 실적과 별개입니다. 실제 소요·결과·재개 메모는 아래 선택 기록에 남깁니다."]]))

(defn- capture-optional-fields [capture]
  [:details {:class "qs-capture-optional"
             :data-testid "capture-optional"
             :open (some? (:capture/context capture))}
   [:summary {:class "qs-capture-optional-summary"
              :data-testid "capture-optional-summary"}
    "선택 기록 (실제 소요·결과·재개 메모)"]
   [:div {:class "qs-capture-optional-grid"}
    [:div {:class "qs-form-row"}
     [:label {:class "qs-field-label" :for "qs-capture-spent"} "실제 소요 (분)"]
     [:input {:id "qs-capture-spent" :class "qs-input" :type "number" :min 1
              :step 1 :inputmode "numeric" :name "spent-min"
              :value (or (:capture/spent-min capture) "")
              :data-testid "capture-spent-min"
              :on {:input [:capture/spent-changed :event/target.value]}}]]
    [:div {:class "qs-form-row"}
     [:label {:class "qs-field-label" :for "qs-capture-outcome"} "결과"]
     [:select {:id "qs-capture-outcome" :class "qs-input" :name "outcome"
               :value (or (:capture/outcome capture) "")
               :data-testid "capture-outcome"
               :on {:change [:capture/outcome-changed :event/target.value]}}
      [:option {:value ""} "선택 안 함"]
      [:option {:value "completed"} "완료"]
      [:option {:value "incomplete"} "중단"]
      [:option {:value "not-started"} "미착수"]]]
    [:div {:class "qs-form-row qs-capture-optional-wide"}
     [:label {:class "qs-field-label" :for "qs-capture-resume"} "재개 메모"]
     [:textarea {:id "qs-capture-resume" :class "qs-input" :rows 2
                 :name "resume" :spellcheck "false"
                 :placeholder "다음에 이어서 볼 지점"
                 :value (or (:capture/resume capture) "")
                 :data-testid "capture-resume"
                 :on {:input [:capture/resume-changed :event/target.value]}}]]]
   [:p {:class "qs-meta-text"}
    "비워 둔 값은 :log/props에 키를 만들지 않습니다. 자동 완료나 미상의 완료 처리도 하지 않습니다."]])

(defn- capture-view [state]
  (let [capture (:capture state)
        busy? (capture-busy? capture)
        connection (:connection state)
        children [[:label {:class "qs-field-label" :for "qs-capture-body"} "기록"]
                  (ui/textarea {:id "qs-capture-body"
                                :class "qs-capture-input"
                                :name "body"
                                :value (or (:capture/draft capture) "")
                                :placeholder "예: 로그인 화면의 오류가 재현되지 않음 @aidlab"
                                :rows 5
                                :aria-describedby "qs-capture-hint"
                                :data-testid "capture-input"
                                :on {:input [:capture/input :event/target.value]}})
                  [:p {:id "qs-capture-hint" :class "qs-field-hint"}
                   "Ctrl/⌘ + Enter로 저장합니다. IME 조합 중에는 제출하지 않습니다."]
                  (capture-context-view capture)
                  (capture-optional-fields capture)
                  [:div {:class "qs-capture-actions"}
                   (ui/button {:class "qs-button qs-button-primary"
                               :disabled busy?
                               :aria-busy (str busy?)
                               :data-testid "capture-submit"
                               :on {:click [:capture/submit]}}
                              [(if busy? "저장 중…" "저장")])
                   (when (and (:capture/pending capture)
                              (= :error (:capture/status capture)))
                     (ui/button {:class "qs-button qs-button-secondary"
                                 :data-testid "capture-retry-secondary"
                                 :on {:click [:capture/retry]}}
                                ["다시 보내기"]))]
                  (capture-status state)]]
    [:main {:class "qs-main" :id "qs-main-content"}
     [:div {:class "qs-content qs-capture-content"}
      [:div {:class "qs-page-heading"}
       [:p {:class "qs-eyebrow"} "Capture"]
       [:h1 {:class "qs-page-title"} "지금 쓸 수 있는 한 줄"]
       [:p {:class "qs-page-lede"}
        (str "프로젝트나 태그를 정하지 않아도 됩니다. 기록한 시각과 시간대("
             (get-in state [:session :session/zone])
             ")는 지금 이 기기의 것으로 확정됩니다.")]]
      (when-not (:connection/append-configured? connection)
        [:div {:class "qs-callout" :role "status"}
         [:p {:class "qs-callout-text"}
          "추가 토큰이 없어도 이 기기에 먼저 저장됩니다. 연결·인증 후 같은 UUID로 전송합니다."]
         (ui/button {:class "qs-button qs-button-secondary"
                     :on {:click [:ui/open-connection]}}
                    ["연결 설정"])])
      (ui/card {:class "qs-capture-card"} children)
      (capture-outbox-view state)
      [:p {:class "qs-footnote"}
       "로컬 대기열은 이 브라우저에 남습니다. 사이트 데이터나 기기 데이터를 삭제하면 아직 서버가 확인하지 않은 대기 항목도 사라질 수 있습니다."]]]))

(defn- tag-nodes [tags]
  (into [:div {:class "qs-timeline-tags"}]
        (map (fn [tag]
               (let [label (if (namespace tag)
                             (str (namespace tag) "/" (name tag))
                             (name tag))]
                 (ui/badge {:class "qs-tag"} (str "#" label))))
             tags)))

(defn- timeline-item-content [entry]
  (let [kind (:log/kind entry)
        local-time (:local-time entry)
        recorded-day (:recorded-day entry)
        original-day (:original-day entry)
        loaded-day (:loaded-day entry)]
    [[:div {:class "qs-timeline-meta"}
      [:span {:class "qs-timeline-time"}
       (if (= :day local-time) "날짜만" local-time)]
      (ui/badge {:class "qs-kind-badge"}
                (if (= :checkpoint kind) "체크포인트" "기록"))
      (when (:different-zone? entry)
        (ui/badge {:class "qs-zone-badge"} (:log/tz entry)))
      (when (and (:retroactive? entry) (nil? original-day))
        (ui/badge {:class "qs-retro-badge"}
                  (str "소급" (when recorded-day (str " · " recorded-day)))))
      (when original-day
        (ui/badge {:class "qs-retro-badge"} (str "발생 " original-day)))
      (when loaded-day
        (ui/badge {:class "qs-retro-badge"} (str "적재 " loaded-day)))]
     [:p {:class "qs-timeline-body"} (:log/body entry)]
     (when (seq (:log/tags entry))
       (tag-nodes (:log/tags entry)))
     [:div {:class "qs-timeline-foot"}
      [:span {:class "qs-log-id" :title (str (:log/id entry))}
       (str "log " (short-id (:log/id entry)))]]]))

(defn- timeline-item [entry]
  (let [kind (:log/kind entry)]
    (into [:li {:class (str "qs-timeline-item qs-kind-" (name kind))
                :data-log-id (str (:log/id entry))
                :data-kind (name kind)
                :data-testid "timeline-item"}]
          (timeline-item-content entry))))

(defn- calendar-key-string [day facet id]
  (str day "|" (name facet) "|" id))

(defn- calendar-record-selected? [calendar entry day facet]
  (let [selection-key (:calendar/selected-key calendar)]
    (if (and selection-key (uuid? (:calendar/log-id selection-key)))
      (and (= (:calendar/log-id selection-key) (:log/id entry))
           (= (:calendar/day selection-key) day)
           (= (:calendar/facet selection-key) facet))
      (= (:log/id entry) (:calendar/selected-id calendar)))))

(defn- calendar-record [calendar entry day facet]
  (let [kind (:log/kind entry)
        selected? (calendar-record-selected? calendar entry day facet)]
    (into [:li {:class (str "qs-timeline-item qs-calendar-record qs-kind-" (name kind)
                            (when selected? " is-selected"))
                :data-log-id (str (:log/id entry))
                :data-calendar-key (calendar-key-string day facet (:log/id entry))
                :data-kind (name kind)
                :data-testid "calendar-record"
                :tabindex -1
                :aria-current (when selected? "true")
                :data-selected (when selected? "true")}]
          (concat (timeline-item-content entry)
                  [[:div {:class "qs-calendar-record-actions"}
                    (ui/button {:class "qs-button qs-button-secondary"
                                :data-testid "calendar-select"
                                :aria-pressed (str selected?)
                                :on {:click [:calendar/select-log (:log/id entry)
                                             {:calendar/log-id (:log/id entry)
                                              :calendar/day day
                                              :calendar/facet facet}]}}
                               [(if selected? "선택됨" "선택")])]]))))

(defn- retroactive-projections [logs zone]
  (vec
   (mapcat (fn [entry]
             (let [occurrence-day (:log/day entry)
                   view (log/day->view-model occurrence-day [entry] {:zone-id zone})
                   loaded-day (when (:log/sys-at entry)
                                (log/instant->day (:log/sys-at entry) zone))]
               (map (fn [item]
                      (assoc item
                             :original-day occurrence-day
                             :loaded-day loaded-day))
                    (concat (:entries view) (:checkpoints view)))))
           logs)))

(defn- today-projection [data]
  (let [zone (:zone-id data)
        day (:day data)
        main (log/day->view-model day
                                  (concat (:entries data) (:checkpoints data))
                                  {:zone-id zone})]
    {:day day
     :zone-id zone
     :focus (:focus data)
     :entries (:entries main)
     :checkpoints (:checkpoints main)
     :retroactive (retroactive-projections (:retroactive-recorded data) zone)}))

(defn- focus-card [focus]
  (when-not (str/blank? (or focus ""))
    (ui/card {:class "qs-focus-card"}
             [[:h2 {:class "qs-section-title"} "이 날의 초점"]
              [:p {:class "qs-focus-text"} focus]])))

(defn- timeline-section [title items testid & [note]]
  (when (seq items)
    [:section {:class "qs-timeline-section" :data-testid testid}
     [:div {:class "qs-section-heading"}
      [:h2 {:class "qs-section-title"} title]
      (ui/badge {:class "qs-count-badge"} (str (count items)))]
     (when note
       [:p {:class "qs-meta-text"} note])
     (into [:ol {:class "qs-timeline"}] (map timeline-item items))]))

(defn- today-empty []
  [:div {:class "qs-empty-state" :data-testid "today-empty"}
   [:p {:class "qs-empty-title"} "이 날의 기록이 없습니다."]
   [:p {:class "qs-meta-text"}
    "날짜를 바꾸거나 한 줄을 기록해 보세요."]
   (ui/button {:class "qs-button qs-button-primary"
               :on {:click [:ui/mode-changed :capture]}}
              ["기록하기"])])

(defn- today-loaded-view [projection]
  (let [focus (:focus projection)
        entries (:entries projection)
        checkpoints (:checkpoints projection)
        retroactive (:retroactive projection)]
    (if (and (str/blank? (or focus ""))
             (empty? entries)
             (empty? checkpoints)
             (empty? retroactive))
      (today-empty)
      (into [:div {:class "qs-today-loaded" :data-testid "today-loaded"}]
            (remove nil?
                    [(focus-card focus)
                     (timeline-section "기록" entries "timeline-entries")
                     (timeline-section "체크포인트" checkpoints "timeline-checkpoints")
                     (timeline-section "소급 기록" retroactive "timeline-retroactive"
                                       "다른 날짜에 발생했지만 이 날짜에 적재된 기록입니다.")])))))

(defn- today-read-needed []
  [:div {:class "qs-callout qs-callout-stack" :role "status" :data-testid "today-needs-read"}
   [:p {:class "qs-callout-text"}
    "읽기 토큰을 연결하면 이 날짜의 기록을 불러옵니다. 읽기 자격 없이 조회하지 않습니다."]
   (ui/button {:class "qs-button qs-button-secondary"
               :on {:click [:ui/open-connection]}}
              ["연결 설정"])])

(defn- today-loading []
  [:div {:class "qs-loading-state" :data-testid "today-loading" :aria-live "polite"}
   [:span {:class "qs-loading-indicator" :aria-hidden "true"} "…"]
   "기록을 불러오는 중…"])

(defn- today-error-view [state]
  (let [error (get-in state [:today :today/error])
        kind (:kind error)]
    [:div {:class "qs-error-box" :role "alert" :data-testid "today-error"
           :data-error-kind (name (or kind :http))}
     [:p {:class "qs-status-line"} "기록을 불러오지 못했습니다."]
     [:p {:class "qs-error-text"} (:message error)]
     [:div {:class "qs-capture-actions"}
      (ui/button {:class "qs-button qs-button-secondary"
                  :data-testid "today-retry"
                  :on {:click [:today/refresh]}}
                 ["다시 시도"])
      (when (= :auth kind)
        (ui/button {:class "qs-button qs-button-secondary"
                    :on {:click [:ui/open-connection]}}
                   ["연결 설정"]))]]))

(defn- today-idle [state]
  (let [read? (get-in state [:connection :connection/read-configured?])]
    [:div {:class "qs-empty-state" :data-testid "today-idle"}
     [:p {:class "qs-empty-title"}
      (if read? "아직 불러오지 않은 날짜입니다." "기록을 불러오려면 읽기 토큰이 필요합니다.")]
     (ui/button {:class "qs-button qs-button-secondary"
                 :disabled (not read?)
                 :on {:click [:today/refresh]}}
                ["불러오기"])]))

(defn- today-nav [state]
  (let [today (:today state)
        read? (get-in state [:connection :connection/read-configured?])
        loading? (= :loading (:today/status today))]
    [:div {:class "qs-today-toolbar"}
     [:div {:class "qs-date-nav" :role "group" :aria-label "날짜 이동"}
      (ui/button {:class "qs-button qs-button-secondary qs-icon-button"
                  :aria-label "이전 날"
                  :data-testid "day-prev"
                  :on {:click [:today/prev]}}
                 ["‹"])
      [:label {:class "qs-visually-hidden" :for "qs-day-input"} "날짜"]
      [:input {:id "qs-day-input" :class "qs-date-input" :type "date" :name "day"
               :value (:today/day today)
               :data-testid "day-input"
               :on {:change [:today/date-changed :event/target.value]}}]
      (ui/button {:class "qs-button qs-button-secondary qs-icon-button"
                  :aria-label "다음 날"
                  :data-testid "day-next"
                  :on {:click [:today/next]}}
                 ["›"])]
     [:div {:class "qs-today-filters"}
      (ui/button {:class "qs-button qs-button-secondary"
                  :data-testid "today-button"
                  :on {:click [:today/go-today]}}
                 ["오늘"])
      (ui/button {:class "qs-button qs-button-quiet qs-icon-button"
                  :aria-label "새로고침"
                  :data-testid "today-refresh"
                  :disabled (or (not read?) loading?)
                  :on {:click [:today/refresh]}}
                 ["↻"])
      [:label {:class "qs-toggle qs-retroactive-toggle" :for "qs-retroactive"}
       [:input {:id "qs-retroactive" :type "checkbox" :name "retroactive"
                :checked (:today/include-retroactive? today)
                :data-testid "retroactive-toggle"
                :on {:change [:today/retroactive-toggle]}}]
       [:span {:class "qs-toggle-label"} "소급 기록 포함"]]]]))

(defn- candidate-condition-label [condition]
  (case condition
    :membership "계획 포함"
    :revision "계획 판"
    :plan-state "세션 후보 상태"
    :task-state "Task 상태"
    :prerequisites "선행 준비"
    :resources "장비"
    :window "연속 가용 구간"
    (name condition)))

(defn- candidate-observed-label [value]
  (case value
    :present "포함됨"
    :absent "포함되지 않음"
    :current "현재 판"
    :superseded "대체됨"
    :adopted "세션 후보로 평가(저장 아님)"
    :draft "초안"
    :paused "일시 중지"
    :open "열림"
    :done "완료"
    :cancelled "취소됨"
    :met "충족됨"
    :unmet "미충족"
    :ready "준비됨"
    :unavailable "사용 불가"
    :fits "연속 가능"
    :too-short "연속 구간 부족"
    :unknown "미확인"
    :missing "입력 없음"
    (name (or value :unknown))))

(defn- candidate-state-label [decision knowledge]
  (cond
    (= :error (:knowledge/status knowledge)) "지식 정본 오류"
    (not= :loaded (:knowledge/status knowledge)) "규칙 확인 중"
    (and (map? decision) (false? (:ok decision))) "판단 오류"
    (nil? decision) "미확인"
    :else (case (:decision/state decision)
            :blocked "규칙상 차단"
            :unknown "미확인"
            :eligible "규칙상 가능"
            "미확인")))

(defn- candidate-state-class [decision knowledge]
  (cond
    (= :error (:knowledge/status knowledge)) "is-blocked"
    (not= :loaded (:knowledge/status knowledge)) "is-unknown"
    (and (map? decision) (false? (:ok decision))) "is-blocked"
    (nil? decision) "is-unknown"
    :else (case (:decision/state decision)
            :blocked "is-blocked"
            :unknown "is-unknown"
            :eligible "is-eligible"
            "is-unknown")))

(defn- candidate-outcome-label [outcome]
  (case outcome
    :completed "완료"
    :incomplete "중단"
    :not-started "미착수"
    :missing "미확인"
    "결과 미기록"))

(defn- candidate-decision-reasons [decision kind]
  (cond
    (nil? decision) nil

    (and (map? decision) (false? (:ok decision)))
    [:div {:class "qs-candidate-reasons" :data-testid (str "candidate-" (name kind) "-reasons")}
     [:p {:class "qs-error-text" :role "alert"} (:message (:error decision))]]

    :else
    (let [blockers (:decision/blockers decision)
          unknowns (:decision/unknowns decision)
          state (:decision/state decision)]
      [:div {:class "qs-candidate-reasons" :data-testid (str "candidate-" (name kind) "-reasons")
             :data-decision-state (name state)}
       (when (seq blockers)
         [:div {:class "qs-reason-block"}
          [:p {:class "qs-reason-title"} "확인된 차단"]
          (into [:ul {:class "qs-reason-list"}]
                (map (fn [{:keys [decision/condition decision/observed]}]
                       [:li {:class "qs-reason-item is-blocked"
                             :data-testid (str "candidate-" (name kind) "-blocker")}
                        (str (candidate-condition-label condition) " · "
                             (candidate-observed-label observed))])
                     blockers))])
       (when (seq unknowns)
         [:div {:class "qs-reason-block"}
          [:p {:class "qs-reason-title"} "미확인"]
          (into [:ul {:class "qs-reason-list"}]
                (map (fn [{:keys [decision/condition decision/observed decision/reason]}]
                       [:li {:class "qs-reason-item is-unknown"
                             :data-testid (str "candidate-" (name kind) "-unknown")}
                        (str (candidate-condition-label condition) " · "
                             (if (= :missing reason)
                               "입력 없음"
                               (candidate-observed-label observed)))])
                     unknowns))])
       (when (and (= state :eligible) (empty? blockers) (empty? unknowns))
         [:p {:class "qs-reason-ok"}
          "필요한 조건이 모두 확인되었습니다. 이 판단은 일정 확정이 아닙니다."])])))

(defn- candidate-window-summary [projection]
  (let [window (:project/window projection)
        summary (:window/summary window)
        error (:window/error window)]
    [:div {:class "qs-candidate-window-summary" :data-testid "candidate-window-summary"}
     (cond
       error
       [:p {:class "qs-error-text" :role "alert"}
        (or (:message (:error error))
            "가용 구간을 계산하지 못했습니다.")]

       summary
       (let [total (:window/total-minutes summary)
             longest (or (get-in summary [:window/longest :window/minutes]) 0)
             occupied (:window/occupied-minutes summary)
             overlap (:window/occupied-overlap-minutes summary)]
         [:div {:class "qs-window-summary-grid"}
          [:p {:class "qs-window-summary-primary"}
           (str "가용 합계 " total "분 · 최장 연속 " longest "분")]
          [:p {:class "qs-meta-text"}
           (str "점유 " occupied "분" (when (pos? overlap)
                                     (str " · 겹침 " overlap "분")))]])

       :else
       [:p {:class "qs-meta-text"}
        "가용 구간을 입력하고 평가하면 합계·최장 연속을 계산합니다."])]))

(defn- candidate-action-record-label [record]
  (if record
    (let [props (:log/props record)
          spent (:planning/spent-min props)]
      (str "최근 기록: " (candidate-outcome-label (:planning/outcome props))
           (when spent (str " · " spent "분"))
           " · " (:log/body record)))
    "기록 없음 · 실제 소요 미상"))

(defn- candidate-action-view [state projection kind]
  (let [action (if (= kind :main) (:project/main projection) (:project/precheck projection))
        candidate (:project/candidate projection)
        decision (:candidate/decision action)
        knowledge (:project/knowledge projection)
        selected? (= kind (:candidate/selected candidate))
        demo? (:candidate/demo? candidate)
        busy? (capture-busy? (:capture state))
        record (:candidate/record action)
        label (candidate-api/action-kind-label kind)
        testid-prefix (if (= kind :main) "candidate-main" "candidate-precheck")
        fit (:candidate/fit action)
        estimate (:candidate/estimate-min action)]
    [:section {:class "qs-candidate-action"
               :data-testid (str testid-prefix "-action")}
     [:div {:class "qs-candidate-action-head"}
      [:div {}
       [:p {:class "qs-eyebrow"} label]
       [:h3 {:class "qs-candidate-action-title"}
        (:candidate/title action)]]
      [:div {:class "qs-candidate-action-badges"}
       (when selected?
         (ui/badge {:class "qs-candidate-selected" :data-testid (str testid-prefix "-selected")}
                   "선택됨"))
       (ui/badge {:class (str "qs-candidate-state " (candidate-state-class decision knowledge))
                  :data-testid (str testid-prefix "-status")}
                 (candidate-state-label decision knowledge))]]
     [:p {:class "qs-meta-text"}
      (str (if estimate (str "예상 " estimate "분") "예상 미입력")
           (when (:candidate/continuous? action) " · 연속 필요")
           (when (and fit (not (:candidate/continuous? action)))
             (str " · 최장 연속 "
                  (or (get-in fit [:window/summary :window/longest :window/minutes]) 0) "분")))]
     (when (and (= kind :precheck) (not (:candidate/continuous? action)))
       [:p {:class "qs-meta-text"}
        "사전 점검은 별개 행동입니다. 완료해도 본 검사 완료로 바뀌지 않습니다."])
     (candidate-decision-reasons decision kind)
     (when (= kind :main)
       [:p {:class "qs-meta-text"}
        "M5는 연속 필요 여부와 무관하게 하나의 연속 가용 구간만 채웁니다."])
     [:p {:class "qs-meta-text"
          :data-testid (str testid-prefix "-task-state")}
      "Task 상태: open (세션 임시) · 계획: 세션 후보(저장된 채택 아님) · 현재 판"]
     [:p {:class "qs-candidate-record-line"
          :data-testid (str testid-prefix "-record")}
      (candidate-action-record-label record)]
     [:div {:class "qs-candidate-action-buttons"}
      (ui/button {:class "qs-button qs-button-secondary"
                  :aria-pressed (str selected?)
                  :disabled demo?
                  :data-testid (str testid-prefix "-select")
                  :on {:click [:candidate/select kind]}}
                 ["이 행동 선택"])
      (ui/button {:class "qs-button qs-button-primary"
                  :disabled (or demo? busy?)
                  :data-testid (str testid-prefix "-record-button")
                  :on {:click [:candidate/record kind]}}
                 ["기록 남기기"])]
     (when demo?
       [:p {:class "qs-meta-text"}
        "가상 예시에서는 선택·기록을 저장하지 않습니다."])]))

(defn- candidate-field [{:keys [id label value testid on attrs] :as field}]
  (let [field-name (:name field)
        field-type (:type field)
        input-type (or field-type "text")]
    [:div {:class "qs-form-row"}
     (when-not (= input-type "checkbox")
       [:label {:class "qs-field-label" :for id} label])
     (if (= input-type "select")
       (into [:select (merge {:id id :class "qs-input" :name field-name
                              :value (or value "") :data-testid testid :on on}
                             attrs)]
             (map (fn [option]
                    [:option {:value (:value option)} (:label option)])
                  (:options field)))
       (if (= input-type "checkbox")
         [:label {:class "qs-toggle qs-candidate-toggle" :for id}
          [:input (merge {:id id :type "checkbox" :name field-name
                          :checked (boolean value) :data-testid testid :on on}
                         attrs)]
          [:span {:class "qs-toggle-label"} label]]
         [:input (merge {:id id :class "qs-input" :type input-type :name field-name
                         :value (or value "") :data-testid testid :on on}
                        attrs)]))]))

(defn- candidate-pair-fields [candidate label start-key end-key start-id end-id]
  [:div {:class "qs-candidate-pair"}
   [:p {:class "qs-field-label"} label]
   [:div {:class "qs-candidate-pair-inputs"}
    [:input {:id start-id :class "qs-input" :type "time" :name (str start-key)
             :value (or (get candidate start-key) "")
             :aria-label (str label " 시작")
             :data-testid start-id
             :on {:change [:candidate/set start-key :event/target.value]}}]
    [:span {:class "qs-pair-separator" :aria-hidden "true"} "–"]
    [:input {:id end-id :class "qs-input" :type "time" :name (str end-key)
             :value (or (get candidate end-key) "")
             :aria-label (str label " 끝")
             :data-testid end-id
             :on {:change [:candidate/set end-key :event/target.value]}}]]])

(defn- candidate-form [state]
  (let [candidate (get state :candidate)
        demo? (:candidate/demo? candidate)
        window-label (if demo? "통화" "약속 2")]
    [:details {:class "qs-candidate-form" :data-testid "candidate-form"}
     [:summary {:class "qs-candidate-form-summary"} "후보 입력"]
     [:form {:class "qs-candidate-form-body" :novalidate true
             :on {:submit [:candidate/evaluate]}}
      [:div {:class "qs-candidate-form-grid"}
       (candidate-field {:id "qs-candidate-name" :label "작업명" :name "name"
                         :value (:candidate/name candidate)
                         :testid "candidate-name"
                         :on {:input [:candidate/set :candidate/name :event/target.value]}})
       (candidate-field {:id "qs-candidate-estimate" :label "예상 소요 (분)" :name "estimate"
                         :type "number" :value (:candidate/estimate-min candidate)
                         :testid "candidate-estimate"
                         :attrs {:min 1 :step 1 :inputmode "numeric"}
                         :on {:input [:candidate/set :candidate/estimate-min :event/target.value]}})
       (candidate-field {:id "qs-candidate-equipment" :label "장비"
                         :name "equipment" :type "select"
                         :value (:candidate/equipment candidate)
                         :testid "candidate-equipment"
                         :options [{:value "unknown" :label "미확인"}
                                   {:value "ready" :label "준비됨"}
                                   {:value "unavailable" :label "사용 불가"}]
                         :on {:change [:candidate/set :candidate/equipment :event/target.value]}})
       (candidate-field {:id "qs-candidate-prerequisites" :label "선행 준비"
                         :name "prerequisites" :type "select"
                         :value (:candidate/prerequisites candidate)
                         :testid "candidate-prerequisites"
                         :options [{:value "unknown" :label "미확인"}
                                   {:value "met" :label "충족됨"}
                                   {:value "unmet" :label "미충족"}]
                         :on {:change [:candidate/set :candidate/prerequisites :event/target.value]}})]
      [:div {:class "qs-candidate-form-checks"}
       (candidate-field {:id "qs-candidate-continuous" :label "연속 필요"
                         :name "continuous" :type "checkbox"
                         :value (:candidate/continuous? candidate)
                         :testid "candidate-continuous"
                         :on {:change [:candidate/set :candidate/continuous? :event/target.checked]}})]
      [:div {:class "qs-candidate-window"}
       [:p {:class "qs-field-label"} "가용 구간"]
       [:div {:class "qs-candidate-pair-inputs"}
        [:input {:id "qs-candidate-window-start" :class "qs-input" :type "time"
                 :name "window-start" :value (or (:candidate/window-start candidate) "")
                 :aria-label "가용 구간 시작" :data-testid "candidate-window-start"
                 :on {:change [:candidate/set :candidate/window-start :event/target.value]}}]
        [:span {:class "qs-pair-separator" :aria-hidden "true"} "–"]
        [:input {:id "qs-candidate-window-end" :class "qs-input" :type "time"
                 :name "window-end" :value (or (:candidate/window-end candidate) "")
                 :aria-label "가용 구간 끝" :data-testid "candidate-window-end"
                 :on {:change [:candidate/set :candidate/window-end :event/target.value]}}]]]
      [:details {:class "qs-candidate-occupied" :data-testid "candidate-occupied" :open demo?}
       [:summary {:class "qs-candidate-occupied-summary"} "준비·약속·마무리 시간 (선택)"]
       [:div {:class "qs-candidate-occupied-grid"}
        (candidate-pair-fields candidate "준비" :candidate/prep-start :candidate/prep-end
                               "candidate-prep-start" "candidate-prep-end")
        (candidate-pair-fields candidate "약속 1" :candidate/appointment1-start
                               :candidate/appointment1-end "candidate-appointment1-start"
                               "candidate-appointment1-end")
        (candidate-pair-fields candidate window-label :candidate/appointment2-start
                               :candidate/appointment2-end "candidate-appointment2-start"
                               "candidate-appointment2-end")
        (candidate-pair-fields candidate "마무리" :candidate/finish-start :candidate/finish-end
                               "candidate-finish-start" "candidate-finish-end")]]
      [:div {:class "qs-candidate-form-actions"}
       (ui/button {:class "qs-button qs-button-primary" :type "submit"
                   :data-testid "candidate-evaluate"}
                  ["평가"])
       (ui/button {:class "qs-button qs-button-secondary"
                   :data-testid "candidate-reset"
                   :on {:click [:candidate/reset]}}
                  ["초기화"])]]]))

(defn- candidate-observation-row [state entry]
  (let [selected (set (get-in state [:candidate :candidate/observation-ids]))
        props (:log/props entry)
        id (:log/id entry)
        outcome (:planning/outcome props)
        spent (:planning/spent-min props)
        when-info (candidate-api/log-local-day-time entry (get-in state [:session :session/display-zone]))]
    [:li {:class "qs-observation-row" :data-testid "candidate-observation-row"}
     [:label {:class "qs-toggle qs-observation-toggle" :for (str "qs-observation-" id)}
      [:input {:id (str "qs-observation-" id) :type "checkbox"
               :checked (contains? selected id)
               :data-testid (str "candidate-observation-" id)
               :on {:change [:candidate/toggle-observation id]}}]
      [:span {:class "qs-observation-label"}
       (str (:log/body entry) " · " (:log/day when-info)
            (when (not= :day (:local-time when-info)) (str " " (:local-time when-info)))
            " · " (candidate-outcome-label outcome)
            (when spent (str " · " spent "분")))]]]))

(defn- candidate-estimate-summary [projection]
  (let [estimate (:project/estimate projection)
        selected (get-in projection [:project/candidate :candidate/observation-ids])]
    [:div {:class "qs-estimate-summary" :data-testid "candidate-estimate-summary"}
     (cond
       (nil? estimate)
       [:p {:class "qs-meta-text"}
        (if (seq selected)
          "선택한 관측을 계산하지 못했습니다."
          "선택한 관측이 없습니다. 예상 소요만 사용하며 성공 추정을 만들지 않습니다.")]

       (and (map? estimate) (false? (:ok estimate)))
       [:p {:class "qs-error-text" :role "alert"} (:message (:error estimate))]

       (= :known (:estimate/state estimate))
       [:div {:class "qs-estimate-known"}
        [:p {:class "qs-window-summary-primary"}
         (str "표본 " (:estimate/sample-count estimate) "건 · 중앙값 "
              (:estimate/median-minutes estimate) "분 · 최소 "
              (:estimate/min-minutes estimate) "분 · 최대 "
              (:estimate/max-minutes estimate) "분")]
        [:p {:class "qs-meta-text"}
         (str "근거 " (count (:estimate/evidence-ids estimate)) "건: "
              (str/join ", " (map short-id (:estimate/evidence-ids estimate))))]
        (when (some pos? (vals (:estimate/exclusion-counts estimate)))
          [:p {:class "qs-meta-text"}
           (str "제외: " (pr-str (:estimate/exclusion-counts estimate)))])]

       :else
       [:div {:class "qs-estimate-unknown"}
        [:p {:class "qs-meta-text"}
         "선택한 관측에 완료·근거·실제 소요가 확인된 표본이 없습니다. 추정하지 않습니다."]
        (when (seq (:estimate/exclusions estimate))
          [:p {:class "qs-meta-text"}
           (str "제외 " (count (:estimate/exclusions estimate)) "건의 이유를 기록했습니다.")])])]))

(defn- candidate-evidence [state projection]
  (let [knowledge (:project/knowledge projection)
        rule (:knowledge/rule knowledge)
        plan (:project/plan projection)
        window (:project/window projection)
        observations (:project/observations projection)
        candidates (candidate-api/observation-candidates state)]
    [:div {:class "qs-candidate-evidence" :data-testid "candidate-evidence"}
     [:h3 {:class "qs-section-title"} "판단 근거"]
     [:div {:class "qs-evidence-grid"}
      [:div {}
       [:p {:class "qs-field-label"} "Knowledge"]
       [:p {:class "qs-meta-text"}
        (str "문서 버전 " (:knowledge/version knowledge)
             (when rule (str " · 규칙 " (name (:rule/id rule)) " v" (:rule/version rule))))]]
      [:div {}
       [:p {:class "qs-field-label"} "세션 임시 계획"]
       [:p {:class "qs-meta-text" :data-testid "candidate-plan-id"}
        (str "plan " (:plan-id plan))]
       [:p {:class "qs-meta-text" :data-testid "candidate-revision-id"}
        (str "revision " (:plan-revision-id plan))]
       [:p {:class "qs-meta-text" :data-testid "candidate-task-id"}
        (str "main task " (get-in projection [:project/main :candidate/task-id]))]]
      [:div {}
       [:p {:class "qs-field-label"} "가용 구간"]
       (when (:window/summary window)
         [:p {:class "qs-meta-text"}
          (str "원시 점유 " (get-in window [:window/summary :window/occupied-raw-minutes])
               "분 · 합집합 " (get-in window [:window/summary :window/occupied-minutes])
               "분 · 겹침 " (get-in window [:window/summary :window/occupied-overlap-minutes])
               "분")])
       [:p {:class "qs-meta-text"}
        (str "조회/평가 시간대: " (get-in state [:session :session/zone]))]]
      [:div {}
       [:p {:class "qs-field-label"} "사용자 선택 관측"]
       (cond
         (not (get-in state [:connection :connection/read-configured?]))
         [:p {:class "qs-meta-text"}
          "읽기 토큰을 연결하면 실제 완료 기록 중에서 동질적인 관측을 선택할 수 있습니다."]

         (= :loading (:observations/status observations))
         [:p {:class "qs-meta-text"} "기록된 관측을 불러오는 중…"]

         (= :error (:observations/status observations))
         [:div {}
          [:p {:class "qs-error-text" :role "alert"}
           (or (:message (:observations/error observations)) "관측을 불러오지 못했습니다.")]
          (ui/button {:class "qs-button qs-button-secondary"
                      :data-testid "candidate-observations-refresh"
                      :on {:click [:observations/refresh]}}
                     ["관측 다시 불러오기"])]

         (empty? candidates)
         [:p {:class "qs-meta-text"}
          "기록된 실행 관측이 없습니다. 계획한 예상 소요는 실제 소요 증거가 아닙니다."]

         :else
         [:div {}
          [:p {:class "qs-meta-text"}
           "같은 비교 조건으로 간주할 관측을 직접 선택합니다."]
          (into [:ul {:class "qs-observation-list"}]
                (map #(candidate-observation-row state %)) candidates)
          (candidate-estimate-summary projection)])]]]))

(defn- candidate-deferred-view [_state]
  (ui/card {:class "qs-candidate-card qs-candidate-deferred"
            :data-testid "candidate-card"}
           [[:div {:class "qs-candidate-head"}
             [:div {}
              [:p {:class "qs-eyebrow"} "실험 · 세션 후보"]
              [:h2 {:class "qs-section-title"} "오늘의 후보를 나중에 보기로 표시했습니다."]]
             (ui/badge {:class "qs-candidate-state is-unknown" :data-testid "candidate-status"}
                       "나중에 보기")]
            [:p {:class "qs-meta-text"}
             "세션 후보 표시만 바뀌었습니다. 저장된 계획·Task·기록은 자동으로 변경되지 않았습니다."]
            (ui/button {:class "qs-button qs-button-secondary"
                        :data-testid "candidate-reconsider"
                        :on {:click [:candidate/reconsider]}}
                       ["다시 보기"])]))

(defn- candidate-card [state]
  (let [candidate (get state :candidate)
        projection (candidate-api/project state)
        decision (get-in projection [:project/main :candidate/decision])
        knowledge (:project/knowledge projection)
        selected (:candidate/selected candidate)
        demo? (:candidate/demo? candidate)]
    (if (:candidate/deferred? candidate)
      (candidate-deferred-view state)
      (ui/card {:class "qs-candidate-card" :data-testid "candidate-card"}
               [[:div {:class "qs-candidate-head"}
                 [:div {}
                  [:p {:class "qs-eyebrow"} "실험 · 세션 후보"]
                  [:h2 {:class "qs-section-title" :data-testid "candidate-heading"}
                   "세션 조건으로 평가한 후보"]]
                 (ui/badge {:class (str "qs-candidate-state "
                                        (candidate-state-class decision knowledge))
                            :data-testid "candidate-status"}
                           (candidate-state-label decision knowledge))]
                [:p {:class "qs-meta-text"}
                 "세션 로컬 후보 조건에 대한 실험적 판단입니다. 계획을 채택하거나 일정·수행·적합성을 확정하지 않으며 저장하지 않습니다."]
                [:div {:class "qs-candidate-demo-bar"}
                 (ui/button {:class "qs-button qs-button-secondary"
                             :data-testid "candidate-load-demo"
                             :on {:click [:candidate/load-demo]}}
                            ["가상 예시로 보기"])
                 (when demo?
                   (ui/badge {:class "qs-candidate-demo-badge"
                              :data-testid "candidate-demo-badge"}
                             "가상 예시 · 실제 일정 아님"))]
                (when demo?
                  [:div {:class "qs-candidate-demo-controls"}
                   [:p {:class "qs-meta-text" :data-testid "candidate-demo-note"}
                    "19:00–21:00 예시입니다. 개인 일정처럼 섞지 않도록 이 예시에서는 선택·기록을 저장하지 않습니다. 초기화 후 실제 조건을 입력해 주세요."]
                   [:label {:class "qs-toggle qs-candidate-toggle" :for "qs-candidate-call-cancelled"}
                    [:input {:id "qs-candidate-call-cancelled" :type "checkbox"
                             :name "call-cancelled"
                             :checked (:candidate/call-cancelled? candidate)
                             :data-testid "candidate-call-cancelled"
                             :on {:change [:candidate/set :candidate/call-cancelled?
                                           :event/target.checked]}}]
                    [:span {:class "qs-toggle-label"} "통화 취소"]]])
                (when (= :error (:knowledge/status knowledge))
                  [:div {:class "qs-error-box" :role "alert"}
                   [:p {:class "qs-error-text"} (:knowledge/error knowledge)]
                   (ui/button {:class "qs-button qs-button-secondary"
                               :data-testid "candidate-knowledge-retry"
                               :on {:click [:knowledge/load]}}
                              ["지식 다시 불러오기"])])
                (candidate-form state)
                (candidate-window-summary projection)
                [:div {:class "qs-candidate-actions-grid"}
                 (candidate-action-view state projection :main)
                 (candidate-action-view state projection :precheck)]
                [:div {:class "qs-candidate-evidence-toggle"}
                 (ui/button {:class "qs-button qs-button-secondary"
                             :aria-expanded (str (boolean (:candidate/show-evidence? candidate)))
                             :data-testid "candidate-show-evidence"
                             :on {:click [:candidate/toggle-evidence]}}
                            [(if (:candidate/show-evidence? candidate)
                               "근거 숨기기"
                               "근거 보기")])
                 (ui/button {:class "qs-button qs-button-quiet"
                             :data-testid "candidate-defer"
                             :on {:click [:candidate/defer]}}
                            ["나중에 보기"])]
                (when (:candidate/show-evidence? candidate)
                  (candidate-evidence state projection))
                (when selected
                  [:p {:class "qs-meta-text" :data-testid "candidate-selection"}
                   (str "세션 선택: " (candidate-api/action-kind-label selected))])]))))

(defn- lab-view [state]
  [:main {:class "qs-main" :id "qs-main-content" :tabindex -1
          :data-testid "lab-view"}
   [:div {:class "qs-content qs-lab-content"}
    [:div {:class "qs-page-heading"}
     [:p {:class "qs-eyebrow"} "실험 기능"]
     [:h1 {:class "qs-page-title" :data-testid "lab-heading"} "Planning 실험 표면"]
     [:p {:class "qs-page-lede"}
      "가용 시간·예상 소요·후보 판단을 세션 안에서만 평가합니다. 기록된 채택·수행·적합성 판단이나 저장된 계획을 만들지 않으며, 실제 기록은 기존 Capture/Resume log props로 명시적으로 남깁니다."]]
    [:div {:class "qs-callout qs-callout-stack" :role "note" :data-testid "lab-boundary"}
     [:p {:class "qs-callout-text"}
      "이 화면은 실험적입니다. Today 기본 화면과 분리되어 있으며, 세션 후보 입력과 선택은 저장되지 않습니다. 후보를 기록해도 그것은 명시적 실행 기록이지 계획 채택이나 실제 수행의 자동 증거가 아닙니다."]]
    (candidate-card state)]])

(defn- lab-sidebar [_state]
  [:aside {:class "qs-sidebar" :aria-label "실험 기능 보조 정보"}
   [:div {:class "qs-sidebar-inner"}
    [:div {:class "qs-sidebar-heading"} "실험 기능"]
    [:p {:class "qs-sidebar-copy"}
     "Planning 후보·가용 구간·예상 소요는 세션 로컬 평가입니다. Today의 일상 타임라인과 분리합니다."]
    [:section {:class "qs-sidebar-section"}
     [:h2 {:class "qs-sidebar-section-title"} "경계"]
     [:p {:class "qs-meta-text"}
      "후보 선택·평가·defer는 이 세션의 표시일 뿐 저장된 계획·채택·수행 상태가 아닙니다."]
     [:p {:class "qs-meta-text"}
      "실제 기록과 Resume은 기존 Capture의 :planning/* log props를 통해서만 남습니다."]
     [:p {:class "qs-meta-text"}
      "가상 예시는 실제 일정이나 개인 기록과 섞이지 않습니다."]]
    [:section {:class "qs-sidebar-section"}
     [:h2 {:class "qs-sidebar-section-title"} "탐색"]
     (ui/button {:class "qs-button qs-button-secondary"
                 :on {:click [:ui/mode-changed :today]}}
                ["Today로 돌아가기"])]]])

(defn- today-view [state]
  (let [today (:today state)
        read? (get-in state [:connection :connection/read-configured?])
        status (:today/status today)
        data (:today/data today)
        projection (when data (today-projection data))
        today? (= (:today/day today) (get-in state [:session :session/today]))]
    [:main {:class "qs-main" :id "qs-main-content" :tabindex -1
            :data-testid "today-view"}
     [:div {:class "qs-content qs-today-content"}
      [:div {:class "qs-page-heading"}
       [:p {:class "qs-eyebrow"} (if today? "Today" "Timeline")]
       [:h1 {:class "qs-page-title" :data-testid "today-heading"}
        (day-label (:today/day today))]
       [:p {:class "qs-page-lede"}
        (str "조회 시간대: " (:today/zone today)
             " · 기록 당시의 :log/tz는 그대로 보존됩니다.")]]
      [:section {:class "qs-timeline-area" :data-testid "today-timeline"}
       [:div {:class "qs-section-heading"}
        [:h2 {:class "qs-section-title" :id "qs-timeline-heading"} "타임라인"]]
       (today-nav state)
       (cond
         (not read?) (today-read-needed)
         (= status :loading) (today-loading)
         (= status :error) (today-error-view state)
         (and (= status :loaded) data) (today-loaded-view projection)
         :else (today-idle state))]]]))

(defn- read-needed [label]
  [:div {:class "qs-callout qs-callout-stack" :role "status"
         :data-testid "mode-needs-read"}
   [:p {:class "qs-callout-text"}
    (str label "을 조회하려면 읽기 토큰을 연결해야 합니다.")]
   (ui/button {:class "qs-button qs-button-secondary"
               :on {:click [:ui/open-connection]}}
              ["연결 설정"])])

(declare calendar-selected-detail)

(defn- calendar-mode-day-button [state day]
  (let [calendar (:calendar state)
        selected? (= day (:calendar/day calendar))
        today? (= day (get-in state [:session :session/today]))
        [_ _ date] (date/parse-day day)]
    [:button {:type "button"
              :class (str "qs-calendar-day"
                          (when selected? " is-selected")
                          (when today? " is-today"))
              :aria-current (when selected? "date")
              :aria-label (day-label day)
              :title (day-label day)
              :data-testid (str "calendar-day-" day)
              :on {:click [:calendar/date-changed day]}}
     [:span {:class "qs-calendar-weekday"} (weekday-label (date/day-of-week day))]
     [:span {:class "qs-calendar-date"} date]]))

(defn- calendar-toolbar [state]
  (let [calendar (:calendar state)
        read? (get-in state [:connection :connection/read-configured?])
        loading? (= :loading (:calendar/status calendar))]
    [:div {:class "qs-today-toolbar qs-calendar-toolbar"}
     [:div {:class "qs-date-nav" :role "group" :aria-label "날짜 이동"}
      (ui/button {:class "qs-button qs-button-secondary qs-icon-button"
                  :aria-label (if (= :week (:calendar/view calendar)) "이전 주" "이전 날")
                  :data-testid "calendar-prev"
                  :on {:click [:calendar/prev]}}
                 ["‹"])
      [:label {:class "qs-visually-hidden" :for "qs-calendar-day-input"} "날짜"]
      [:input {:id "qs-calendar-day-input" :class "qs-date-input" :type "date" :name "day"
               :value (:calendar/day calendar)
               :data-testid "calendar-day-input"
               :on {:change [:calendar/date-changed :event/target.value]}}]
      (ui/button {:class "qs-button qs-button-secondary qs-icon-button"
                  :aria-label (if (= :week (:calendar/view calendar)) "다음 주" "다음 날")
                  :data-testid "calendar-next"
                  :on {:click [:calendar/next]}}
                 ["›"])]
     [:div {:class "qs-today-filters"}
      (ui/button {:class (str "qs-button " (if (= :day (:calendar/view calendar))
                                             "qs-button-primary" "qs-button-secondary"))
                  :aria-pressed (str (= :day (:calendar/view calendar)))
                  :data-testid "calendar-mode-day"
                  :on {:click [:calendar/view-changed :day]}}
                 ["Day"])
      (ui/button {:class (str "qs-button " (if (= :week (:calendar/view calendar))
                                             "qs-button-primary" "qs-button-secondary"))
                  :aria-pressed (str (= :week (:calendar/view calendar)))
                  :data-testid "calendar-mode-week"
                  :on {:click [:calendar/view-changed :week]}}
                 ["Week"])
      (ui/button {:class "qs-button qs-button-secondary"
                  :data-testid "calendar-today"
                  :on {:click [:calendar/go-today]}}
                 ["오늘"])
      (ui/button {:class "qs-button qs-button-secondary"
                  :disabled (or (not read?) loading?)
                  :data-testid "calendar-reload"
                  :on {:click [:calendar/reload]}}
                 ["새로고침"])]]))

(defn- calendar-record-section [state title items testid day facet & [note]]
  (when (seq items)
    (let [calendar (:calendar state)]
      [:section {:class "qs-timeline-section" :data-testid testid}
       [:div {:class "qs-section-heading"}
        [:h2 {:class "qs-section-title"} title]
        (ui/badge {:class "qs-count-badge"} (str (count items)))]
       (when note
         [:p {:class "qs-meta-text"} note])
       (into [:ol {:class "qs-timeline"}]
             (mapcat (fn [entry]
                       (cond-> [(calendar-record calendar entry day facet)]
                         (calendar-record-selected? calendar entry day facet)
                         (conj [:li {:class "qs-calendar-detail-item"
                                     :data-testid "calendar-detail-item"}
                                (calendar-selected-detail state)])))
                     items))])))

(defn- calendar-data-entries [data]
  (when data
    (let [projection (today-projection data)]
      (concat (:entries projection) (:checkpoints projection) (:retroactive projection)))))

(defn- calendar-day-data [calendar day]
  (if (= :week (:calendar/view calendar))
    (some (fn [week-day]
            (when (= day (:calendar/day week-day))
              (:calendar/data week-day)))
          (:calendar/week calendar))
    (when (= day (:calendar/day calendar))
      (:calendar/data calendar))))

(defn- calendar-selected-entry [calendar]
  (if-let [selection-key (:calendar/selected-key calendar)]
    (let [data (calendar-day-data calendar (:calendar/day selection-key))
          projection (when data (today-projection data))]
      (some #(when (= (:calendar/log-id selection-key) (:log/id %)) %)
            (get projection (:calendar/facet selection-key))))
    (some (fn [entry]
            (when (= (:log/id entry) (:calendar/selected-id calendar))
              entry))
          (concat (mapcat calendar-data-entries
                          (keep :calendar/data (:calendar/week calendar)))
                  (calendar-data-entries (:calendar/data calendar))))))

(defn- mention-label [mention-key]
  (let [[scheme value] (str/split mention-key #":" 2)]
    (if (= "handle" scheme)
      (str "@" value)
      value)))

(defn- calendar-selected-detail [state]
  (let [calendar (:calendar state)
        entry (calendar-selected-entry calendar)]
    (when entry
      (let [mentions (sort (entity/extract-mentions (:log/body entry)))
            detail-time (:local-time entry)
            source-day (:log/day entry)
            loaded-day (:recorded-day entry)]
        (ui/card {:class "qs-calendar-detail" :data-testid "calendar-detail"}
                 [[:div {:class "qs-section-heading"}
                   [:h2 {:class "qs-section-title"} "선택한 기록"]
                   (ui/button {:class "qs-button qs-button-quiet"
                               :data-testid "calendar-detail-close"
                               :on {:click [:calendar/close-detail]}}
                              ["닫기"])]
                  [:p {:class "qs-timeline-body"} (:log/body entry)]
                  [:p {:class "qs-meta-text"}
                   (str "시간 " (if (= :day detail-time) "날짜만" detail-time)
                        " · 기록일 " source-day
                        (when loaded-day (str " · 적재일 " loaded-day))
                        " · 원본 시간대 " (:log/tz entry))]
                  [:p {:class "qs-meta-text"}
                   (str "출처 log " (:log/id entry))]
                  (when (seq mentions)
                    [:section {:class "qs-calendar-ments"}
                     [:h3 {:class "qs-field-label"} "본문의 앵커 지칭 (현재 해석)"]
                     (into [:div {:class "qs-capture-actions"}]
                           (map (fn [mention-key]
                                  (ui/button {:class "qs-button qs-button-secondary"
                                              :data-testid "calendar-anchor-link"
                                              :data-mention mention-key
                                              :on {:click [:calendar/open-mention mention-key]}}
                                             [(str (mention-label mention-key) " 현재 지칭으로 열기")]))
                                mentions))])
                  (when (seq mentions)
                    [:p {:class "qs-meta-text" :data-testid "calendar-mention-current-note"}
                     "이 동작은 현재 지칭 해석으로 앵커를 찾습니다. 기록 당시의 대상·소유 관계를 확정하지 않습니다."])
                  (when (empty? mentions)
                    [:p {:class "qs-meta-text"}
                     "본문에 앵커 지칭이 없습니다. Effort에서 직접 검색할 수 있습니다."])
                  [:p {:class "qs-meta-text"}
                   "선택과 이 기록은 Effort에서 다시 돌아올 때 이 날짜의 같은 기록으로 복원합니다."]])))))

(defn- calendar-empty []
  [:div {:class "qs-empty-state" :data-testid "calendar-empty"}
   [:p {:class "qs-empty-title"} "이 날의 기록이 없습니다."]
   [:p {:class "qs-meta-text"}
    "기록이 없다는 사실은 가용 시간이나 미수행을 뜻하지 않습니다."]
   (ui/button {:class "qs-button qs-button-primary"
               :on {:click [:ui/mode-changed :capture]}}
              ["기록하기"])])

(defn- calendar-day-content [state]
  (let [calendar (:calendar state)
        data (:calendar/data calendar)
        projection (when data (today-projection data))]
    (if (and data
             (or (seq (:focus projection))
                 (seq (:entries projection))
                 (seq (:checkpoints projection))
                 (seq (:retroactive projection))))
      (into [:div {:class "qs-calendar-day" :data-testid "calendar-day"}]
            (remove nil?
                    [(when-not (str/blank? (or (:focus projection) ""))
                       (ui/card {:class "qs-focus-card"}
                                [[:h2 {:class "qs-section-title"} "이 날의 초점"]
                                 [:p {:class "qs-focus-text"} (:focus projection)]]))
                     (calendar-record-section state "기록" (:entries projection)
                                              "calendar-entries" (:calendar/day calendar) :entries)
                     (calendar-record-section state "체크포인트" (:checkpoints projection)
                                              "calendar-checkpoints" (:calendar/day calendar) :checkpoints)
                     (calendar-record-section state "소급 기록" (:retroactive projection)
                                              "calendar-retroactive" (:calendar/day calendar) :retroactive
                                              "다른 날짜에 발생했지만 이 날짜에 적재된 기록입니다.")]))
      (calendar-empty))))

(defn- calendar-week-day-card [state week-day]
  (let [day (:calendar/day week-day)
        data (:calendar/data week-day)
        projection (when data (today-projection data))
        entry-count (if projection
                      (+ (count (:entries projection))
                         (count (:checkpoints projection))
                         (count (:retroactive projection)))
                      0)]
    [:section {:class "qs-week-day" :data-testid "calendar-week-day"
               :data-day day}
     [:div {:class "qs-week-day-head"}
      [:h3 {:class "qs-week-day-title"} (day-label day)]
      (ui/badge {:class "qs-count-badge"} (str entry-count))]
     (cond
       (= :error (:calendar/status week-day))
       [:div {:class "qs-error-box" :role "alert" :data-testid "calendar-week-day-error"}
        [:p {:class "qs-error-text"}
         (or (:message (:calendar/error week-day)) "이 날짜를 불러오지 못했습니다.")]]

       (zero? entry-count)
       [:p {:class "qs-meta-text"} "기록 없음"]

       :else
       (into [:div {:class "qs-week-day-body"}]
             (remove nil?
                     [(when (seq (:entries projection))
                        (calendar-record-section state "기록" (:entries projection)
                                                 "week-entries" day :entries))
                      (when (seq (:checkpoints projection))
                        (calendar-record-section state "체크포인트" (:checkpoints projection)
                                                 "week-checkpoints" day :checkpoints))
                      (when (seq (:retroactive projection))
                        (calendar-record-section state "소급" (:retroactive projection)
                                                 "week-retroactive" day :retroactive))])))
     (ui/button {:class "qs-button qs-button-quiet"
                 :data-testid "calendar-week-open-day"
                 :on {:click [:calendar/open-day day]}}
                ["이 날 크게 보기"])]))

(defn- calendar-week-content [state]
  (let [calendar (:calendar state)]
    [:div {:class "qs-calendar-week-content" :data-testid "calendar-week"}
     (when (:calendar/error calendar)
       [:div {:class "qs-error-box" :role "alert" :data-testid "calendar-week-error"}
        [:p {:class "qs-error-text"} (:message (:calendar/error calendar))]
        (ui/button {:class "qs-button qs-button-secondary"
                    :data-testid "calendar-week-retry"
                    :on {:click [:calendar/reload]}}
                   ["다시 시도"])])
     (into [:div {:class "qs-week-grid"}]
           (map #(calendar-week-day-card state %) (:calendar/week calendar)))]))

(defn- calendar-view [state]
  (let [calendar (:calendar state)
        read? (get-in state [:connection :connection/read-configured?])
        status (:calendar/status calendar)]
    [:main {:class "qs-main" :id "qs-main-content" :tabindex -1
            :data-testid "calendar-view"}
     [:div {:class "qs-content qs-calendar-content"}
      [:div {:class "qs-page-heading"}
       [:p {:class "qs-eyebrow"} "Calendar"]
       [:h1 {:class "qs-page-title" :data-testid "calendar-heading"} "날짜와 기록"]
       [:p {:class "qs-page-lede"}
        "발생일·적재일·소급·체크포인트를 구분해 봅니다. 기록이 없다는 사실을 가용 시간으로 해석하지 않습니다."]]
      (calendar-toolbar state)
      (cond
        (not read?) (read-needed "Calendar")
        (= status :loading) (today-loading)
        (= status :error)
        [:div {:class "qs-error-box" :role "alert" :data-testid "calendar-error"}
         [:p {:class "qs-status-line"} "달력을 불러오지 못했습니다."]
         [:p {:class "qs-error-text"} (:message (:calendar/error calendar))]
         [:div {:class "qs-capture-actions"}
          (ui/button {:class "qs-button qs-button-secondary"
                      :data-testid "calendar-retry"
                      :on {:click [:calendar/reload]}}
                     ["다시 시도"])
          (when (= :auth (:kind (:calendar/error calendar)))
            (ui/button {:class "qs-button qs-button-secondary"
                        :on {:click [:ui/open-connection]}}
                       ["연결 설정"]))]]
        (= :week (:calendar/view calendar)) (calendar-week-content state)
        :else (calendar-day-content state))]]))

(defn- calendar-sidebar [state]
  (let [calendar (:calendar state)
        connection (:connection state)
        week (date/week-dates (:calendar/day calendar))]
    [:aside {:class "qs-sidebar" :aria-label "Calendar 보조 정보"}
     [:div {:class "qs-sidebar-inner"}
      [:div {:class "qs-sidebar-heading"} "Calendar"]
      [:p {:class "qs-sidebar-copy"}
       "주간은 현지 날짜의 월요일부터 일요일까지입니다. 소급 기록은 발생일과 적재일을 모두 보여줍니다."]
      [:section {:class "qs-sidebar-section" :aria-labelledby "qs-calendar-side-week"}
       [:h2 {:id "qs-calendar-side-week" :class "qs-sidebar-section-title"} "선택한 주"]
       (into [:div {:class "qs-calendar-week"}]
             (map #(calendar-mode-day-button state %) week))]
      [:section {:class "qs-sidebar-section"}
       [:h2 {:class "qs-sidebar-section-title"} "조회 조건"]
       [:p {:class "qs-meta-text"} (day-label (:calendar/day calendar))]
       [:p {:class "qs-meta-text"}
        (str "시간대: " (:calendar/zone calendar) " · 원본 :log/tz는 유지됩니다.")]
       [:p {:class "qs-meta-text"}
        (str "보기: " (if (= :week (:calendar/view calendar)) "Week" "Day")
             " · 주간 경계는 현지 날짜 기준입니다.")]
       (ui/button {:class "qs-button qs-button-secondary"
                   :data-testid "sidebar-calendar-today"
                   :on {:click [:calendar/go-today]}}
                  ["오늘로 이동"])]
      [:section {:class "qs-sidebar-section" :aria-labelledby "qs-calendar-side-connection"}
       [:h2 {:id "qs-calendar-side-connection" :class "qs-sidebar-section-title"} "연결"]
       [:p {:class "qs-meta-text"} (token-summary connection)]
       (ui/button {:class "qs-button qs-button-secondary"
                   :on {:click [:ui/open-connection]}}
                  ["연결 설정"])]]]))

(defn- effort-status-label [status]
  (case status
    :active "활성"
    :merged "병합됨"
    :archived "보관됨"
    (name (or status :unknown))))

(defn- effort-anchor-sign [desigs]
  (let [active (remove :desig/retired-at desigs)
        pick (fn [scheme]
               (some (fn [desig] (when (= scheme (:desig/scheme desig)) desig))
                     (sort-by (complement :desig/primary?) active)))]
    (or (some-> (pick :handle) :desig/norm (->> (str "@")))
        (some-> (pick :code) :desig/norm)
        (some-> (pick :label) :desig/value))))

(defn- effort-anchor-list-item [state anchor]
  (let [effort (:effort state)
        selected? (= (:anchor/id anchor) (:effort/selected-id effort))
        detail (when (and selected? (= :loaded (:effort/detail-status effort)))
                 (:effort/detail effort))
        sign (when detail (effort-anchor-sign (:desigs detail)))
        merged-into (:anchor/merged-into anchor)]
    [:li {:class "qs-anchor-item"}
     [:div {:class "qs-anchor-item-head"}
      [:button {:type "button"
                :class (str "qs-anchor-select" (when selected? " is-selected"))
                :aria-pressed (str selected?)
                :data-testid "effort-anchor"
                :data-anchor-id (str (:anchor/id anchor))
                :on {:click [:effort/select (:anchor/id anchor)]}}
       [:span {:class "qs-anchor-id" :title (str (:anchor/id anchor))}
        (or sign (short-id (:anchor/id anchor)))]
       (ui/badge {:class "qs-anchor-status"} (effort-status-label (:anchor/status anchor)))]]
     (when (seq (:anchor/tags anchor))
       (tag-nodes (:anchor/tags anchor)))
     (when merged-into
       [:p {:class "qs-meta-text"}
        (str "병합 대상: " (short-id merged-into))])]))

(defn- effort-anchor-list [state]
  (let [effort (:effort state)
        read? (get-in state [:connection :connection/read-configured?])
        status (:effort/anchors-status effort)]
    (ui/card {:class "qs-anchor-list-card" :data-testid "effort-anchor-list"}
             [[:div {:class "qs-section-heading"}
               [:h2 {:class "qs-section-title"} "앵커"]
               (ui/badge {:class "qs-count-badge"} (str (count (:effort/anchors effort))))]
              [:p {:class "qs-meta-text"}
               "앵커를 모두 프로젝트로 분류하지 않습니다. 상태·태그·병합 출처를 그대로 표시합니다."]
              [:p {:class "qs-meta-text" :data-testid "effort-anchor-list-note"}
               "목록 응답에는 지칭이 포함되지 않아 선택하지 않은 앵커는 UUID로 표시합니다. 기존 핸들·코드·라벨은 위 검색이나 선택한 앵커 상세에서 확인할 수 있습니다."]
              (cond
                (not read?) [:p {:class "qs-meta-text"} "읽기 토큰을 연결하면 앵커 목록을 불러옵니다."]
                (= status :loading) [:p {:class "qs-meta-text"} "앵커 목록을 불러오는 중…"]
                (= status :error)
                [:div {:class "qs-error-box" :role "alert"}
                 [:p {:class "qs-error-text"} (:message (:effort/anchors-error effort))]
                 (ui/button {:class "qs-button qs-button-secondary"
                             :on {:click [:effort/reload-anchors]}}
                            ["다시 시도"])]
                (empty? (:effort/anchors effort)) [:p {:class "qs-meta-text"} "앵커가 없습니다."]
                :else (into [:ul {:class "qs-anchor-list"}]
                            (map #(effort-anchor-list-item state %) (:effort/anchors effort))))])))

(defn- effort-query-status-view [state]
  (let [effort (:effort state)
        status (:effort/query-status effort)
        result (:effort/query-result effort)
        candidates (:effort/candidates effort)]
    (cond
      (= status :loading) [:p {:class "qs-meta-text" :data-testid "effort-query-loading"} "지칭을 확인하는 중…"]

      (= status :ambiguous)
      [:div {:class "qs-error-box" :role "status" :data-testid "effort-ambiguous"}
       [:p {:class "qs-status-line"} "같은 지칭이 여러 앵커에 있습니다."]
       (into [:ul {:class "qs-candidate-list"}]
             (map (fn [candidate]
                    [:li {:class "qs-candidate-item"}
                     [:p {:class "qs-meta-text"}
                      (str (name (:desig/scheme candidate)) " " (:desig/value candidate)
                           " → " (short-id (:desig/target candidate)))]
                     (ui/button {:class "qs-button qs-button-secondary"
                                 :data-testid "effort-candidate"
                                 :on {:click [:effort/select-candidate candidate]}}
                                ["이 앵커 선택"])])
                  candidates))]

      (= status :not-found)
      [:p {:class "qs-error-text" :role "status" :data-testid "effort-not-found"}
       "이 지칭을 가진 앵커를 찾지 못했습니다."]

      (= status :error)
      [:div {:class "qs-error-box" :role "alert" :data-testid "effort-query-error"}
       [:p {:class "qs-error-text"} (:message (:effort/query-error effort))]
       (ui/button {:class "qs-button qs-button-secondary"
                   :on {:click [:effort/search]}}
                  ["다시 찾기"])]

      (= status :resolved)
      [:p {:class "qs-meta-text" :data-testid "effort-resolve-note"}
       "현재 지칭을 활성 앵커로 확인했습니다. 과거 기록의 대상·소유 관계를 확정한 것은 아닙니다."]

      (= status :redirected)
      [:p {:class "qs-meta-text" :data-testid "effort-resolve-note"}
       (str "현재 지칭 해석 출처: " (name (:via result))
            (when (seq (:redirect-chain result))
              (str " · " (clojure.string/join " → " (map short-id (:redirect-chain result)))))
            " · 과거 기록의 대상·소유 관계를 확정한 것은 아닙니다.")]

      :else nil)))

(defn- effort-refs-section [effort selected?]
  (let [refs (:effort/refs effort)
        logs (:logs refs)]
    [:section {:class "qs-effort-section" :data-testid "effort-refs"}
     [:div {:class "qs-section-heading"}
      [:h2 {:class "qs-section-title"} "관련 기록"]
      (ui/badge {:class "qs-count-badge"} (str (or (:count refs) 0)))]
     [:p {:class "qs-meta-text"}
      "조회 범위: 현재 읽기 자격으로 /q/refs의 최대 200건을 봅니다. 이 목록은 현재 지칭 해석으로 연결된 기록이며 기록 당시의 대상·소유 관계를 확정하지 않습니다."]
     (cond
       (= :loading (:effort/refs-status effort))
       [:p {:class "qs-meta-text"} "관련 기록을 불러오는 중…"]

       (= :error (:effort/refs-status effort))
       [:div {:class "qs-error-box" :role "alert"}
        [:p {:class "qs-error-text"} (:message (:effort/refs-error effort))]
        (ui/button {:class "qs-button qs-button-secondary"
                    :on {:click [:effort/select selected?]}}
                   ["다시 시도"])]

       (empty? logs)
       [:p {:class "qs-meta-text"} "이 앵커를 언급한 기록이 없습니다."]

       :else
       (into [:ul {:class "qs-effort-refs"}]
             (map (fn [entry]
                    [:li {:class "qs-effort-ref-item"
                          :data-testid "effort-ref"
                          :data-log-id (str (:log/id entry))}
                     [:p {:class "qs-timeline-body"} (:log/body entry)]
                     [:p {:class "qs-meta-text"}
                      (str (:log/day entry) " · " (:log/tz entry)
                           " · 원본 log " (:log/id entry))]
                     (ui/button {:class "qs-button qs-button-secondary"
                                 :data-testid "effort-open-log"
                                 :on {:click [:effort/open-log (:log/day entry) (:log/id entry)
                                              (if (= :checkpoint (:log/kind entry))
                                                :checkpoints :entries)]}}
                                ["Calendar에서 보기"])])
                  logs)))]))

(defn- effort-selected-detail [state]
  (let [effort (:effort state)
        anchor (:anchor (:effort/detail effort))
        detail (:effort/detail effort)
        selected? (:effort/selected-id effort)
        return (:calendar/return (:calendar state))
        query-result (:effort/query-result effort)]
    (cond
      (nil? selected?) nil

      (= :loading (:effort/detail-status effort))
      [:p {:class "qs-meta-text"} "앵커를 불러오는 중…"]

      (= :error (:effort/detail-status effort))
      [:div {:class "qs-error-box" :role "alert" :data-testid "effort-detail-error"}
       [:p {:class "qs-error-text"} (:message (:effort/detail-error effort))]
       (ui/button {:class "qs-button qs-button-secondary"
                   :on {:click [:effort/select selected?]}}
                  ["다시 시도"])]

      anchor
      (ui/card {:class "qs-effort-detail" :data-testid "effort-detail"}
               (remove nil?
                       [[:div {:class "qs-section-heading"}
                         [:h2 {:class "qs-section-title"} (short-id (:anchor/id anchor))]
                         (ui/badge {:class "qs-anchor-status"} (effort-status-label (:anchor/status anchor)))]
                        [:p {:class "qs-meta-text"}
                         (str "앵커 " (:anchor/id anchor)
                              (when (seq (:anchor/tags anchor))
                                (str " · 태그 " (str/join ", " (map name (:anchor/tags anchor))))))]
                        (when-let [sign (effort-anchor-sign (:desigs detail))]
                          [:p {:class "qs-focus-text"} sign])
                        (when (:anchor/merged-into anchor)
                          [:p {:class "qs-meta-text"}
                           (str "병합 대상 " (:anchor/merged-into anchor) "에서 온 기록입니다.")])
                        [:section {:class "qs-effort-section"}
                         [:h3 {:class "qs-field-label"} "지칭"]
                         (into [:ul {:class "qs-desig-list"}]
                               (map (fn [desig]
                                      [:li {:class "qs-desig-item"}
                                       (str (name (:desig/scheme desig)) " "
                                            (:desig/value desig))
                                       (when (:desig/primary? desig) " · 대표")
                                       (when (:desig/retired-at desig) " · 퇴역")])
                                    (:desigs detail)))]
                        (when (seq (:absorbed-desigs detail))
                          [:section {:class "qs-effort-section"}
                           [:h3 {:class "qs-field-label"} "병합 이전 출처 지칭"]
                           (into [:ul {:class "qs-desig-list"}]
                                 (map (fn [desig]
                                        [:li {:class "qs-desig-item"}
                                         (str (name (:desig/scheme desig)) " "
                                              (:desig/value desig) " → "
                                              (short-id (:desig/target desig)))])
                                      (:absorbed-desigs detail)))])
                        (when (:via query-result)
                          [:p {:class "qs-meta-text"}
                           (str "해석 출처: " (name (:via query-result))
                                (when (seq (:redirect-chain query-result))
                                  (str " · "
                                       (str/join " → "
                                                 (map short-id (:redirect-chain query-result))))))])
                        (effort-refs-section effort selected?)
                        (when return
                          [:div {:class "qs-capture-actions"}
                           (ui/button {:class "qs-button qs-button-secondary"
                                       :data-testid "effort-return-calendar"
                                       :on {:click [:effort/return-calendar]}}
                                      ["원래 날짜로 돌아가기"])])])))))

(defn- effort-search-form [state]
  (let [effort (:effort state)]
    [:form {:class "qs-form qs-effort-search"
            :novalidate true
            :on {:submit [:effort/search]}}
     [:label {:class "qs-field-label" :for "qs-effort-query"} "앵커 지칭 찾기"]
     [:div {:class "qs-effort-search-row"}
      [:input {:id "qs-effort-query" :class "qs-input" :type "text"
               :name "query" :value (:effort/query effort)
               :placeholder "@handle 또는 CODE"
               :data-testid "effort-query"
               :on {:input [:effort/query-changed :event/target.value]}}]
      (ui/button {:class "qs-button qs-button-primary"
                  :type "submit"
                  :data-testid "effort-search"}
                 ["찾기"])]
     [:p {:class "qs-field-hint"}
      "모호한 이름은 저장하지 않고 후보를 골라 선택합니다. 병합·퇴역은 해석 출처로 표시합니다."]]))

(defn- effort-view [state]
  (let [read? (get-in state [:connection :connection/read-configured?])
        desktop? (= :desktop (get-in state [:ui :ui/viewport]))]
    [:main {:class "qs-main" :id "qs-main-content" :tabindex -1
            :data-testid "effort-view"}
     [:div {:class "qs-content qs-effort-content"}
      [:div {:class "qs-page-heading"}
       [:p {:class "qs-eyebrow"} "Effort"]
       [:h1 {:class "qs-page-title" :data-testid "effort-heading"} "앵커를 중심으로 보기"]
       [:p {:class "qs-page-lede"}
        "선택한 앵커의 지칭·출처·관련 기록을 봅니다. 모든 앵커를 프로젝트로 분류하지 않습니다."]]
      (cond
        (not read?) (read-needed "Effort")
        :else
        (into [:div {:class "qs-effort-stack"}]
              (remove nil?
                      [(effort-search-form state)
                       (effort-query-status-view state)
                       (when-not desktop? (effort-anchor-list state))
                       (effort-selected-detail state)])))]]))

(defn- effort-sidebar [state]
  (let [connection (:connection state)]
    [:aside {:class "qs-sidebar" :aria-label "Effort 보조 정보"}
     [:div {:class "qs-sidebar-inner"}
      [:div {:class "qs-sidebar-heading"} "Effort"]
      [:p {:class "qs-sidebar-copy"}
       "선택한 앵커의 관측 범위를 보여줍니다. 앵커·프로젝트를 새로 분류하거나 병합·보관하지 않습니다."]
      (effort-anchor-list state)
      [:section {:class "qs-sidebar-section"}
       [:h2 {:class "qs-sidebar-section-title"} "조회 범위"]
       [:p {:class "qs-meta-text"}
        "앵커 목록·상세와 /q/refs 관련 기록을 현재 읽기 자격으로 조회합니다."]
       [:p {:class "qs-meta-text"}
        "병합·퇴역은 원래 지칭과 출처를 유지해 표시합니다."]]
      [:section {:class "qs-sidebar-section"}
       [:h2 {:class "qs-sidebar-section-title"} "연결"]
       [:p {:class "qs-meta-text"} (token-summary connection)]
       (ui/button {:class "qs-button qs-button-secondary"
                   :on {:click [:ui/open-connection]}}
                  ["연결 설정"])]]]))

(defn- horizon-lens-label [lens]
  (case lens
    :work "작업"
    :review "검토"
    :all "전체"
    (name (or lens :work))))

(defn- horizon-summary-view [horizon]
  (when-let [summary (:summary horizon)]
    [:div {:class "qs-horizon-summary" :data-testid "horizon-summary"}
     [:p {:class "qs-meta-text"}
      (str "전체 " (:total summary) " · 보임 " (:visible summary)
           " · 집중 WIP " (:focus-wip summary)
           (when-let [maximum (:wip-max summary)] (str "/" maximum))
           " · 플래그 " (:flagged-count summary))]
     (into [:p {:class "qs-meta-text"}]
           (map (fn [[tier tier-count]]
                  [:span {:class "qs-horizon-count"}
                   (str (name tier) " " tier-count " ")])
                (:counts-by-tier summary)))]))

(defn- format-due-days [days]
  (let [centis (#?(:clj math/round :cljs js/Math.round) (* 100.0 days))]
    (str (/ centis 100.0))))

(defn- horizon-empty [kind]
  [:p {:class "qs-meta-text" :data-testid (str "horizon-" kind "-empty")}
   (if (= kind "items") "이 시야에 표시할 항목이 없습니다." "도래한 작업이 없습니다.")])

(defn- horizon-item-row [_state item]
  (let [item-id (:entity/id item)]
    [:li {:class "qs-horizon-item" :data-testid "horizon-item"
          :data-entity-id (str item-id)}
     [:div {:class "qs-horizon-item-head"}
      [:p {:class "qs-horizon-sign"}
       (or (:facts/display-sign item) (short-id item-id))]
      (ui/badge {:class "qs-horizon-tier"} (str (:tier item)))]
     [:p {:class "qs-meta-text"}
      (str "상태 " (name (:ttt/state item))
           (when (:ttt/rule item) (str " · 규칙 " (name (:ttt/rule item))))
           " · 순위 " (:rank item))]
     (when (seq (:flags item))
       (into [:p {:class "qs-meta-text"}]
             (map (fn [flag] [:span {:class "qs-flag"} (str (name flag) " ")]))
             (:flags item)))
     [:p {:class "qs-meta-text"}
      (str "idle " (:idle-days item) "일 · age " (:age-days item) "일"
           (when-let [due (:due-in-days item)]
             (str " · 마감 " (format-due-days due) "일")))]
     (ui/button {:class "qs-button qs-button-secondary"
                 :data-testid "horizon-open-anchor"
                 :on {:click [:horizon/open-anchor item-id]}}
                ["Effort에서 열기"])]))

(defn- horizon-items-view [state]
  (let [horizon (:horizon state)
        status (:horizon/status horizon)
        data (:horizon/data horizon)]
    (cond
      (not (get-in state [:connection :connection/read-configured?]))
      [:p {:class "qs-meta-text"} "읽기 토큰을 연결하면 시야를 불러옵니다."]

      (= status :loading) (today-loading)

      (= status :error)
      [:div {:class "qs-error-box" :role "alert" :data-testid "horizon-error"}
       [:p {:class "qs-error-text"} (:message (:horizon/error horizon))]
       (ui/button {:class "qs-button qs-button-secondary"
                   :data-testid "horizon-retry"
                   :on {:click [:horizon/retry]}}
                  ["다시 시도"])]

      (and (= status :loaded) data)
      (into [:div {:class "qs-horizon-items"}]
            (remove nil?
                    [(horizon-summary-view data)
                     (if (empty? (:items data))
                       (horizon-empty "items")
                       (into [:ul {:class "qs-horizon-list" :data-testid "horizon-items"}]
                             (map #(horizon-item-row state %) (:items data))))]))

      :else (today-loading))))

(defn- horizon-queue-list [queue zone]
  (if (empty? (:items queue))
    (horizon-empty "queue")
    (into [:ul {:class "qs-horizon-list"}]
          (map (fn [record]
                 [:li {:class "qs-horizon-item" :data-testid "horizon-queue-item"
                       :data-entity-id (str (:ttt/target record))}
                  [:p {:class "qs-horizon-sign"} (short-id (:ttt/target record))]
                  [:p {:class "qs-meta-text"}
                   (str "상태 " (name (:ttt/state record))
                        " · 규칙 " (name (:ttt/rule record))
                        (when (:ttt/due-at record)
                          (str " · 마감 " (log/instant->day (:ttt/due-at record) zone))))]
                  (ui/button {:class "qs-button qs-button-secondary"
                              :on {:click [:horizon/open-anchor (:ttt/target record)]}}
                             ["Effort에서 열기"])])
               (:items queue)))))

(defn- horizon-queue-view [state]
  (let [horizon (:horizon state)
        read? (get-in state [:connection :connection/read-configured?])]
    (cond
      (not read?) nil

      (= :loading (:horizon/queue-status horizon))
      [:p {:class "qs-meta-text" :data-testid "horizon-queue-loading"} "도래한 작업을 불러오는 중…"]

      (= :error (:horizon/queue-status horizon))
      [:div {:class "qs-error-box" :role "alert" :data-testid "horizon-queue-error"}
       [:p {:class "qs-error-text"} (:message (:horizon/queue-error horizon))]
       (ui/button {:class "qs-button qs-button-secondary"
                   :on {:click [:horizon/retry]}}
                  ["다시 시도"])]

      (:horizon/queue horizon)
      (let [queue (:horizon/queue horizon)]
        [:section {:class "qs-horizon-queue" :data-testid "horizon-queue"}
         [:div {:class "qs-section-heading"}
          [:h2 {:class "qs-section-title"} "임박한 TTT"]
          (ui/badge {:class "qs-count-badge"} (str (:count queue)))]
         [:p {:class "qs-meta-text"}
          "읽기 전용입니다. 도래·전이·마감 조정 명령은 웹에 노출하지 않습니다."]
         (horizon-queue-list queue (get-in state [:session :session/display-zone]))])

      :else nil)))

(defn- horizon-view [state]
  (let [horizon (:horizon state)
        lens (:horizon/lens horizon)
        data (:horizon/data horizon)]
    [:main {:class "qs-main" :id "qs-main-content" :tabindex -1
            :data-testid "horizon-view"}
     [:div {:class "qs-content qs-horizon-content"}
      [:div {:class "qs-page-heading"}
       [:p {:class "qs-eyebrow"} "Horizon"]
       [:h1 {:class "qs-page-title" :data-testid "horizon-heading"} "지금의 시야"]
       [:p {:class "qs-page-lede"}
        "서버가 투영한 tier·rank·state·flags를 읽기 전용으로 봅니다. 여기서 상태를 바꾸지 않습니다."]]
      [:div {:class "qs-horizon-lenses" :role "group" :aria-label "시야 렌즈"}
       (into [:div {:class "qs-segmented"}]
             (map (fn [option]
                    (ui/button {:class (str "qs-button "
                                            (if (= option lens) "qs-button-primary" "qs-button-secondary"))
                                :aria-pressed (str (= option lens))
                                :data-testid (str "horizon-lens-" (name option))
                                :on {:click [:horizon/lens-changed option]}}
                               [(horizon-lens-label option)]))
                  [:work :review :all]))]
      (when-not (get-in state [:connection :connection/read-configured?])
        (read-needed "Horizon"))
      (when (get-in state [:connection :connection/read-configured?])
        (when data
          [:p {:class "qs-meta-text" :data-testid "horizon-as-of"}
           (str "기준 시각: " (:as-of data)
                " · 렌즈: " (horizon-lens-label lens)
                (when (:lens data) (str " · " (:lens/desc (:lens data)))))])
        (horizon-items-view state))
      (when (get-in state [:connection :connection/read-configured?])
        (horizon-queue-view state))
      (when (get-in state [:connection :connection/read-configured?])
        [:p {:class "qs-meta-text" :data-testid "horizon-readonly"}
         "읽기 전용입니다. admin 명령·TTT 변경·외부 캘린더 연동은 웹에 없습니다."])]]))

(defn- horizon-sidebar [state]
  (let [horizon (:horizon state)
        connection (:connection state)]
    [:aside {:class "qs-sidebar" :aria-label "Horizon 보조 정보"}
     [:div {:class "qs-sidebar-inner"}
      [:div {:class "qs-sidebar-heading"} "Horizon"]
      [:p {:class "qs-sidebar-copy"}
       "Horizon은 서버의 읽기 투영입니다. 고객의 작업을 프로젝트로 재분류하거나 상태를 바꾸지 않습니다."]
      [:section {:class "qs-sidebar-section"}
       [:h2 {:class "qs-sidebar-section-title"} "현재 시야"]
       [:p {:class "qs-meta-text"} (horizon-lens-label (:horizon/lens horizon))]
       (when (:horizon/data horizon)
         [:p {:class "qs-meta-text"}
          (str "항목 " (count (:items (:horizon/data horizon))) "건")])
       (ui/button {:class "qs-button qs-button-secondary"
                   :on {:click [:horizon/retry]}}
                  ["새로고침"])]
      [:section {:class "qs-sidebar-section" :aria-labelledby "qs-horizon-side-connection"}
       [:h2 {:id "qs-horizon-side-connection" :class "qs-sidebar-section-title"} "연결"]
       [:p {:class "qs-meta-text"} (token-summary connection)]
       (ui/button {:class "qs-button qs-button-secondary"
                   :on {:click [:ui/open-connection]}}
                  ["연결 설정"])]]]))

(defn- resume-record-view [state entry]
  (let [props (:log/props entry)
        when-info (candidate-api/log-local-day-time
                   entry (get-in state [:session :session/display-zone]))
        resume (when (and (string? (:planning/resume props))
                          (not (str/blank? (:planning/resume props))))
                 (:planning/resume props))
        spent (when (and (integer? (:planning/spent-min props))
                         (pos? (:planning/spent-min props)))
                (:planning/spent-min props))
        outcome (when (contains? #{:completed :incomplete :not-started}
                                 (:planning/outcome props))
                  (:planning/outcome props))
        action-kind (when (contains? #{:main :precheck} (:planning/action-kind props))
                      (:planning/action-kind props))
        action-title (when (and (string? (:planning/action props))
                                (not (str/blank? (:planning/action props))))
                       (:planning/action props))]
    (ui/card {:class "qs-resume-item"
              :data-testid "resume-item"
              :data-log-id (str (:log/id entry))
              :data-action-kind (when action-kind (name action-kind))}
             [[:div {:class "qs-resume-item-head"}
               [:div {}
                [:p {:class "qs-eyebrow"}
                 (str (:log/day when-info)
                      (when (not= :day (:local-time when-info))
                        (str " " (:local-time when-info)))
                      (when (not= :log/tz (:log/tz entry))
                        (str " · " (:log/tz entry))))]
                [:h3 {:class "qs-resume-item-title"} (:log/body entry)]]
               [:div {:class "qs-resume-item-badges"}
                (when action-kind
                  (ui/badge {:class "qs-kind-badge"}
                            (candidate-api/action-kind-label action-kind)))
                (when (= :precheck action-kind)
                  (ui/badge {:class "qs-candidate-selected"} "본 검사와 별개"))]]
              (when action-title
                [:p {:class "qs-meta-text"} (str "행동: " action-title)])
              (when (or spent outcome)
                [:p {:class "qs-meta-text"}
                 (str "실제 기록: " (candidate-outcome-label outcome)
                      (when spent (str " · " spent "분")))])
              (when resume
                [:div {:class "qs-resume-memo" :data-testid "resume-memo"}
                 [:p {:class "qs-field-label"} "다음 재개 지점"]
                 [:p {:class "qs-resume-memo-text"} resume]])
              [:div {:class "qs-timeline-foot"}
               [:span {:class "qs-log-id" :title (str (:log/id entry))}
                (str "log " (short-id (:log/id entry)))]]])))

(defn- resume-read-needed []
  [:div {:class "qs-callout qs-callout-stack" :role "status" :data-testid "resume-needs-read"}
   [:p {:class "qs-callout-text"}
    "읽기 토큰을 연결하면 기록된 근거에서 재개 지점을 불러옵니다. 기록이 없다고 과거를 미수행으로 단정하지 않습니다."]
   (ui/button {:class "qs-button qs-button-secondary"
               :on {:click [:ui/open-connection]}}
              ["연결 설정"])])

(defn- resume-error-view [state]
  (let [error (get-in state [:observations :observations/error])]
    [:div {:class "qs-error-box" :role "alert" :data-testid "resume-error"}
     [:p {:class "qs-status-line"} "재개 기록을 불러오지 못했습니다."]
     [:p {:class "qs-error-text"} (:message error)]
     [:div {:class "qs-capture-actions"}
      (ui/button {:class "qs-button qs-button-secondary"
                  :data-testid "resume-retry"
                  :on {:click [:observations/refresh]}}
                 ["다시 시도"])
      (when (= :auth (:kind error))
        (ui/button {:class "qs-button qs-button-secondary"
                    :on {:click [:ui/open-connection]}}
                   ["연결 설정"]))]]))

(defn- resume-empty []
  [:div {:class "qs-empty-state" :data-testid "resume-empty"}
   [:p {:class "qs-empty-title"} "아직 기록된 재개 지점이 없습니다."]
   [:p {:class "qs-meta-text"}
    "기록이 없다고 과거를 미수행으로 단정하지 않습니다. 수행한 일이 있다면 한 줄과 재개 메모를 남겨 주세요."]
   (ui/button {:class "qs-button qs-button-primary"
               :on {:click [:ui/mode-changed :capture]}}
              ["기록 남기기"])])

(defn- resume-view [state]
  (let [read? (get-in state [:connection :connection/read-configured?])
        observations (:observations state)
        status (:observations/status observations)
        records (candidate-api/resume-records state)
        has-memo? (some candidate-api/resume-memo? records)]
    [:main {:class "qs-main" :id "qs-main-content" :tabindex -1
            :data-testid "resume-view"}
     [:div {:class "qs-content qs-resume-content"}
      [:div {:class "qs-page-heading"}
       [:p {:class "qs-eyebrow"} "Resume"]
       [:h1 {:class "qs-page-title" :data-testid "resume-heading"} "다음 재개 지점"]
       [:p {:class "qs-page-lede"}
        "사용자가 남긴 실제 기록과 재개 메모에서 이어서 볼 지점을 찾습니다. 기록 부재를 미수행으로 바꾸지 않습니다."]]
      [:div {:class "qs-resume-toolbar"}
       (ui/button {:class "qs-button qs-button-primary"
                   :data-testid "resume-capture"
                   :on {:click [:ui/mode-changed :capture]}}
                  ["기록 남기기"])
       (ui/button {:class "qs-button qs-button-secondary"
                   :data-testid "resume-refresh"
                   :disabled (or (not read?) (= :loading status))
                   :on {:click [:observations/refresh]}}
                  ["관측 새로고침"])]
      (cond
        (not read?) (resume-read-needed)

        (= status :loading) (today-loading)

        (= status :error) (resume-error-view state)

        (and (= status :loaded) (empty? records)) (resume-empty)

        (= status :loaded)
        [:div {:class "qs-resume-list" :data-testid "resume-list"}
         [:p {:class "qs-meta-text" :data-testid "resume-scope"}
          "조회 범위: 현재 읽기 자격으로 전체 로그를 조회한 뒤 :planning/resume·outcome·spent-min·action-kind/action 중 하나가 있는 기록만 파생합니다. :planning/resume이 있는 기록을 먼저 보여주고 각 묶음은 최신순입니다. 서버 원문을 다시 읽으므로 새로고침과 다른 기기에서도 같은 근거를 봅니다."]
         [:p {:class "qs-meta-text"}
          (if has-memo?
            "명시적 :planning/resume이 있는 기록을 먼저 보여줍니다. 공백·잘못된 props는 재개 메모로 추정하지 않으며 기록은 저장된 로그의 :log/props에서 파생합니다."
            "아직 재개 메모는 없지만 실제 실행 기록은 남아 있습니다. 기록 부재를 미수행으로 단정하지 않습니다.")]
         (into [:div {:class "qs-resume-items"}]
               (map #(resume-record-view state %) records))]

        :else (today-loading))]]))

(defn- resume-sidebar [state]
  (let [connection (:connection state)
        observations (:observations state)
        read? (:connection/read-configured? connection)]
    [:aside {:class "qs-sidebar" :aria-label "Resume 보조 정보"}
     [:div {:class "qs-sidebar-inner"}
      [:div {:class "qs-sidebar-heading"} "Resume"]
      [:p {:class "qs-sidebar-copy"}
       "기록된 근거에서 다음 재개 지점을 봅니다. 기록이 없다고 과거를 미수행으로 단정하지 않습니다."]
      [:section {:class "qs-sidebar-section" :aria-labelledby "qs-resume-side-connection"}
       [:h2 {:id "qs-resume-side-connection" :class "qs-sidebar-section-title"} "연결"]
       [:p {:class "qs-meta-text"} (token-summary connection)]
       [:p {:class "qs-meta-text"}
        (str "읽기 역할: " (role-label (:connection/read-role connection)))]
       (ui/button {:class "qs-button qs-button-secondary"
                   :on {:click [:ui/open-connection]}}
                  ["연결 설정"])]
      [:section {:class "qs-sidebar-section"}
       [:h2 {:class "qs-sidebar-section-title"} "기록 근거"]
       [:p {:class "qs-meta-text"}
        (cond
          (not read?) "읽기 토큰을 연결하면 관측을 불러옵니다."
          (= :loading (:observations/status observations)) "관측을 불러오는 중…"
          (= :error (:observations/status observations)) "관측을 불러오지 못했습니다."
          :else (str "관측 " (count (:observations/data observations)) "건"))]
       (ui/button {:class "qs-button qs-button-secondary"
                   :disabled (not read?)
                   :on {:click [:observations/refresh]}}
                  ["관측 새로고침"])
       (ui/button {:class "qs-button qs-button-secondary"
                   :on {:click [:ui/mode-changed :capture]}}
                  ["기록 남기기"])]]]))

(defn- connection-dialog [state]
  (let [connection (:connection state)
        busy? (:connection/busy? connection)]
    [:div {:class "qs-dialog-layer" :data-testid "connection-layer"}
     [:div {:class "qs-dialog-backdrop" :aria-hidden "true"
            :on {:click [:ui/close-connection]}}]
     [:section {:class "qs-dialog"
                :role "dialog"
                :aria-modal "true"
                :aria-labelledby "qs-connection-title"
                :data-testid "connection-dialog"}
      [:div {:class "qs-dialog-header"}
       [:div {}
        [:h2 {:id "qs-connection-title" :class "qs-dialog-title"} "연결 설정"]
        [:p {:class "qs-meta-text" :data-testid "connection-url"}
         (str "서버: " (if (str/blank? (:connection/url connection))
                       "이 페이지와 같은 출처"
                       (:connection/url connection)))]]
       (ui/button {:class "qs-button qs-button-quiet"
                   :aria-label "연결 설정 닫기"
                   :on {:click [:ui/close-connection]}}
                  ["닫기"])]
      [:form {:class "qs-form" :novalidate true
              :on {:submit [:connection/configure
                            :event/form.read-token
                            :event/form.append-token
                            :event/form.remember]}}
       [:div {:class "qs-form-row"}
        [:label {:class "qs-field-label" :for "qs-read-token"} "읽기 토큰"]
        [:input {:id "qs-read-token" :class "qs-input"
                 :name "read-token" :type "password"
                 :autocomplete "off" :autocapitalize "off" :spellcheck "false"
                 :placeholder (if (:connection/read-configured? connection)
                                "세션 토큰 (변경할 때만 입력)"
                                "read 토큰")
                 :data-testid "read-token"}]
        [:p {:class "qs-field-hint"} "조회 화면에서만 사용합니다."]]
       [:div {:class "qs-form-row"}
        [:label {:class "qs-field-label" :for "qs-append-token"} "추가 토큰"]
        [:input {:id "qs-append-token" :class "qs-input"
                 :name "append-token" :type "password"
                 :autocomplete "off" :autocapitalize "off" :spellcheck "false"
                 :placeholder (if (:connection/append-configured? connection)
                                "세션 토큰 (변경할 때만 입력)"
                                "append 토큰")
                 :data-testid "append-token"}]
        [:p {:class "qs-field-hint"} "로그 저장에만 사용합니다. 관리자 토큰은 입력하지 마세요."]]
       [:div {:class "qs-form-row qs-checkbox-row"}
        [:label {:class "qs-field-label" :for "qs-remember"}
         [:input {:id "qs-remember" :name "remember" :type "checkbox"
                  :checked true :data-testid "session-remember"}
          " 이 브라우저에서 로그인 유지"]]
        [:p {:class "qs-field-hint"}
         "체크 해제하면 브라우저를 닫을 때 세션이 사라집니다. 유휴 30일·절대 90일 뒤 만료됩니다."]]
       [:div {:class "qs-connection-state" :aria-live "polite"}
        [:p {:class "qs-meta-text"}
         (str "서버: " (connection-label connection)
              " · 인증 모드: " (auth-mode-label connection))]
        [:p {:class "qs-meta-text"}
         (str "읽기 역할: " (role-label (:connection/read-role connection)))]
        [:p {:class "qs-meta-text"}
         (str "추가 역할: " (role-label (:connection/append-role connection)))]
        (when (or (:connection/read-configured? connection)
                  (:connection/append-configured? connection))
          [:p {:class "qs-meta-text" :data-testid "session-persistence"}
           (case (:connection/session-remembered? connection)
             true "세션 유형: 이 브라우저에 저장 · Chrome을 완전히 닫아도 유지"
             false "세션 유형: 이번만 · Chrome을 완전히 닫으면 사라짐"
             "세션 유형을 확인하지 못했습니다.")])
        (when (:connection/error connection)
          [:p {:class "qs-error-text" :role "alert"
               :data-testid "connection-error"}
           (:connection/error connection)])]
       [:div {:class "qs-form-actions"}
        (ui/button {:class "qs-button qs-button-primary"
                    :type "submit"
                    :disabled busy?
                    :aria-busy (str busy?)
                    :data-testid "connection-submit"}
                   [(if busy? "확인 중…" "연결 확인")])
        (when (or (:connection/read-configured? connection)
                  (:connection/append-configured? connection))
          (ui/button {:class "qs-button qs-button-quiet"
                      :disabled busy?
                      :data-testid "session-logout"
                      :on {:click [:connection/clear]}}
                     ["로그아웃"]))
        (ui/button {:class "qs-button qs-button-secondary"
                    :on {:click [:ui/close-connection]}}
                   ["닫기"])]
       [:p {:class "qs-meta-text"}
        "토큰은 이 요청에서 웹 게이트웨이로 한 번 전달되어 서버 메모리에만 저장됩니다. 브라우저에는 HttpOnly 세션 쿠키만 남고, 새로고침해도 세션이 유지됩니다. 게이트웨이를 재시작하면 다시 로그인해야 합니다."]]]]))

(defn- statusbar [state]
  (let [connection (:connection state)
        ui (:ui state)]
    [:footer {:class "qs-statusbar" :aria-label "상태"}
     [:span {:class "qs-statusbar-item"} "Quicksilver M5"]
     [:span {:class "qs-statusbar-spacer"} ""]
     [:span {:class "qs-statusbar-item"}
      (if (:ui/online? ui) "온라인" "오프라인")]
     [:span {:class "qs-statusbar-item"} (token-summary connection)]]))

(defn- bottom-nav [state]
  (let [button (fn [mode glyph label testid]
                 (let [pending (if (= mode :capture) (outbox-pending-count state) 0)]
                   (ui/button {:class (str "qs-bottom-nav-item"
                                           (when (= mode (:mode state)) " is-active"))
                               :aria-current (when (= mode (:mode state)) "page")
                               :aria-label (if (pos? pending) (str label " (" pending "건 대기)") label)
                               :data-testid testid
                               :on {:click [:ui/mode-changed mode]}}
                              [[:span {:class "qs-bottom-nav-glyph" :aria-hidden "true"} glyph]
                               [:span {:class "qs-bottom-nav-label"} label]
                               (when (pos? pending)
                                 [:span {:class "qs-nav-badge" :data-testid "bottom-pending-count"}
                                  (str pending)])])))]
    [:nav {:class "qs-bottom-nav" :aria-label "주요 작업"}
     (button :today "◷" "오늘" "bottom-today")
     (button :capture "✎" "기록" "bottom-capture")
     (button :resume "↺" "재개" "bottom-resume")]))

(defn render
  "Render immutable workbench state to one pure Hiccup node."
  [state]
  (let [viewport (get-in state [:ui :ui/viewport])
        mode (name (:mode state))
        mobile? (= viewport :mobile)
        sidebar? (and (not mobile?) (get-in state [:ui :ui/sidebar-open?]))]
    [:div {:class (str "qs-app qs-app-" mode
                       (when mobile? " is-mobile"))
           :data-viewport (name viewport)
           :data-mode mode
           :data-theme (name (:theme state))}
     (titlebar state)
     (when-let [notice (get-in state [:ui :ui/notice])]
       [:div {:class "qs-notice" :role "status" :data-testid "app-notice"}
        [:p {:class "qs-notice-text"} notice]
        (ui/button {:class "qs-button qs-button-quiet"
                    :data-testid "app-notice-dismiss"
                    :on {:click [:ui/dismiss-notice]}}
                   ["알림 닫기"])])
     (when mobile?
       (mobile-mode-switch state))
     (when (:connection/open? (:connection state))
       (connection-dialog state))
     [:div {:class "qs-workspace"}
      (when-not mobile?
        (activity-bar state))
      (when (and sidebar? (not= :desktop viewport))
        [:button {:type "button"
                  :class "qs-sidebar-backdrop"
                  :aria-label "보조 패널 닫기"
                  :data-testid "sidebar-backdrop"
                  :on {:click [:ui/toggle-sidebar]}}])
      (when sidebar?
        (sidebar state))
      (case (:mode state)
        :today (today-view state)
        :resume (resume-view state)
        :calendar (calendar-view state)
        :effort (effort-view state)
        :horizon (horizon-view state)
        :lab (lab-view state)
        (capture-view state))]
     (when-not mobile?
       (statusbar state))
     (when mobile?
       (bottom-nav state))]))
