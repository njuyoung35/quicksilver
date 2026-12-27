(ns quicksilver.workbench.view
  "Pure Hiccup rendering for the M5 Capture foundation."
  (:require [clojure.string :as str]
            [quicksilver.ui.api :as ui]))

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
  (contains? #{:preparing :sending} (:capture/status capture)))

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
      [:span {:class "qs-titlebar-title"} "Quicksilver"]]
     [:div {:class "qs-titlebar-actions"}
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

(defn- activity-bar [state]
  [:nav {:class "qs-activity" :aria-label "주요 작업"}
   (ui/button {:class (str "qs-activity-item"
                           (when (= :capture (:mode state)) " is-active"))
               :aria-current "page"
               :aria-label "기록"
               :data-testid "activity-capture"
               :on {:click [:ui/mode-changed :capture]}}
              [[:span {:class "qs-activity-glyph" :aria-hidden "true"} "✎"]
               [:span {:class "qs-activity-label"} "기록"]])])

(defn- sidebar [state]
  (let [connection (:connection state)
        capture (:capture state)]
    [:aside {:class "qs-sidebar" :aria-label "Capture 보조 정보"}
     [:div {:class "qs-sidebar-inner"}
      [:div {:class "qs-sidebar-heading"} "Capture"]
      [:p {:class "qs-sidebar-copy"}
       "한 줄 기록은 로컬 시각과 시간대를 먼저 확정한 뒤 한 번만 전송합니다. 저장 확인 전에는 목록에 넣지 않습니다."]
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
        "저장 중에도 초안을 수정할 수 있습니다. 실패한 요청은 같은 UUID와 시각으로 다시 보냅니다."]]
      (when (:capture/error capture)
        [:div {:class "qs-sidebar-section"}
         [:h2 {:class "qs-sidebar-section-title"} "마지막 오류"]
         [:p {:class "qs-error-text" :role "alert"}
          (:message (:capture/error capture))]])]]))

(defn- capture-receipt-view [capture]
  (when-let [{:keys [log/id inserted skipped]} (:capture/receipt capture)]
    [:div {:class "qs-receipt" :role "status" :data-testid "capture-receipt"}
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
          "추가 토큰이 연결되지 않았습니다. 입력은 가능하지만 저장은 인증 후에만 가능합니다."]
         (ui/button {:class "qs-button qs-button-secondary"
                     :on {:click [:ui/open-connection]}}
                    ["연결 설정"])])
      (ui/card {:class "qs-capture-card"} children)
      [:p {:class "qs-footnote"}
       "저장 전 초안은 이 페이지 안에만 있습니다. 브라우저를 닫으면 아직 서버에 전송하지 않은 입력은 남지 않습니다."]]]))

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
                            :event/form.append-token]}}
       [:div {:class "qs-form-row"}
        [:label {:class "qs-field-label" :for "qs-read-token"} "읽기 토큰"]
        [:input {:id "qs-read-token" :class "qs-input"
                 :name "read-token" :type "password"
                 :autocomplete "off" :autocapitalize "off" :spellcheck "false"
                 :placeholder (if (:connection/read-configured? connection)
                                "저장됨 (비워 두면 유지)"
                                "read 토큰")
                 :data-testid "read-token"}]
        [:p {:class "qs-field-hint"} "조회 화면에서만 사용합니다."]]
       [:div {:class "qs-form-row"}
        [:label {:class "qs-field-label" :for "qs-append-token"} "추가 토큰"]
        [:input {:id "qs-append-token" :class "qs-input"
                 :name "append-token" :type "password"
                 :autocomplete "off" :autocapitalize "off" :spellcheck "false"
                 :placeholder (if (:connection/append-configured? connection)
                                "저장됨 (비워 두면 유지)"
                                "append 토큰")
                 :data-testid "append-token"}]
        [:p {:class "qs-field-hint"} "로그 저장에만 사용합니다. 관리자 토큰은 입력하지 마세요."]]
       [:div {:class "qs-connection-state" :aria-live "polite"}
        [:p {:class "qs-meta-text"}
         (str "서버: " (connection-label connection)
              " · 인증 모드: " (auth-mode-label connection))]
        [:p {:class "qs-meta-text"}
         (str "읽기 역할: " (role-label (:connection/read-role connection)))]
        [:p {:class "qs-meta-text"}
         (str "추가 역할: " (role-label (:connection/append-role connection)))]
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
        (ui/button {:class "qs-button qs-button-secondary"
                    :on {:click [:ui/close-connection]}}
                   ["닫기"])]
       [:p {:class "qs-meta-text"}
        "토큰은 이 탭의 메모리에만 있습니다. 새로고침하거나 다른 탭을 열면 다시 입력해야 합니다."]]]]))

(defn- statusbar [state]
  (let [connection (:connection state)
        ui (:ui state)]
    [:footer {:class "qs-statusbar" :aria-label "상태"}
     [:span {:class "qs-statusbar-item"} "Quicksilver M5"]
     [:span {:class "qs-statusbar-spacer"} ""]
     [:span {:class "qs-statusbar-item"}
      (if (:ui/online? ui) "온라인" "오프라인")]
     [:span {:class "qs-statusbar-item"} (token-summary connection)]]))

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
     (when (:connection/open? (:connection state))
       (connection-dialog state))
     [:div {:class "qs-workspace"}
      (when-not mobile?
        (activity-bar state))
      (when sidebar?
        (sidebar state))
      (capture-view state)]
     (when-not mobile?
       (statusbar state))]))
