(ns qs.ui.workbench.view
  "Pure Hiccup for the data-connected workbench. The current container payload
   comes from `/api/commands` `store/patch.value.workbench`; the shell order is
   the approved UX order: title, activity, explorer, editor, inspector, panel,
   status."
  (:require [clojure.string :as str]
            [qs.ui.icons :as icons]
            [qs.workbench-palette :as palette]
            [qs.ui.workbench.file-view :as file-view]
            [qs.ui.workbench.revision-view :as revision-view]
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

(defn- tooltip [label keybinding]
  [:span {:class "qs-wb-tooltip" :aria-hidden "true"}
   [:span label]
   (when keybinding [:kbd {:class "qs-wb-tooltip-key"} keybinding])])

(defn- icon-button [name title action & [disabled keybinding]]
  [:button {:type "button" :class "qs-wb-icon-button"
            :aria-label title :disabled (boolean disabled)
            :on {:click action}}
   (tooltip title keybinding)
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
        keybinding (when command (palette/command-keybinding state command))
        disabled (and (= (:id item) "save-button") (nil? (:currentPath state)))]
    (case (str (:type item))
      "ui/icon-button"
      [:button {:type "button" :class "qs-wb-icon-button"
                :data-wb-command (or command "")
                :aria-label (item-label item)
                :disabled (boolean disabled)
                :on {:click (or (when command [:wb/run-command command]) [:wb/noop])}}
       (tooltip (item-label item) keybinding)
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

(defn- brand-icon [state]
  (if (= :light (get-in state [:theme :theme/mode]))
    "/assets/pwa/qs-brand-dark-1024.png"
    "/assets/pwa/qs-brand-light-1024.png"))

(defn- page-label [path]
  (when-not (str/blank? (str path))
    (last (str/split path #"/"))))

(defn- render-mobile-titlebar [state]
  (let [path (:currentPath state)]
    [:header {:class "qs-wb-titlebar qs-wb-mobile-titlebar"}
     [:button {:type "button" :class "qs-wb-mobile-brand" :title "Toggle sidebar"
               :aria-label "Toggle sidebar" :data-wb-top-nav true
               :on {:click [:wb/toggle-drawer :left]}}
      [:img {:class "qs-wb-mobile-brand-icon" :src (brand-icon state) :alt ""}]]
     [:button {:type "button" :class "qs-wb-mobile-back" :title "Back"
               :aria-label "Back" :on {:click [:wb/back]}}
      (icons/icon "chevron-left" {:size 18})]
     [:div {:class "qs-wb-mobile-document"}
      [:span {:class "qs-wb-mobile-page-title"} (or (page-label path) "Quicksilver")]
      [:span {:class "qs-wb-mobile-crumb"}
       (str (or (:space state) "—") (when path (str " / " path)))]]
     [:div {:class "qs-wb-mobile-actions"}
      (icon-button "save" "Save page" [:wb/save] (nil? path) (palette/command-keybinding state "editor/save"))
      [:button {:type "button" :class "qs-wb-icon-button" :title "Page actions"
                :aria-label "Page actions" :data-wb-page-menu true
                :on {:click [:wb/open-page-menu]}}
       (icons/icon "more" {:size 18})]]]))

(defn- sheet-header [title close-action]
  [:div {:class "qs-wb-sheet-header"}
   [:h2 title]
   [:button {:type "button" :class "qs-wb-sheet-close" :title "Close"
             :aria-label "Close" :on {:click close-action}}
    (icons/icon "x" {:size 16})]])

(defn- sheet-action [icon title detail action & [disabled]]
  [:button {:type "button" :class "qs-wb-sheet-action" :disabled (boolean disabled)
            :on {:click action}}
   [:span {:class "qs-wb-sheet-action-icon"} (icons/icon icon {:size 18})]
   [:span {:class "qs-wb-sheet-action-copy"}
    [:strong title]
    (when detail [:span detail])]])

(defn- sheet-layer [close-action & children]
  (into [:div {:class "qs-wb-sheet-layer"}]
        (concat
         [[:div {:class "qs-wb-sheet-backdrop" :on {:click close-action}}]
          (into [:section {:class "qs-wb-sheet" :role "dialog" :aria-modal "true"}]
                children)])))

(defn- render-space-picker [state]
  [:div {:class "qs-wb-space-picker" :role "dialog" :aria-label "Spaces"
         :data-wb-space-picker true}
   [:div {:class "qs-wb-space-picker-title"} "Spaces"]
   (for [space (:spaces state)]
     [:button {:type "button"
               :class (str "qs-wb-space-option" (when (= (:name space) (:space state)) " is-active"))
               :on {:click [:wb/choose-space (:name space)]}}
      [:span (:name space)]
      (when (= (:name space) (:space state))
        (icons/icon "check" {:size 15}))])
   [:button {:type "button" :class "qs-wb-space-option is-muted" :disabled true}
    "Manage spaces…"]])

(defn- render-drawer-footer [state rail?]
  (let [entries [{:id "explorer" :icon "explorer" :title "Explorer"}
                 {:id "search" :icon "search" :title "Search"}
                 {:id "calendar" :icon "calendar" :title "Calendar"}]]
    [:div {:class "qs-wb-drawer-footer"}
     (when-not rail?
       [:div {:class "qs-wb-pane-tabs" :role "tablist" :aria-label "Sidebar views"}
        (for [entry entries]
          [:button {:type "button" :role "tab"
                    :class (str "qs-wb-pane-tab" (when (= (:activity state) (:id entry)) " is-active"))
                    :aria-selected (str (= (:activity state) (:id entry)))
                    :title (:title entry)
                    :data-wb-pane-tab (:id entry)
                    :on {:click [:wb/set-activity (:id entry)]}}
           (icons/icon (:icon entry) {:size 18})])])
     [:div {:class "qs-wb-space-row"}
      [:button {:type "button" :class "qs-wb-space-trigger"
                :data-wb-space-trigger true
                :title "Switch space"
                :on {:click [:wb/toggle-space-picker]}}
       (icons/icon "library" {:size 16})
       [:span (:space state "No space")]
       (icons/icon "chevron-up" {:size 14})]
      [:button {:type "button" :class "qs-wb-settings-button"
                :data-wb-settings true :title "Settings" :aria-label "Settings"
                :on {:click [:wb/open-settings]}}
       (icons/icon "settings" {:size 16})]]
     (when (:space-picker state)
       (list
        [:div {:class "qs-wb-space-picker-backdrop"
               :on {:click [:wb/toggle-space-picker]}}]
        (render-space-picker state)))]))

(defn- render-titlebar [state]
  (let [titlebar (container state :titlebar)
        title-items (items state :titlebar)
        tool-items (toolbar state :titlebar)]
    [:header {:class "qs-wb-titlebar"}
     [:span {:class "qs-wb-brand" :title "Quicksilver"}
      [:img {:class "qs-wb-brand-icon" :src (brand-icon state) :alt ""}]
      "qs"]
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
          (icon-button "panel-left" "Toggle left sidebar" [:wb/toggle-left]
                       false (palette/command-keybinding state "view:toggle-left-sidebar"))
          (icon-button "panel-right" "Toggle right sidebar" [:wb/toggle-right]
                       false (palette/command-keybinding state "view:toggle-right-sidebar"))
          (icon-button "panel-bottom" "Toggle panel" [:wb/toggle-panel]
                       false (palette/command-keybinding state "view:toggle-panel"))
          (icon-button "save" "Save page" [:wb/save] (nil? (:currentPath state))
                       (palette/command-keybinding state "editor/save"))]))]))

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
     (list
      [:textarea {:class "qs-wb-textarea" :value (:text state) :spellcheck "false"
                  :aria-label "Page editor"
                  :on {:input [:wb/update-text :event/target.value]
                       :focus [:wb/set-editing true]
                       :blur [:wb/set-editing false]}}]
      (when (and (:mobile? state) (:editing? state))
        [:div {:class "qs-wb-editor-bar" :role "toolbar" :aria-label "Editor actions"}
         [:span "Editing"]
         [:button {:type "button" :on {:click [:wb/set-editing false]}} "Done"]
         [:button {:type "button" :class "is-primary" :on {:click [:wb/save]}} "Save"]]))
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
     (file-view/render state)
     (revision-view/render state)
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
  [:footer {:class "qs-wb-statusbar"}
   [:span {:class "qs-wb-status-item"} (or (:space state) "—")]
   [:span {:class "qs-wb-status-item qs-wb-status-path"} (or (:currentPath state) "no page")]
   [:span {:class "qs-wb-status-spacer"}]
   (cond
     (:dirty state) [:span {:class "qs-wb-status-item qs-wb-status-dirty"} "unsaved"]
     (:savedAt state) [:span {:class "qs-wb-status-item"} "saved"]
     :else [:span {:class "qs-wb-status-item"} "ready"])
   [:span {:class "qs-wb-mode" :title "Quicksilver product runtime"} "QS"]])

(defn- render-palette [state]
  (let [commands (palette/visible-commands state)
        index (min (max 0 (or (:palette-index state) 0)) (max 0 (dec (count commands))))
        selected (nth commands index nil)
        selected-key (when selected (palette/command-keybinding state selected))]
    [:div {:class "qs-wb-overlay" :role "presentation"
           :on {:click [:wb/palette-close]}}
     [:div {:class "qs-wb-palette" :role "dialog" :aria-modal "true" :aria-label "Command palette"
            :on {:click [:wb/noop]}}
      [:input {:class "qs-wb-palette-input" :type "text" :autofocus true
               :placeholder "Type a command" :value (:palette-query state)
               :aria-label "Command palette"
               :on {:input [:wb/palette-query :event/target.value]
                    :keydown [:wb/palette-key :event/key :event/ctrlKey :event/metaKey]}}]
      [:ul {:class "qs-wb-palette-list"}
       (if (seq commands)
         (for [[item-index command] (map-indexed vector commands)]
           (let [{:keys [namespace name]} (palette/command-parts command)
                 keybinding (palette/command-keybinding state command)]
             [:li
              [:button {:type "button"
                        :class (str "qs-wb-palette-item" (when (= item-index index) " is-active"))
                        :on {:click [:wb/run-command (:id command)]}}
               [:span {:class "qs-wb-palette-copy"}
                [:span {:class "qs-wb-palette-namespace"} (str namespace ": ")]
                [:span {:class "qs-wb-palette-title"} name]]
               (when keybinding
                 [:kbd {:class "qs-wb-palette-key"} keybinding])]]))
         [:li {:class "qs-wb-empty"} "No commands"])]
      [:div {:class "qs-wb-palette-footer"}
       [:button {:type "button" :class "qs-wb-palette-action"
                 :disabled (nil? selected)
                 :on {:click [:wb/palette-add-keybinding]}}
        [:kbd "Ctrl+Enter"]
        (if selected-key "Change keybinding…" "Add keybinding…")]]]]))

(defn- render-drawer [state side open?]
  (let [containers (if (= side "left")
                     (model/drawer-containers state)
                     (model/right-drawer-containers state))
        width (get-in (model/mobile-config state) [:drawer :width] "92%")
        mobile? (:mobile? state)]
    [:div {:class (str "qs-wb-drawer " side
                       (when mobile? " qs-wb-mobile-drawer")
                       (when open? " is-open"))
           :data-wb-drawer side
           :aria-hidden (str (not open?))
           :inert (not open?)
           :style {:--qs-wb-drawer-w width}}
     [:button {:type "button" :class "qs-wb-drawer-close" :title "Close drawer"
               :aria-label "Close drawer"
               :on {:click [:wb/close-drawers]}}
      (icons/icon "x" {:size 14})]
     (if (and mobile? (= side "left"))
       (let [rail? (= :rail (get-in (model/mobile-config state) [:drawer :navigation]))]
         (list
          [:div {:class "qs-wb-drawer-body"}
           (when (and rail? (contains? containers "lhs")) (render-activity state))
           (when (contains? containers "ilhs")
             [:aside {:class "qs-wb-ilhs"} (render-ilhs state)])]
          (render-drawer-footer state rail?)))
       (list
        (when (contains? containers "lhs") (render-activity state))
        (when (contains? containers "ilhs")
          [:aside {:class "qs-wb-ilhs"} (render-ilhs state)])
        (when (contains? containers "rhs") (render-rhs state))))]))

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

(defn- mobile-nav-visible? [state]
  (and (:mobile? state)
       (not (:editing? state))
       (not (:palette state))
       (not (:settings state))
       (not (:create state))
       (not (:more state))
       (not (:page-menu state))
       (not (:objects-inbox state))
       (not (:keybinding-editor state))
       (not (get-in state [:layout :drawer]))
       (not (get-in state [:layout :right-drawer]))))

(defn- render-objects-inbox [state]
  (let [objects (:objects state)
        entries (take 20 (:entries objects))
        stats (:stats objects)]
    (sheet-layer
     [:wb/close-objects]
     (sheet-header "Objects" [:wb/close-objects])
     [:div {:class "qs-wb-objects-inbox" :data-wb-objects-inbox true}
      [:p {:class "qs-wb-muted"}
       (if objects
         (str (get stats :entries 0) " entries · "
              (get stats :pages 0) " pages · "
              (get stats :taxa 0) " taxa · "
              (get stats :frames 0) " frames")
         "Objects are unavailable in this space.")]
      (if (seq entries)
        (into [:ul {:class "qs-wb-objects-list"}]
              (for [entry entries]
                [:li {:class "qs-wb-objects-entry"}
                 [:strong (or (:title entry) "Untitled")]
                 (when-let [text (:text entry)]
                   [:span (:text entry)])]))
        [:div {:class "qs-wb-empty"} "No entries yet."])])))

(defn- render-settings-sheet [state]
  (let [tab (or (:settings state) :space)]
    (sheet-layer
     [:wb/close-settings]
     (sheet-header "Settings" [:wb/close-settings])
     [:div {:class "qs-wb-settings-tabs" :role "tablist"}
      (for [[id label] [[:space "Space"] [:app "App"]]]
        [:button {:type "button" :role "tab"
                  :class (str "qs-wb-settings-tab" (when (= tab id) " is-active"))
                  :aria-selected (str (= tab id))
                  :data-wb-settings-tab (name id)
                  :on {:click [:wb/settings-tab (name id)]}}
         label])]
     (if (= tab :space)
       [:div {:class "qs-wb-settings-section" :data-wb-settings-panel "space"}
        [:h3 (or (:space state) "No space")]
        [:p "Space settings are separate from App settings."]
        [:p {:class "qs-wb-muted"} (str "Pages: " (count (:pages state)))]
        [:button {:type "button" :class "qs-wb-sheet-action"
                  :on {:click [:wb/open-space-picker]}}
         [:span {:class "qs-wb-sheet-action-icon"} (icons/icon "library" {:size 18})]
         [:span {:class "qs-wb-sheet-action-copy"}
          [:strong "Switch space"]
          [:span "Open the space picker"]]
         (icons/icon "chevron-up" {:size 14})]]
       [:div {:class "qs-wb-settings-section" :data-wb-settings-panel "app"}
        [:h3 "App settings"]
        [:p "Navigation, theme and installation are app-level."]
        [:button {:type "button" :class "qs-wb-sheet-action"
                  :on {:click [:wb/toggle-theme]}}
         [:span {:class "qs-wb-sheet-action-icon"} (icons/icon "theme" {:size 18})]
         [:span {:class "qs-wb-sheet-action-copy"}
          [:strong "Toggle theme"]
          [:span (str "Current: " (name (get-in state [:theme :theme/mode] :dark)))]]]
        [:p {:class "qs-wb-muted"} "Command matching" ]
        [:div {:class "qs-wb-choice-row"}
         (for [mode (palette/match-modes)]
           [:button {:type "button"
                     :class (str "qs-wb-choice" (when (= mode (:palette-match state)) " is-active"))
                     :data-wb-match-mode (name mode)
                     :on {:click [:wb/set-palette-match (name mode)]}}
            (name mode)])]
        [:p {:class "qs-wb-muted"} "Install: add this page to your home screen from the browser menu."]]))))

(defn- render-create-sheet [_state]
  (sheet-layer
   [:wb/close-create]
   (sheet-header "Create" [:wb/close-create])
   [:div {:class "qs-wb-sheet-actions"}
    (sheet-action "file-plus" "New page" "Create a Markdown page" [:wb/create-page])
    (sheet-action "plus" "Capture" "Append a time entry to this space" [:wb/capture])]))

(defn- render-more-sheet [state]
  (sheet-layer
   [:wb/close-more]
   (sheet-header "More" [:wb/close-more])
   [:div {:class "qs-wb-sheet-actions"}
    (sheet-action "objects" "Objects inbox" "Open the space's object index" [:wb/open-objects])
    (sheet-action "calendar" "Calendar" "Open the calendar pane" [:wb/open-calendar])
    (sheet-action "panel-right" "Page info" "Open the inspector for this page"
                  [:wb/open-page-info] (nil? (:currentPath state)))]))

(defn- render-page-menu [state]
  (let [path (:currentPath state)]
    (sheet-layer
     [:wb/close-page-menu]
     (sheet-header "Page actions" [:wb/close-page-menu])
     [:div {:class "qs-wb-sheet-actions"}
      (sheet-action "file-text" "Rename" "Rename the current page" [:wb/rename-page] (nil? path))
      (sheet-action "folder" "Move" "Move the current page" [:wb/move-page] (nil? path))
      (sheet-action "file" "Copy link" "Copy the canonical page URL" [:wb/copy-page-link] (nil? path))
      (sheet-action "panel-right" "Page info" "Open the inspector" [:wb/open-page-info] (nil? path))
      (sheet-action "x" "Delete" "Move the current page to trash" [:wb/delete-page] (nil? path))])))

(defn- render-floating-nav [state]
  [:nav {:class "qs-wb-float-nav" :aria-label "Primary navigation"}
   [:button {:type "button" :class (str "qs-wb-float-item" (when (:palette state) " is-active"))
             :data-wb-nav "command" :title "Command palette" :aria-label "Command palette"
             :on {:click [:wb/palette-open]}}
    (icons/icon "command" {:size 19})]
   [:button {:type "button" :class "qs-wb-float-item is-primary"
             :data-wb-nav "create" :title "Create" :aria-label "Create"
             :on {:click [:wb/open-create]}}
    (icons/icon "plus" {:size 22})]
   [:button {:type "button" :class "qs-wb-float-item"
             :data-wb-nav "objects" :title "Objects" :aria-label "Objects"
             :on {:click [:wb/open-objects]}}
    (icons/icon "objects" {:size 19})]
   [:button {:type "button" :class (str "qs-wb-float-item" (when (:more state) " is-active"))
             :data-wb-nav "more" :title "More" :aria-label "More"
             :on {:click [:wb/open-more]}}
    (icons/icon "more" {:size 19})]])

(defn- render-keybinding-editor [state]
  (let [editor (:keybinding-editor state)
        command {:id (:id editor) :title (:title editor)}
        {:keys [namespace name]} (palette/command-parts command)
        draft (:draft editor)]
    (sheet-layer
     [:wb/keybinding-close]
     (sheet-header "Add keybinding" [:wb/keybinding-close])
     [:div {:class "qs-wb-keybinding-editor" :data-wb-keybinding-editor true}
      [:p [:strong (str namespace ": ")] name]
      [:div {:class "qs-wb-keybinding-capture"}
       [:span {:class "qs-wb-muted"} "Press a key combination"]
       [:kbd (if draft (palette/display-key draft) "…")]]
      (when (:conflict editor)
        [:p {:class "qs-wb-keybinding-warning" :role "alert"}
         (str "Already bound to " (:conflict editor) ". Choose another key or clear it first.")])
      (when (:error editor)
        [:p {:class "qs-wb-keybinding-warning" :role "alert"} (:error editor)])
      [:p {:class "qs-wb-muted"} "Stored as EDN in this browser and assembled at runtime. Chords use space: Ctrl+K Ctrl+S."]
      [:div {:class "qs-wb-sheet-actions qs-wb-keybinding-actions"}
       [:button {:type "button" :class "qs-wb-sheet-action"
                 :on {:click [:wb/keybinding-clear]}} "Clear"]
       [:button {:type "button" :class "qs-wb-sheet-action"
                 :disabled (or (nil? draft) (some? (:conflict editor)))
                 :on {:click [:wb/keybinding-save]}} "Save"]
       [:button {:type "button" :class "qs-wb-sheet-action"
                 :on {:click [:wb/keybinding-close]}} "Cancel"]]])))

(defn render-app [state]
  (let [mobile? (:mobile? state)]
    [:div {:class (str "qs-wb" (when mobile? " is-mobile"))
           :style (model/layout-style (:layout state))
           :data-qs-workbench true}
     (if mobile? (render-mobile-titlebar state) (render-titlebar state))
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
     (when-not mobile? (render-statusbar state))
     (when (mobile-nav-visible? state) (render-floating-nav state))
     (when (:palette state) (render-palette state))
     (when (and mobile? (:objects-inbox state)) (render-objects-inbox state))
     (when (and mobile? (:settings state)) (render-settings-sheet state))
     (when (and mobile? (:create state)) (render-create-sheet state))
     (when (and mobile? (:more state)) (render-more-sheet state))
     (when (and mobile? (:page-menu state)) (render-page-menu state))
     (when (:keybinding-editor state) (render-keybinding-editor state))
     (when (:loading state) [:div {:class "qs-wb-loading" :aria-label "Loading"}])
     (when-let [error (:error state)]
       [:div {:class "qs-wb-error"} [:span error]
        [:button {:type "button" :on {:click [:wb/dismiss-error]}} "dismiss"]])]))
