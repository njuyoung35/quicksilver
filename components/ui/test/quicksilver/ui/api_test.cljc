(ns quicksilver.ui.api-test
  (:require [clojure.test :refer [deftest is testing]]
            [malli.core :as m]
            [quicksilver.ui.api :as ui]
            [quicksilver.ui.tokens :as tokens]))

(def ^:private layout-spec-valid? (m/validator ui/layout-spec-schema))
(def ^:private css-vars-valid? (m/validator ui/css-var-map))
(def ^:private hiccup-valid? (m/validator ui/hiccup-node))

(deftest layout-spec-is-the-single-source-for-named-locations-test
  (let [spec (ui/layout-spec)
        locations (:layout/locations spec)]
    (is (layout-spec-valid? spec))
    (is (= 1 (:layout/version spec)))
    (is (= {:mobile 768 :tablet 1024} (:layout/breakpoints spec)))
    (is (= 48 (get-in locations [:vloc/lhs :width :desktop])))
    (is (= 260 (get-in locations [:vloc/ilhs :width :desktop])))
    (is (= 760 (get-in locations [:vloc/main :reading-max])))
    (is (= 640 (get-in locations [:vloc/main :capture-max])))
    (is (false? (get-in locations [:vloc/ilhs :visible? :tablet])))
    (is (true? (get-in locations [:vloc/lhs :visible? :tablet])))
    (is (false? (get-in locations [:vloc/rhs :visible?])))
    (is (= 56 (get-in locations [:vloc/mobile-nav :height])))
    (is (= 92 (get-in locations [:vloc/ilhs :drawer :width-vw])))
    (is (= 360 (get-in locations [:vloc/ilhs :drawer :max-width])))
    (is (= [:view/capture :view/today :view/resume :view/calendar :view/effort :view/horizon]
           (get-in spec [:layout/containers :conn/main :views])))
    (is (= 44 (get-in locations [:vloc/top-modes :height :mobile])))
    (is (= :active (get-in spec [:layout/views :view/capture :status])))
    (is (= :active (get-in spec [:layout/views :view/today :status])))
    (is (= :active (get-in spec [:layout/views :view/calendar :status])))
    (is (= :active (get-in spec [:layout/views :view/effort :status])))
    (is (= {"--qs-activity-width" "48px"
            "--qs-sidebar-width" "260px"
            "--qs-main-reading-max" "760px"
            "--qs-bottom-nav-height" "56px"}
           (select-keys (ui/layout-vars :desktop)
                        ["--qs-activity-width" "--qs-sidebar-width"
                         "--qs-main-reading-max" "--qs-bottom-nav-height"])))
    (is (= "0px" (get (ui/layout-vars :mobile) "--qs-activity-width")))
    (is (= "0px" (get (ui/layout-vars :tablet) "--qs-sidebar-width")))
    (is (= "92vw" (get (ui/layout-vars :tablet) "--qs-sidebar-drawer-width")))
    (is (= "360px" (get (ui/layout-vars :tablet) "--qs-sidebar-drawer-max-width")))))

(deftest theme-vars-use-the-approved-role-values-and-contrast-test
  (testing "role colors are exact and complete"
    (let [light (ui/theme-vars :light)
          dark (ui/theme-vars :dark)]
      (is (= "#F3F6FA" (get light "--qs-color-surface")))
      (is (= "#FFFFFF" (get light "--qs-color-surface-raised")))
      (is (= "#1B293B" (get light "--qs-color-text")))
      (is (= "#495D73" (get light "--qs-color-text-muted")))
      (is (= "#8B9BAD" (get light "--qs-color-border")))
      (is (= "#246185" (get light "--qs-color-accent")))
      (is (= "#151C29" (get dark "--qs-color-surface")))
      (is (= "#202B3B" (get dark "--qs-color-surface-raised")))
      (is (= "#EDF3FA" (get dark "--qs-color-text")))
      (is (= "#AAB9CC" (get dark "--qs-color-text-muted")))
      (is (= "#47576C" (get dark "--qs-color-border")))
      (is (= "#8CC7F5" (get dark "--qs-color-accent")))
      (is (every? #(string? (val %)) light))
      (is (every? #(string? (val %)) dark))
      (is (css-vars-valid? light))))
  (testing "text and focus/control boundaries meet measured ratios"
    (doseq [mode [:light :dark]]
      (is (:pass? (tokens/contrast-results mode)) mode)
      (let [results (tokens/contrast-results mode)]
        (is (every? #(>= (:ratio %) (:minimum %)) (:results results)))
        (is (>= (tokens/contrast-ratio
                 (get (tokens/color-values mode) :text)
                 (get (tokens/color-values mode) :surface))
                4.5))
        (is (>= (tokens/contrast-ratio
                 (get (tokens/color-values mode) :focus)
                 (get (tokens/color-values mode) :surface))
                3.0))))))

(deftest pure-hiccup-primitives-return-valid-nodes
  (let [node (ui/button {:on {:click [:capture/submit]}} ["기록"])
        card (ui/card {:class "extra"} [node (ui/badge {} "저장됨")])
        area (ui/textarea {:value "" :aria-label "기록"})]
    (is (hiccup-valid? node))
    (is (hiccup-valid? card))
    (is (hiccup-valid? area))
    (is (= :button (first node)))
    (is (= "button" (get-in node [1 :type])))))
