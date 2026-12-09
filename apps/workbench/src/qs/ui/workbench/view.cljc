(ns qs.ui.workbench.view
  "Pure Hiccup for the data-connected workbench. The current container payload
   comes from `/api/commands` `store/patch.value.workbench`; the shell order is
   the approved UX order: title, activity, explorer, editor, inspector, panel,
   status."
  (:require [clojure.string :as str]
            [qs.ui.icons :as icons]
            [qs.ui.workbench.model :as model]
            [qs.ui.workbench.task-view :as task-view]))

(defn- container [state id]
  (get-in state [:workbench :containers id]))

(defn- items [state id]
  (:items (container state id) []))

(defn- toolbar [state id]
  (:toolbar (container state id) []))

(defn- item-label [item]
  (or (:title item) (:id item) (:type item) "view"))

(defn- icon-button [name title action & [disabled]]
  [:button {:type "button" :class "qs-wb-icon-button" :title title
            :aria-label title :disabled (boolean disabled)
            :on {:click action}}
   (icons/icon name {:size 16})])

(defn- space-select [state]
  [:select {:class "qs-wb-space-select" :aria-label "Space"
            :value (or (:space state) "")
            :on {:change [:wb/switch-space :event/target.value]}}
   (for [space (:spaces state)]
     [:option {:value (:name space) :selected (= (:name space) (:space state))}
      (:name space)])])

(defn- render-toolbar-item [state item]
  (let [command (model/command-id (:command item))
        disabled (and (= (:id item) "save-button") (nil? (:currentPath state)))]
    (case (str (:type item))
      "ui/icon-button"
      [:button {:type "button" :class "qs-wb-icon-button" :title (item-label item)
                :data-wb-command (or command "")
                :disabled (boolean disabled)
                :on {:click (or (when command [:wb/run-command command]) [:wb/noop])}}
       (icons/icon (or (:icon item) "circle") {:size 15})]
      [:span {:class "qs-wb-muted"} (item-label item)])))

(defn- render-titlebar-item [state item]
  (case (str (:type item))
    "titlebar/page-name"
    [:div {:class "qs-wb-page-name"}
     [:span {:class "qs-wb-space-name"} (or (:space state) "—")]
     (when-let [path (:currentPath state)]
       [:span {:class "qs-wb-path"} " / " path])]
    "titlebar/space-switcher" (space-select state)
    "ui/icon-button" (render-toolbar-item state item)
    [:span {:class "qs-wb-muted"} (item-label item)]))

