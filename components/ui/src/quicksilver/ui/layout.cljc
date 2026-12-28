(ns quicksilver.ui.layout
  "Named workbench locations adapted from the 1218deprecate lhs/ilhs/main topology.")

(def layout-spec
  {:layout/version 1
   :layout/breakpoints {:mobile 768 :tablet 1024}
   :layout/locations
   {:vloc/titlebar {:kind :titlebar
                    :height {:mobile 52 :tablet 48 :desktop 48}}
    :vloc/top-modes {:kind :mode-switch
                     :height {:mobile 44 :tablet 44 :desktop 44}
                     :visible? {:mobile true :tablet false :desktop false}}
    :vloc/lhs {:kind :activity-bar
               :width {:mobile 48 :tablet 48 :desktop 48}
               :visible? {:mobile false :tablet true :desktop true}}
    :vloc/ilhs {:kind :secondary-sidebar
                :width {:mobile 260 :tablet 260 :desktop 260}
                :min-width {:mobile 220 :tablet 220 :desktop 220}
                :max-width {:mobile 320 :tablet 320 :desktop 320}
                :visible? {:mobile false :tablet false :desktop true}
                :drawer {:width-vw 92
                         :max-width 360
                         :edge-width 32
                         :navigation :footer}}
    :vloc/main {:kind :main :reading-max 760 :capture-max 640}
    :vloc/rhs {:kind :view-host :width 300 :visible? false}
    :vloc/bhs {:kind :panel-host :height 220 :visible? false}
    :vloc/sbar {:kind :status-bar :height {:mobile 24 :tablet 24 :desktop 24}}
    :vloc/mobile-nav {:kind :bottom-nav :height 56 :safe-area? true}}
   :layout/containers
   {:conn/titlebar {:location :vloc/titlebar :views [:view/titlebar]}
    :conn/modes {:location :vloc/top-modes :views [:view/modes]}
    :conn/activity {:location :vloc/lhs :views [:view/activity]}
    :conn/context {:location :vloc/ilhs :views [:view/capture-context]}
    :conn/main {:location :vloc/main
                :views [:view/capture :view/today :view/resume :view/calendar :view/effort :view/horizon]}
    :conn/status {:location :vloc/sbar :views [:view/status]}}
   :layout/views
   {:view/titlebar {:container :conn/titlebar :status :active}
    :view/activity {:container :conn/activity :status :active}
    :view/capture-context {:container :conn/context :status :active}
    :view/capture {:container :conn/main :status :active}
    :view/status {:container :conn/status :status :active}
    :view/today {:container :conn/main :status :active}
    :view/resume {:container :conn/main :status :active}
    :view/calendar {:container :conn/main :status :active}
    :view/effort {:container :conn/main :status :active}
    :view/horizon {:container :conn/main :status :active}}
   :layout/controls {:touch-target-min 44 :desktop-control-height 32}})

(defn layout-vars [viewport]
  (let [locations (:layout/locations layout-spec)
        height (fn [area] (get-in locations [area :height viewport]))
        visible? (fn [area] (get-in locations [area :visible? viewport]))
        width (fn [area] (if (visible? area)
                           (get-in locations [area :width viewport])
                           0))]
    {"--qs-titlebar-height" (str (height :vloc/titlebar) "px")
     "--qs-activity-width" (str (width :vloc/lhs) "px")
     "--qs-sidebar-width" (str (if (visible? :vloc/ilhs)
                                 (get-in locations [:vloc/ilhs :width viewport])
                                 0)
                               "px")
     "--qs-sidebar-drawer-width" (str (get-in locations [:vloc/ilhs :drawer :width-vw]) "vw")
     "--qs-sidebar-drawer-max-width" (str (get-in locations [:vloc/ilhs :drawer :max-width]) "px")
     "--qs-sidebar-drawer-edge-width" (str (get-in locations [:vloc/ilhs :drawer :edge-width]) "px")
     "--qs-sidebar-min-width" (str (get-in locations [:vloc/ilhs :min-width viewport]) "px")
     "--qs-sidebar-max-width" (str (get-in locations [:vloc/ilhs :max-width viewport]) "px")
     "--qs-main-reading-max" (str (get-in locations [:vloc/main :reading-max]) "px")
     "--qs-main-capture-max" (str (get-in locations [:vloc/main :capture-max]) "px")
     "--qs-right-width" (str (get-in locations [:vloc/rhs :width]) "px")
     "--qs-bottom-height" (str (get-in locations [:vloc/bhs :height]) "px")
     "--qs-status-height" (str (height :vloc/sbar) "px")
     "--qs-bottom-nav-height" (str (get-in locations [:vloc/mobile-nav :height]) "px")
     "--qs-touch-target" (str (get-in layout-spec [:layout/controls :touch-target-min]) "px")
     "--qs-control-height" (str (get-in layout-spec [:layout/controls :desktop-control-height]) "px")}))