(defn- render-titlebar [state]
  (let [titlebar (container state :titlebar)
        title-items (items state :titlebar)
        tool-items (toolbar state :titlebar)]
    [:header {:class "qs-wb-titlebar"}
     [:span {:class "qs-wb-brand" :title "Quicksilver"}
      (icons/icon "library" {:size 17}) "qs"]
     (when (:mobile? state)
       [:div {:class "qs-wb-mobile-actions"}
        (icon-button "menu" "Toggle sidebar" [:wb/toggle-drawer :left])
        (icon-button "panel-right" "Toggle inspector" [:wb/toggle-drawer :right])
        (icon-button "save" "Save page" [:wb/save] (nil? (:currentPath state)))])
     (when (seq title-items)
       (into [:div {:class "qs-wb-title-items"}]
             (map #(render-titlebar-item state %)) title-items))
     (when-not (seq title-items)
       [:div {:class "qs-wb-page-name"}
        [:span {:class "qs-wb-space-name"} (or (:space state) "—")]
        (:currentPath state)])
     (when-not (:mobile? state)
       (if (seq tool-items)
         (into [:div {:class "qs-wb-toolbar"}]
               (map #(render-toolbar-item state %)) tool-items)
         [:div {:class "qs-wb-toolbar"}
          (icon-button "panel-left" "Toggle left sidebar" [:wb/toggle-left])
          (icon-button "panel-right" "Toggle right sidebar" [:wb/toggle-right])
          (icon-button "panel-bottom" "Toggle panel" [:wb/toggle-panel])
          (icon-button "save" "Save page" [:wb/save] (nil? (:currentPath state)))]))]))

(defn- render-activity [state]
  (let [active (:activity state)
        entries [{:id "explorer" :icon "explorer" :title "Explorer"}
                 {:id "search" :icon "search" :title "Search"}
                 {:id "calendar" :icon "calendar" :title "Calendar"}]]
    [:aside {:class "qs-wb-activity" :aria-label "Activity"}
     (for [entry entries]
       [:button {:type "button"
                 :class (str "qs-wb-activity-item" (when (= active (:id entry)) " is-active"))
                 :title (:title entry)
                 :aria-pressed (str (= active (:id entry)))
                 :on {:click [:wb/set-activity (:id entry)]}}
        (icons/icon (:icon entry) {:size 19})])]))

(defn- render-tree-row [state node depth]
  (let [folder? (= "folder" (:type node))
        collapsed? (contains? (:collapsed state) (:path node))
        selected? (= (:currentPath state) (:path node))]
    (if folder?
      (do
        (cons [:div {:class "qs-wb-tree-row is-folder"
                     :data-wb-kind "folder" :data-wb-path (:path node)
                     :style {:padding-left (str (+ 8 (* 12 depth)) "px")}
                     :on {:click [:wb/toggle-folder (:path node)]}}
               [:span {:class "qs-wb-tree-caret"}
                (icons/icon (if collapsed? "chevron-right" "chevron-down") {:size 12 :class "qs-wb-tree-icon"})]
               [:span {:class "qs-wb-tree-label"} (:name node)]]
              (when-not collapsed?
                (mapcat #(render-tree-row state % (inc depth)) (:children node)))))
      (list [:div {:class (str "qs-wb-tree-row" (when selected? " is-active"))
                   :data-wb-kind "page" :data-wb-path (:path node)
                   :style {:padding-left (str (+ 20 (* 12 depth)) "px")}
                   :on {:click [:wb/open-page (:path node)]}}
             [:span {:class "qs-wb-tree-label"} (:name node)]]))))

(defn- render-tree [state]
  (let [query (:filter state)
        filtered (when-not (str/blank? query) (model/filter-pages (:tree state) query))]
    (cond
      (and (not (str/blank? query)) (empty? filtered))
      [:div {:class "qs-wb-empty"} "No pages"]

      (not (str/blank? query))
      (into [:div {:class "qs-wb-tree"}]
            (map #(render-tree-row state % 0) filtered))

      :else
      (into [:div {:class "qs-wb-tree"}]
            (mapcat #(render-tree-row state % 0) (:tree state))))))

(defn- render-filter [state placeholder]
  [:div {:class "qs-wb-filter"}
   [:input {:type "search" :placeholder placeholder :value (:filter state)
            :aria-label placeholder
            :on {:input [:wb/filter :event/target.value]}}]])

(defn- render-explorer [state]
  (let [explorer (first (filter #(= "explorer/tree" (str (:type %))) (items state :ilhs)))]
    [:div {:class "qs-wb-explorer"}
     [:div {:class "qs-wb-pane-header"}
      [:span (:title explorer "Explorer")]
      [:span {:class "qs-wb-count"} (count (:pages state))]]
     (render-filter state "Filter pages")
     (render-tree state)]))

(defn- render-search [state]
  (let [query (:filter state)
        results (model/filter-pages (:tree state) query)]
    [:div {:class "qs-wb-explorer"}
     [:div {:class "qs-wb-pane-header"} "Search"]
     (render-filter state "Search pages")
     (cond
       (str/blank? query) [:div {:class "qs-wb-empty"} "Type to search pages."]
       (empty? results) [:div {:class "qs-wb-empty"} "No pages"]
       :else
       (into [:div {:class "qs-wb-tree"}]
             (map #(render-tree-row state % 0) results)))]))

(defn- render-calendar [state]
  [:div {:class "qs-wb-explorer"}
   [:div {:class "qs-wb-pane-header"} "Calendar"]
   [:div {:class "qs-wb-empty"} "Calendar is not implemented in this runtime."]])

(defn- render-ilhs [state]
  (case (:activity state)
    "search" (render-search state)
    "calendar" (render-calendar state)
    (render-explorer state)))

(defn- render-breadcrumbs [state]
  (when-let [crumbs (model/breadcrumbs (:currentPath state))]
    [:nav {:class "qs-wb-breadcrumbs" :aria-label "Breadcrumbs"}
     [:span {:class "qs-wb-crumb-space"} (or (:space state) "")
      [:span {:class "qs-wb-crumb-sep"} " / "]]
     (for [crumb crumbs]
       [:span {:class "qs-wb-crumb"} (:label crumb)])]))

(defn- render-editor [state]
  [:section {:class "qs-wb-editor"}
   [:div {:class "qs-wb-tabs"}
    (if-let [path (:currentPath state)]
      [:span {:class "qs-wb-tab is-active"}
       (:currentPath state)
       (when (:dirty state) [:span {:class "qs-wb-dirty" :title "Unsaved" } "●"])]
      [:span {:class "qs-wb-tab"} "No page"])]
   (render-breadcrumbs state)
   (if (:currentPath state)
     [:textarea {:class "qs-wb-textarea" :value (:text state) :spellcheck "false"
                 :aria-label "Page editor"
                 :on {:input [:wb/update-text :event/target.value]}}]
     [:div {:class "qs-wb-empty qs-wb-empty-page"} "Select a page from the explorer."])])

(defn- render-rhs [state]
  [:aside {:class "qs-wb-rhs" :aria-label "Inspector"}
   [:div {:class "qs-wb-pane-header"} "Inspector"]
   [:div {:class "qs-wb-inspector"}
    [:dl
     [:dt "Space"] [:dd (or (:space state) "—")]
     [:dt "Path"] [:dd (or (:currentPath state) "—")]
     [:dt "Dirty"] [:dd (str (boolean (:dirty state)))]
     [:dt "Pages"] [:dd (str (count (:pages state)))]]
    (when-let [overview (:overview state)]
      [:div {:class "qs-wb-overview"}
       [:p (str "Pages: " (:pages overview 0) " · Tasks: "
                (get-in overview [:tasks :open] 0) " open")]])
     (task-view/render state)]])

(defn- render-panel [state]
  (let [active (or (:panel-tab state) "overview")]
    [:footer {:class "qs-wb-panel"}
     [:div {:class "qs-wb-panel-tabs"}
      (for [tab [{:id "overview" :label "Overview"} {:id "console" :label "Console"}]]
        [:button {:type "button" :class (str "qs-wb-tab" (when (= active (:id tab)) " is-active"))
                  :on {:click [:wb/set-panel-tab (:id tab)]}}
         (:label tab)])
      [:button {:type "button" :class "qs-wb-tab-close" :title "Close panel"
                :on {:click [:wb/toggle-panel]}} (icons/icon "x" {:size 13})]]
     (case active
       "console"
       [:div {:class "qs-wb-panel-body"}
        (if (seq (:logs state))
          (into [:ul {:class "qs-wb-console"}]
                (map (fn [entry] [:li (str (:at entry) "  " (:message entry))]) (:logs state)))
          [:div {:class "qs-wb-empty"} "No activity yet."])]
       [:div {:class "qs-wb-panel-body"}
        (if-let [overview (:overview state)]
          [:div {:class "qs-wb-stats"}
           [:div [:strong (:pages overview 0)] [:span "pages"]]
           [:div [:strong (get-in overview [:tasks :open] 0)] [:span "open tasks"]]
           [:div [:strong (:links overview 0)] [:span "links"]]
           [:div [:strong (count (:tags overview))] [:span "tags"]]]
          [:div {:class "qs-wb-empty"} "No overview."])])]))

(defn- render-statusbar [state]
  [:footer {:class "qs-wb-statusbar" :data-qs-ui-mode "declarative"}
   [:span {:class "qs-wb-status-item"} (or (:space state) "—")]
   [:span {:class "qs-wb-status-item qs-wb-status-path"} (or (:currentPath state) "no page")]
   [:span {:class "qs-wb-status-spacer"}]
   (cond
     (:dirty state) [:span {:class "qs-wb-status-item qs-wb-status-dirty"} "unsaved"]
     (:savedAt state) [:span {:class "qs-wb-status-item"} "saved"]
     :else [:span {:class "qs-wb-status-item"} "ready"])
   [:span {:class "qs-wb-mode" :data-qs-ui-mode "declarative"
           :title "UI hosting: declarative"} "UI-RUNTIME"]])

(defn- render-palette [state]
  (let [commands (model/visible-commands state)
        index (min (max 0 (or (:palette-index state) 0)) (max 0 (dec (count commands))))]
    [:div {:class "qs-wb-overlay" :role "presentation"
           :on {:click [:wb/palette-close]}}
     [:div {:class "qs-wb-palette" :role "dialog" :aria-modal "true" :aria-label "Command palette"
            :on {:click [:wb/noop]}}
      [:input {:class "qs-wb-palette-input" :type "text" :autofocus true
               :placeholder "Type a command" :value (:palette-query state)
               :aria-label "Command palette"
               :on {:input [:wb/palette-query :event/target.value]
                    :keydown [:wb/palette-key :event/key]}}]
      [:ul {:class "qs-wb-palette-list"}
       (if (seq commands)
         (for [[item-index command] (map-indexed vector commands)]
           [:li
            [:button {:type "button"
                      :class (str "qs-wb-palette-item" (when (= item-index index) " is-active"))
                      :on {:click [:wb/run-command (:id command)]}}
             [:span (:title command)]
             [:span {:class "qs-wb-muted"} (or (:category command) "")]]])
         [:li {:class "qs-wb-empty"} "No commands"])]
      [:div {:class "qs-wb-palette-hint"} "↑↓ 이동 · Enter 실행 · Esc 닫기"]]]))

(defn- render-drawer [state side open?]
  (let [containers (if (= side "left")
                     (model/drawer-containers state)
                     (model/right-drawer-containers state))
        width (get-in (model/mobile-config state) [:drawer :width] "100%")]
    [:div {:class (str "qs-wb-drawer " side (when open? " is-open"))
           :data-wb-drawer side
           :aria-hidden (str (not open?))
           :inert (not open?)
           :style {:--qs-wb-drawer-w width}}
     [:button {:type "button" :class "qs-wb-drawer-close" :title "Close drawer"
               :aria-label "Close drawer"
               :on {:click [:wb/close-drawers]}}
      (icons/icon "x" {:size 14})]
     (when (contains? containers "lhs") (render-activity state))
     (when (contains? containers "ilhs")
       [:aside {:class "qs-wb-ilhs"} (render-ilhs state)])
     (when (contains? containers "rhs") (render-rhs state))]))

(defn- render-mobile-body [state]
  (let [left-open? (get-in state [:layout :drawer])
        right-open? (get-in state [:layout :right-drawer])]
    [:div {:class "qs-wb-body"}
     [:main {:class "qs-wb-main"} (render-editor state)]
     (when-not (or left-open? right-open?)
       [:div {:class "qs-wb-mobile-edge left" :data-wb-edge "left"}])
     (when-not (or left-open? right-open?)
       [:div {:class "qs-wb-mobile-edge right" :data-wb-edge "right"}])
     (render-drawer state "left" left-open?)
     (render-drawer state "right" right-open?)
     (when (or left-open? right-open?)
       [:div {:class "qs-wb-backdrop" :on {:click [:wb/close-drawers]}}])]))

(defn render-app [state]
  (let [mobile? (:mobile? state)]
    [:div {:class (str "qs-wb" (when mobile? " is-mobile"))
           :style (model/layout-style (:layout state))
           :data-qs-workbench true}
     (render-titlebar state)
     (if mobile?
       (render-mobile-body state)
       [:div {:class "qs-wb-body"}
        (when (get-in state [:layout :left?]) (render-activity state))
        (when (get-in state [:layout :left?])
          [:aside {:class "qs-wb-ilhs" :style {:width (str (get-in state [:layout :ilhs]) "px")}}
           (render-ilhs state)])
        (when (get-in state [:layout :left?])
          [:div {:class "qs-wb-resizer is-vertical" :data-wb-resizer "ilhs"
                 :on {:pointerdown [:wb/resize-start "ilhs"]}}])
        [:main {:class "qs-wb-main"} (render-editor state)]
        (when (get-in state [:layout :right?]) (render-rhs state))])
     (when (and (not mobile?) (get-in state [:layout :panel?]))
       [:div {:class "qs-wb-resizer is-horizontal" :data-wb-resizer "bhs"
              :on {:pointerdown [:wb/resize-start "bhs"]}}])
     (when (and (not mobile?) (get-in state [:layout :panel?])) (render-panel state))
     (render-statusbar state)
     (when (:palette state) (render-palette state))
     (when (:loading state) [:div {:class "qs-wb-loading" :aria-label "Loading"}])
     (when-let [error (:error state)]
       [:div {:class "qs-wb-error"} [:span error]
        [:button {:type "button" :on {:click [:wb/dismiss-error]}} "dismiss"]])]))
