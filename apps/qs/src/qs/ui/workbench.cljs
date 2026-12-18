(ns qs.ui.workbench
  "Data-connected declarative Workbench consuming QS navigation and command APIs,
   plus read-only v1 requests from opt-in Inspector sections."
  (:require [clojure.string :as str]
            [clojure.walk :as walk]
            [cljs.reader :as reader]
            [replicant.dom :as r]
            [qs.ui.design :as design]
            [qs.runtime.nexus :as runtime-nexus]
            [qs.ui.design.resources :as design-data]
            [qs.ui.scheduler :as scheduler]
            [qs.workbench-palette :as palette]
            [qs.ui.workbench.file-inspector :as file-inspector]
            [qs.ui.workbench.file-observation :as file-observation]
            [qs.ui.workbench.revision-inspector :as revision-inspector]
            [qs.ui.workbench.revision :as revision]
            [qs.ui.workbench.http :as http]
            [qs.ui.workbench.model :as model]
            [qs.ui.workbench.task-inspector :as task-inspector]
            [qs.ui.workbench.view :as view]))

(defonce ^:private current (atom nil))

(defn- now-string []
  (.toLocaleTimeString (js/Date.) "ko-KR" #js {:hour12 false}))

(defn- log! [app message]
  (swap! (:state app) update :logs
         (fn [logs] (vec (take 50 (cons {:at (now-string) :message (str message)} logs))))))

(defn- render! [{:keys [root state]}]
  (r/render root (view/render-app @state))
  ;; Focus after Replicant has mounted the palette. Focusing before the render
  ;; loses focus when the input node is replaced.
  (when (:palette @state)
    (when-let [input (.querySelector root ".qs-wb-palette-input")]
      (when-not (= input (.-activeElement js/document))
        (.focus input)))))

(defn- request-render! [{:keys [state scheduler]}]
  (when (get-in @state [:task-inspector :open?])
    (swap! state task-inspector/dismiss-hidden))
  (when (:file-inspector @state)
    (swap! state file-observation/keep-current))
  ((:request! scheduler)))

(defn- update! [app f & args]
  (apply swap! (:state app) f args)
  (request-render! app))

(defn- read-layout []
  (let [parse-json (fn [raw]
                     (try
                       (let [value (js->clj (js/JSON.parse raw) :keywordize-keys true)]
                         (if (map? value) value {}))
                       (catch :default _ {})))]
    (try
      (if-let [raw (js/localStorage.getItem "qs-runtime-layout")]
        (try
          (let [value (reader/read-string raw)]
            (if (and (map? value) (every? keyword? (keys value)))
              value
              (parse-json raw)))
          (catch :default _ (parse-json raw)))
        {})
      (catch :default _ {}))))

(defn- read-keybindings []
  (let [parse-json (fn [raw]
                     (try
                       (let [value (js->clj (js/JSON.parse raw))]
                         (if (map? value) value {}))
                       (catch :default _ {})))]
    (try
      (if-let [raw (js/localStorage.getItem "qs-runtime-keybindings")]
        (try
          (let [value (reader/read-string raw)]
            (if (map? value) value (parse-json raw)))
          (catch :default _ (parse-json raw)))
        {})
      (catch :default _ {}))))

(defn- persist-keybindings! [app]
  (try
    (js/localStorage.setItem "qs-runtime-keybindings"
                             (pr-str (:keybindings @(:state app))))
    (catch :default _ nil)))

(defn- read-palette-match []
  (try
    (let [value (some-> (js/localStorage.getItem "qs-runtime-palette-match")
                        reader/read-string)]
      (if (keyword? value) value :substring))
    (catch :default _ :substring)))

(defn- persist-palette-match! [app]
  (try
    (js/localStorage.setItem "qs-runtime-palette-match"
                             (pr-str (:palette-match @(:state app))))
    (catch :default _ nil)))

(defn- persist-layout! [app]
  (try
    (js/localStorage.setItem "qs-runtime-layout"
                             (pr-str (get-in @(:state app) [:layout])))
    (catch :default _ nil)))

(defn- mobile-layout? [state]
  (let [breakpoint (or (:breakpoint (model/mobile-config state)) 768)
        by-viewport (and (exists? js/matchMedia)
                         (.-matches (js/matchMedia (str "(max-width: " breakpoint "px)"))))
        ua (or (.-userAgent js/navigator) "")]
    (boolean (or by-viewport (re-find #"Mobi|Android" ua)))))

(defn- toggle-drawer! [app side]
  (let [key (if (= side :right) :right-drawer :drawer)
        other (if (= key :drawer) :right-drawer :drawer)
        open? (not (get-in @(:state app) [:layout key]))]
    (swap! (:state app) (fn [state]
                          (-> state
                              (assoc-in [:layout key] open?)
                              (assoc-in [:layout other] false))))
    (request-render! app)))

(defn- close-drawers! [app]
  (update! app (fn [state]
                 (-> state
                     (assoc :space-picker false)
                     (assoc-in [:layout :drawer] false)
                     (assoc-in [:layout :right-drawer] false)))))

(defn- apply-theme! [app]
  (try
    (let [{:keys [css constraints]} (design/compile-design
                                     design-data/tokens
                                     design-data/recipes
                                     design-data/theme
                                     (:theme @(:state app)))]
      (when-not (every? :pass? constraints)
        (log! app "design: contrast constraint warning"))
      (set! (.-textContent (:style app)) css))
    (catch :default error
      (log! app (str "theme failed: " (or (ex-message error) error))))))

(defn- command-meta [state id]
  (some #(when (= id (:id %)) %) (get-in state [:workbench :commands])))

(defn- command-context [state]
  {:space (:space state)
   :path (:currentPath state)
   :text (:text state)
   :client "runtime"
   :zone (try (.. (js/Intl.DateTimeFormat.) resolvedOptions -timeZone) (catch :default _ "UTC"))
   :dirty (:dirty state)
   :push true})

(defn- revision-surface! [app effect action]
  (let [state (:state app)
        {:keys [space path]} effect]
    (when (and (= space (:space @state))
               (or (nil? path) (= path (:currentPath @state))))
      (swap! state (fn [snapshot]
                     (cond-> (assoc-in snapshot [:layout :right?] true)
                       (:mobile? snapshot) (assoc-in [:layout :right-drawer] true))))
      (request-render! app)
      (if (= action :init)
        (revision-inspector/init! state #(request-render! app)
                                  (keyword (or (:mode effect) "manual")))
        (revision-inspector/dispatch! state #(request-render! app) action)))))

(defn- apply-effects! [app effects]
  (doseq [effect effects]
    (case (:effect effect)
      "store/patch"
      (let [patch (:value effect)]
        (swap! (:state app)
               (fn [state]
                 (let [next (-> (model/merge-patch state patch)
                                (assoc :loading false :error nil)
                                (assoc :mobile? (mobile-layout? (model/merge-patch state patch))))]
                   (revision/keep-current
                    (file-observation/keep-current
                     (cond-> next
                       (not= (:space state) (:space next)) task-inspector/invalidate
                       (or (contains? patch :space) (contains? patch :currentPath))
                       (-> (assoc :editing? false)
                           (assoc-in [:layout :drawer] false)
                           (assoc-in [:layout :right-drawer] false))))))))
        (when (:workbench patch)
          (swap! (:state app) update :panel-tab #(or % "overview"))))

      "history/push"
      (when-let [url (:url effect)]
        (when (not= url (.. js/window -location -pathname))
          (.pushState (.-history js/window) nil "" url)))

      "history/replace"
      (when-let [url (:url effect)]
        (when (not= url (.. js/window -location -pathname))
          (.replaceState (.-history js/window) nil "" url)))

      "overlay/open"
      (let [target (:view effect)]
        (cond
          (= target "command-palette")
          (swap! (:state app) assoc :palette true :palette-query "" :palette-index 0)

          (= target "objects-inbox")
          (swap! (:state app) assoc :objects-inbox true :palette false)

          :else
          (do (swap! (:state app) assoc :palette false)
              (log! app (str "overlay not implemented: " target)))))

      "overlay/close"
      (swap! (:state app) assoc :palette false :objects-inbox false)

      "view/toggle"
      (let [target (:target effect)]
        (if (:mobile? @(:state app))
          (case target
            "left" (toggle-drawer! app :left)
            "right" (toggle-drawer! app :right)
            "panel" (log! app "panel is hidden on mobile")
            (log! app (str "unknown view target: " target)))
          (do
            (case target
              "left" (update! app update-in [:layout :left?] not)
              "right" (update! app update-in [:layout :right?] not)
              "panel" (update! app update-in [:layout :panel?] not)
              (log! app (str "unknown view target: " target)))
            (persist-layout! app))))

      "theme/toggle"
      (let [mode (get-in @(:state app) [:theme :theme/mode])]
        (swap! (:state app) assoc-in [:theme :theme/mode] (if (= mode :dark) :light :dark))
        (apply-theme! app))

      "save/applied"
      (let [{:keys [space path text savedAt]} effect
            state @(:state app)]
        (when (and (= space (:space state)) (= path (:currentPath state)))
          (swap! (:state app) assoc :savedText (or text "")
                 :dirty (not= (:text state) (or text "")) :savedAt savedAt)))

      "revision/load"
      (revision-surface! app effect :load)

      "revision/diff"
      (revision-surface! app effect :diff)

      "revision/init"
      (revision-surface! app effect :init)

      "revision/snapshot"
      (revision-surface! app effect :snapshot)

      "notify"
      (log! app (:message effect))

      "developer/open-browser-devtools"
      (log! app "browser DevTools is not available from the runtime")

      "developer/toggle-devtools"
      (log! app "Quicksilver inspector is not implemented in the runtime")

      (log! app (str "unhandled effect: " (:effect effect)))))
  (request-render! app))

(defn- execute! [app id args & [extra-context]]
  (let [state @(:state app)
        command (command-meta state id)]
    (if-not command
      (do (log! app (str "unknown command: " id)) (request-render! app))
      (-> (http/command id args (merge (command-context state) extra-context))
          (.then (fn [result]
                   (if (:ok result)
                     (apply-effects! app (:effects result))
                     (do (log! app (str "command failed: " (or (:error result) id)))
                         (swap! (:state app) assoc :error (or (:error result) (str "command failed: " id)))
                         (request-render! app)))))
          (.catch (fn [error]
                    (log! app (str "command error: " (or (ex-message error) error)))
                    (swap! (:state app) assoc :error (or (ex-message error) (str error)))
                    (request-render! app)))))))

(defn- save! [app]
  (let [{:keys [space currentPath text dirty]} @(:state app)]
    (if-not currentPath
      (do (log! app "nothing to save") (request-render! app))
      (execute! app "editor/save" {:space space :path currentPath :text text}
                {:push false}))))

(defn- open-page! [app path]
  (let [{:keys [space dirty]} @(:state app)]
    (if (and dirty (not (js/confirm "저장하지 않은 변경이 있습니다. 이동할까요?")))
      (do (log! app "navigation cancelled: unsaved changes") (request-render! app))
      (execute! app "navigation/open-page" {:space space :path path} {:push true}))))

(defn- try-switch! [app candidates path push? allow-fallback?]
  (if-let [space (first candidates)]
    (do
      (swap! (:state app) (fn [state]
                            (cond-> (assoc state :loading true :error nil)
                              (not= space (:space state)) task-inspector/invalidate)))
      (request-render! app)
      (-> (http/command "navigation/switch-space" {:space space :path path} {:push push?})
          (.then
           (fn [result]
             (if (:ok result)
               (let [patch (some #(when (= "store/patch" (:effect %)) (:value %)) (:effects result))
                     empty? (empty? (:pages patch))]
                 (if (and allow-fallback? empty? (seq (rest candidates)))
                   (try-switch! app (rest candidates) path push? allow-fallback?)
                   (do (apply-effects! app (:effects result))
                       (swap! (:state app) assoc :loading false :error nil)
                       (request-render! app))))
               (if (and allow-fallback? (seq (rest candidates)))
                 (try-switch! app (rest candidates) path push? allow-fallback?)
                 (do (swap! (:state app) assoc :loading false
                            :error (or (:error result) (str "cannot switch to " space)))
                     (log! app (str "switch failed: " (or (:error result) space)))
                     (request-render! app))))))
          (.catch (fn [error]
                    (if (and allow-fallback? (seq (rest candidates)))
                      (try-switch! app (rest candidates) path push? allow-fallback?)
                      (do (swap! (:state app) assoc :loading false
                                 :error (or (ex-message error) (str error)))
                          (log! app (str "switch error: " (or (ex-message error) error)))
                          (request-render! app)))))))
    (do (swap! (:state app) assoc :loading false :error "no usable space")
        (request-render! app))))

(defn- bootstrap! [app]
  (-> (http/list-spaces)
      (.then (fn [catalog]
               (let [spaces (vec (:spaces catalog))
                     route (model/parse-route (.. js/window -location -pathname) spaces)
                     default (:default catalog)
                     names (map :name spaces)
                     candidates (vec (distinct (concat (when route [(:space route)])
                                                       (when (some #{default} names) [default])
                                                       names)))]
                 (swap! (:state app) assoc :spaces spaces)
                 (request-render! app)
                 (try-switch! app candidates (:path route) false true))))
      (.catch (fn [error]
                (swap! (:state app) assoc :loading false :error (or (ex-message error) (str error)))
                (log! app (str "spaces failed: " (or (ex-message error) error)))
                (request-render! app)))))

(defn- switch-space! [app space]
  (let [{:keys [dirty]} @(:state app)]
    (if (and dirty (not (js/confirm "저장하지 않은 변경이 있습니다. 이동할까요?")))
      (do (log! app "switch cancelled: unsaved changes") (request-render! app))
      (try-switch! app [space] nil true false))))

(defn- back! [app]
  (if (pos? (.. js/window -history -length))
    (.back (.-history js/window))
    (close-drawers! app)))

(defn- choose-space! [app space]
  (update! app (fn [state]
                 (-> state
                     (assoc :space-picker false :settings nil :create false
                            :more false :page-menu false :editing? false)
                     (assoc-in [:layout :drawer] false)
                     (assoc-in [:layout :right-drawer] false))))
  (switch-space! app space))

(defn- open-objects! [app]
  (update! app (fn [state]
                 (-> state
                     (assoc :more false :page-menu false :create false :editing? false)
                     (assoc-in [:layout :drawer] false)
                     (assoc-in [:layout :right-drawer] false))))
  (execute! app "objects/open-inbox" {}))

(defn- open-calendar! [app]
  (update! app (fn [state]
                 (-> state
                     (assoc :activity "calendar" :filter "" :more false
                            :page-menu false :create false)
                     (assoc-in [:layout :drawer] true)
                     (assoc-in [:layout :right-drawer] false)))))

(defn- open-page-info! [app]
  (update! app (fn [state]
                 (-> state
                     (assoc :page-menu false :create false :more false)
                     (assoc-in [:layout :right-drawer] true)
                     (assoc-in [:layout :drawer] false)))))

(defn- create-page! [app]
  (let [{:keys [space]} @(:state app)
        name (when space (js/prompt "New page name"))]
    (when (and space (string? name) (not (str/blank? name)))
      (update! app assoc :create false :editing? false)
      (execute! app "file:new-file" {:space space :name name}))))

(defn- capture! [app]
  (let [{:keys [space]} @(:state app)
        text (when space (js/prompt "Capture"))]
    (when (and space (string? text) (not (str/blank? text)))
      (update! app assoc :create false :editing? false)
      (execute! app "objects/capture" {:space space :text text}))))

(defn- rename-page! [app]
  (let [{:keys [space currentPath]} @(:state app)
        name (when currentPath (js/prompt "Rename page" (last (str/split currentPath #"/"))))]
    (when (and currentPath (string? name) (not (str/blank? name)))
      (update! app assoc :page-menu false)
      (execute! app "file:rename" {:space space :path currentPath :name name}))))

(defn- move-page! [app]
  (let [{:keys [space currentPath]} @(:state app)
        target (when currentPath (js/prompt "Move page to folder" ""))]
    (when (and currentPath (string? target))
      (update! app assoc :page-menu false)
      (execute! app "file:move" {:space space :path currentPath :targetDir target}))))

(defn- delete-page! [app]
  (let [{:keys [space currentPath]} @(:state app)]
    (when (and currentPath (js/confirm (str "Move " currentPath " to trash?")))
      (update! app assoc :page-menu false)
      (execute! app "file:delete" {:space space :path currentPath :confirm true}))))

(defn- copy-page-link! [app]
  (let [{:keys [space currentPath]} @(:state app)
        url (when currentPath
              (str "/s/" (js/encodeURIComponent space) "/"
                   (str/join "/" (map js/encodeURIComponent (str/split currentPath #"/")))))]
    (when (and url (exists? js/navigator.clipboard))
      (-> (.writeText js/navigator.clipboard url)
          (.then (fn [_] (log! app (str "copied " url))))
          (.catch (fn [error] (log! app (str "copy failed: " (or (ex-message error) error)))))))
    (update! app assoc :page-menu false)))

(defn- toggle-theme! [app]
  (let [mode (get-in @(:state app) [:theme :theme/mode])]
    (swap! (:state app) assoc-in [:theme :theme/mode] (if (= mode :dark) :light :dark))
    (apply-theme! app)
    (request-render! app)))

(defn- event-keybinding [event]
  (let [key (.-key event)]
    (when-not (contains? #{"Control" "Shift" "Alt" "Meta"} key)
      (str (when (.-ctrlKey event) "Ctrl-")
           (when (.-metaKey event) "Meta-")
           (when (.-altKey event) "Alt-")
           (when (.-shiftKey event) "Shift-")
           (if (= " " key) "Space" key)))))

(defn- open-keybinding-editor! [app command]
  (update! app assoc :palette false :chord nil
           :keybinding-editor {:id (:id command)
                               :title (:title command)
                               :namespace (:namespace (palette/command-parts command))
                               :draft (get (:keybindings @(:state app)) (:id command))
                               :conflict nil
                               :error nil}))

(defn- update-keybinding-draft! [app key]
  (let [state @(:state app)
        id (get-in state [:keybinding-editor :id])
        conflicts (palette/binding-conflicts state key id)]
    (update! app assoc-in [:keybinding-editor :draft] key)
    (update! app assoc-in [:keybinding-editor :conflict] (first conflicts))))

(defn- palette-add-keybinding! [app]
  (let [state @(:state app)
        commands (palette/visible-commands state)
        index (min (max 0 (or (:palette-index state) 0)) (max 0 (dec (count commands))))]
    (when-let [command (nth commands index nil)]
      (open-keybinding-editor! app command))))

(defn- palette-key! [app key ctrl? meta?]
  (let [state @(:state app)
        commands (palette/visible-commands state)
        index (min (max 0 (or (:palette-index state) 0)) (max 0 (dec (count commands))))]
    (case key
      "Escape" (update! app assoc :palette false)
      "ArrowDown" (update! app assoc :palette-index (min (max 0 (dec (count commands))) (inc index)))
      "ArrowUp" (update! app assoc :palette-index (max 0 (dec index)))
      "Enter" (when-let [command (nth commands index nil)]
                (if (or ctrl? meta?)
                  (open-keybinding-editor! app command)
                  (do (update! app assoc :palette false)
                      (execute! app (:id command) {}))))
      nil)))

(defn- open-palette! [app]
  (update! app assoc :palette true :palette-query "" :palette-index 0 :chord nil)
  (js/setTimeout
   (fn []
     (when-let [input (.querySelector (:root app) ".qs-wb-palette-input")]
       (.focus input)))
   0))

(defn- resize! [app kind event]
  (let [start (if (= kind "ilhs") (.-clientX event) (.-clientY event))
        initial (if (= kind "ilhs")
                  (get-in @(:state app) [:layout :ilhs])
                  (get-in @(:state app) [:layout :bhs]))
        move (fn [move-event]
               (let [raw (if (= kind "ilhs")
                           (- (.-clientX move-event) start)
                           (- start (.-clientY move-event)))
                     next-value (if (= kind "ilhs")
                                  (min 520 (max 180 (js/Math.round (+ initial raw))))
                                  (min 560 (max 96 (js/Math.round (+ initial raw)))))]
                 (if (= kind "ilhs")
                   (swap! (:state app) assoc-in [:layout :ilhs] next-value)
                   (swap! (:state app) assoc-in [:layout :bhs] next-value))
                 (request-render! app)))
        up (fn up [_]
             (.removeEventListener js/window "pointermove" move)
             (.removeEventListener js/window "pointerup" up)
             (persist-layout! app))]
    (.addEventListener js/window "pointermove" move)
    (.addEventListener js/window "pointerup" up)))

(defn- chrome-target? [event]
  (let [target (.-target event)]
    (boolean
     (and target
          (some? (.-closest target))
          (some? (.closest target ".qs-wb-titlebar, .qs-wb-drawer, .qs-wb-float-nav, .qs-wb-sheet-layer"))))))

(defn- mobile-overlay? [state]
  (boolean (or (:palette state) (:settings state) (:create state)
               (:more state) (:page-menu state) (:objects-inbox state))))

(defn- complete-swipe! [app gesture x y]
  (let [state @(:state app)
        config (model/mobile-config state)
        edge (or (get-in config [:drawer :edge-width]) 32)
        width (.-innerWidth js/window)
        action (model/edge-swipe-end gesture x y
                                     (:mobile? state) edge width
                                     (get-in state [:layout :drawer])
                                     (get-in state [:layout :right-drawer]))]
    (case action
      :open-left (swap! (:state app) #(-> % (assoc-in [:layout :drawer] true)
                                           (assoc-in [:layout :right-drawer] false)))
      :close-left (swap! (:state app) assoc-in [:layout :drawer] false)
      :open-right (swap! (:state app) #(-> % (assoc-in [:layout :right-drawer] true)
                                            (assoc-in [:layout :drawer] false)))
      :close-right (swap! (:state app) assoc-in [:layout :right-drawer] false)
      nil)
    (request-render! app)))

(defn- start-swipe! [app event]
  (when (not= "touch" (.-pointerType event))
    (let [state @(:state app)
          config (model/mobile-config state)
          drawer (:drawer config)
          edge (or (:edge-width drawer) 32)
          width (.-innerWidth js/window)
          open? (or (get-in state [:layout :drawer]) (get-in state [:layout :right-drawer]))
          gesture (when (or (nil? (.-button event)) (zero? (.-button event)))
                    (model/edge-swipe-start (.-clientX event) (.-clientY event) (:mobile? state)
                                            (mobile-overlay? state) edge width open?))]
      (reset! (:gesture app) gesture)
      ;; Do not steal clicks from top/drawer/nav chrome. A gesture starting in
      ;; the editor near an edge does suppress text selection until pointerup.
      (when (and gesture (not (chrome-target? event)))
        (.preventDefault event)
        (.add (.-classList (.-body js/document)) "qs-wb-swiping")))))

(defn- end-swipe! [app event]
  (when (not= "touch" (.-pointerType event))
    (.remove (.-classList (.-body js/document)) "qs-wb-swiping")
    (when-let [gesture @(:gesture app)]
      (reset! (:gesture app) nil)
      (complete-swipe! app gesture (.-clientX event) (.-clientY event)))))

;; Touch events need a non-passive listener: iOS/Android may cancel the pointer
;; stream when a horizontal gesture begins in the editor. We handle touch
;; separately and keep pointer gestures for mouse/stylus.
(defn- start-touch-swipe! [app event]
  (when (= 1 (.-length (.-touches event)))
    (let [touch (aget (.-touches event) 0)
          state @(:state app)
          config (model/mobile-config state)
          edge (or (get-in config [:drawer :edge-width]) 32)
          width (.-innerWidth js/window)
          open? (or (get-in state [:layout :drawer]) (get-in state [:layout :right-drawer]))
          gesture (model/edge-swipe-start (.-clientX touch) (.-clientY touch) (:mobile? state)
                                          (mobile-overlay? state) edge width open?)]
      (reset! (:gesture app) gesture)
      (when (and gesture (not (chrome-target? event)))
        (.preventDefault event)
        (.add (.-classList (.-body js/document)) "qs-wb-swiping")))))

(defn- move-touch-swipe! [app event]
  (when @(:gesture app)
    (.preventDefault event)))

(defn- end-touch-swipe! [app event]
  (.remove (.-classList (.-body js/document)) "qs-wb-swiping")
  (when-let [gesture @(:gesture app)]
    (reset! (:gesture app) nil)
    (when-let [touch (aget (.-changedTouches event) 0)]
      (complete-swipe! app gesture (.-clientX touch) (.-clientY touch)))))

(defn- cancel-swipe! [app]
  (.remove (.-classList (.-body js/document)) "qs-wb-swiping")
  (reset! (:gesture app) nil))

(defn- on-resize [app]
  (let [mobile? (mobile-layout? @(:state app))]
    (when (not= mobile? (:mobile? @(:state app)))
      (swap! (:state app) assoc :mobile? mobile?)
      (request-render! app))))

(defn- event-value [event value]
  (case value
    :event/key (.-key event)
    :event/target.value (.. event -target -value)
    :event/ctrlKey (.-ctrlKey event)
    :event/metaKey (.-metaKey event)
    :event/shiftKey (.-shiftKey event)
    :event/altKey (.-altKey event)
    :event/clientX (.-clientX event)
    :event/clientY (.-clientY event)
    value))

(defn- resolve-action [event action]
  (walk/postwalk #(event-value event %) action))

(declare save-keybinding! clear-keybinding!)

(defn- dom-dispatch! [app event action]
  (let [dom-event (or (:replicant/dom-event event) event)
        action (resolve-action dom-event action)
        [op & args] action]
    (case op
      :wb/task (do (when (= "submit" (.-type dom-event)) (.preventDefault dom-event))
                   (task-inspector/dispatch! (:state app) #(request-render! app) (first args) (second args)))
      :wb/file-observation (file-inspector/dispatch! (:state app) #(request-render! app) (first args))
      :wb/revision (revision-inspector/dispatch! (:state app) #(request-render! app) (first args))
      :wb/back (back! app)
      :wb/switch-space (switch-space! app (first args))
      :wb/choose-space (choose-space! app (first args))
      :wb/toggle-space-picker (update! app update :space-picker not)
      :wb/open-settings (update! app assoc :settings :space :space-picker false
                                 :create false :more false :page-menu false)
      :wb/open-space-picker (update! app assoc :settings nil :space-picker true)
      :wb/settings-tab (update! app assoc :settings (keyword (first args)))
      :wb/close-settings (update! app assoc :settings nil)
      :wb/open-create (update! app assoc :create true :space-picker false
                               :settings nil :more false :page-menu false)
      :wb/close-create (update! app assoc :create false)
      :wb/open-more (update! app assoc :more true :space-picker false
                             :settings nil :create false :page-menu false)
      :wb/close-more (update! app assoc :more false)
      :wb/open-page-menu (update! app assoc :page-menu true :space-picker false)
      :wb/close-page-menu (update! app assoc :page-menu false)
      :wb/open-objects (open-objects! app)
      :wb/close-objects (update! app assoc :objects-inbox false)
      :wb/open-calendar (open-calendar! app)
      :wb/open-page-info (open-page-info! app)
      :wb/create-page (create-page! app)
      :wb/capture (capture! app)
      :wb/rename-page (rename-page! app)
      :wb/move-page (move-page! app)
      :wb/delete-page (delete-page! app)
      :wb/copy-page-link (copy-page-link! app)
      :wb/toggle-theme (toggle-theme! app)
      :wb/set-editing (update! app assoc :editing? (boolean (first args)))
      :wb/open-page (open-page! app (first args))
      :wb/toggle-folder (update! app update :collapsed
                                 (fn [collapsed]
                                   (if (contains? collapsed (first args))
                                     (disj collapsed (first args))
                                     (conj collapsed (first args)))))
      :wb/update-text (update! app (fn [state]
                                     (let [text (or (first args) "")]
                                       (assoc state :text text :dirty (not= text (:savedText state))))))
      :wb/filter (update! app assoc :filter (or (first args) ""))
      :wb/save (save! app)
      :wb/toggle-left (do (update! app update-in [:layout :left?] not) (persist-layout! app))
      :wb/toggle-right (do (update! app update-in [:layout :right?] not) (persist-layout! app))
      :wb/toggle-panel (do (update! app update-in [:layout :panel?] not) (persist-layout! app))
      :wb/set-activity (update! app (fn [state]
                                      (cond-> (assoc state :activity (first args) :filter "")
                                        (:mobile? state) (assoc-in [:layout :drawer] true)
                                        (:mobile? state) (assoc-in [:layout :right-drawer] false))))
      :wb/set-panel-tab (update! app assoc :panel-tab (first args))
      :wb/toggle-drawer (toggle-drawer! app (keyword (first args)))
      :wb/close-drawers (close-drawers! app)
      :wb/palette-add-keybinding (palette-add-keybinding! app)
      :wb/set-palette-match (do (update! app assoc :palette-match (keyword (first args)))
                                (persist-palette-match! app))
      :wb/keybinding-save (save-keybinding! app)
      :wb/keybinding-clear (clear-keybinding! app)
      :wb/keybinding-close (update! app assoc :keybinding-editor nil)
      :wb/palette-open (open-palette! app)
      :wb/palette-close (update! app assoc :palette false)
      :wb/palette-query (update! app assoc :palette-query (or (first args) "") :palette-index 0)
      :wb/palette-key (palette-key! app (first args) (second args) (nth args 2))
      :wb/run-command (do (update! app assoc :palette false)
                          (execute! app (first args) {}))
      :wb/resize-start (resize! app (first args) dom-event)
      :wb/dismiss-error (update! app assoc :error nil)
      :wb/noop (.stopPropagation dom-event)
      (do (log! app (str "unhandled action: " (pr-str action)))
          (request-render! app)))))

(defn- save-keybinding! [app]
  (when-let [editor (:keybinding-editor @(:state app))]
    (when-let [key (not-empty (:draft editor))]
      (let [conflicts (palette/binding-conflicts @(:state app) key (:id editor))]
        (if (seq conflicts)
          (update! app assoc-in [:keybinding-editor :conflict] (first conflicts))
          (do
            (swap! (:state app) assoc-in [:keybindings (:id editor)] key)
            (persist-keybindings! app)
            (update! app assoc :keybinding-editor nil)))))))

(defn- clear-keybinding! [app]
  (when-let [editor (:keybinding-editor @(:state app))]
    (swap! (:state app) update :keybindings dissoc (:id editor))
    (persist-keybindings! app)
    (update! app assoc :keybinding-editor nil)))

(defn- on-keydown [app event]
  (let [state @(:state app)
        mod (or (.-ctrlKey event) (.-metaKey event))]
    (cond
      (:keybinding-editor state)
      (if (= "Escape" (.-key event))
        (do (.preventDefault event) (update! app assoc :keybinding-editor nil))
        (when-let [key (event-keybinding event)]
          (.preventDefault event)
          (update-keybinding-draft! app key)))

      (and mod (= "s" (str/lower-case (.-key event)))) (do (.preventDefault event) (save! app))
      (and mod (contains? #{"?" "/"} (.-key event))) (do (.preventDefault event) (open-palette! app))
      (= "Escape" (.-key event))
      (cond
        (:palette state) (do (.preventDefault event) (update! app assoc :palette false))
        (:objects-inbox state) (do (.preventDefault event) (update! app assoc :objects-inbox false))
        (:settings state) (do (.preventDefault event) (update! app assoc :settings nil))
        (:create state) (do (.preventDefault event) (update! app assoc :create false))
        (:more state) (do (.preventDefault event) (update! app assoc :more false))
        (:page-menu state) (do (.preventDefault event) (update! app assoc :page-menu false))
        (or (get-in state [:layout :drawer])
            (get-in state [:layout :right-drawer])) (close-drawers! app)
        :else nil)
      :else
      (let [target (.-target event)
            editing? (boolean
                      (and target
                           (or (true? (.-isContentEditable target))
                               (contains? #{"INPUT" "TEXTAREA" "SELECT"} (.-tagName target)))))
            key (some-> (event-keybinding event) palette/display-key)
            step (when (and key (not (:palette state)) (not (:keybinding-editor state))
                            (or (not editing?) mod))
                   (palette/chord-step (:keybindings state) (:chord state) key (.now js/Date)))]
        (case (:action step)
          :execute (do (.preventDefault event)
                       (update! app assoc :chord nil)
                       (execute! app (:command step) {}))
          :pending (do (.preventDefault event)
                       (update! app assoc :chord (:pending step)))
          :none (when (:chord state)
                  (update! app assoc :chord nil))
          nil)))))

(defn- on-popstate [app]
  (let [spaces (:spaces @(:state app))
        route (model/parse-route (.. js/window -location -pathname) spaces)]
    (if route
      (try-switch! app [(:space route)] (:path route) false false)
      (try-switch! app [(:space @(:state app))] nil false false))))

(defn- destroy! [{:keys [scheduler root style listeners state]}]
  (swap! state #(-> % task-inspector/invalidate (dissoc :file-inspector :revision-inspector)))
  ((:stop! scheduler))
  (doseq [[target event handler options] listeners]
    (.removeEventListener target event handler options))
  (r/unmount root)
  (.remove style))

(def ^:private nexus-actions
  [:wb/back :wb/capture :wb/choose-space :wb/close-create :wb/close-drawers
   :wb/close-more :wb/close-page-menu :wb/close-settings :wb/copy-page-link
   :wb/create-page :wb/delete-page :wb/dismiss-error :wb/file-observation :wb/revision :wb/filter :wb/keybinding-clear
   :wb/keybinding-close :wb/keybinding-save :wb/move-page
   :wb/close-objects :wb/noop :wb/open-calendar :wb/open-create :wb/open-more :wb/open-objects
   :wb/open-page :wb/open-page-info :wb/open-page-menu :wb/open-settings
   :wb/open-space-picker :wb/palette-add-keybinding :wb/palette-close :wb/palette-key
   :wb/palette-open :wb/palette-query :wb/rename-page :wb/resize-start
   :wb/run-command :wb/save :wb/set-activity :wb/set-editing :wb/set-panel-tab
   :wb/set-palette-match :wb/settings-tab :wb/switch-space :wb/task :wb/toggle-drawer :wb/toggle-folder
   :wb/toggle-left :wb/toggle-panel :wb/toggle-right :wb/toggle-theme
   :wb/toggle-space-picker :wb/update-text])

(defn- nexus-model [app]
  (runtime-nexus/create
   deref
   (into {}
         (for [op nexus-actions]
           [op (fn [ctx _system & args]
                 (dom-dispatch! app (get-in ctx [:dispatch-data :replicant/dom-event])
                                (into [op] args)))]))
   (fn [_ctx error]
     (log! app (str "action failed: " (or (:message error) error))))))

(defn- register-pwa! []
  (when (and (exists? js/navigator)
             (exists? js/navigator.serviceWorker)
             (true? js/isSecureContext))
    (-> (.register js/navigator.serviceWorker "/sw.js"
                   #js {:scope "/" :updateViaCache "none"})
        (.catch (fn [error]
                  (js/console.warn "qs: service worker registration failed"
                                   (or (.-message error) error)))))))

(defn ^:dev/after-load init! []
  (when-let [previous @current] (destroy! previous))
  (let [root (.getElementById js/document "qs-root")
        style (.createElement js/document "style")
        state (atom (assoc model/initial-state
                           :layout (merge model/initial-layout (read-layout))
                           :keybindings (read-keybindings)
                           :palette-match (read-palette-match)
                           :mobile? false))
        app* (atom nil)
        scheduler (scheduler/create #(js/requestAnimationFrame %) #(js/cancelAnimationFrame %)
                                    #(render! @app*))
        app {:root root :style style :state state :scheduler scheduler
             :listeners [] :gesture (atom nil)}]
    (when-not root (throw (ex-info "missing #qs-root" {})))
    (swap! state assoc :mobile? (mobile-layout? @state))
    (.appendChild (.-head js/document) style)
    (reset! app* app)
    (reset! current app)
    (let [model (nexus-model app)]
      (r/set-dispatch! (fn [dispatch-data action]
                         ;; Replicant hands one action vector to the dispatcher;
                         ;; Nexus takes a collection of actions.
                         (let [actions (if (and (vector? action) (keyword? (first action)))
                                         [action]
                                         (vec action))]
                           (runtime-nexus/dispatch! model state
                                                    {:replicant/dom-event dispatch-data}
                                                    actions)))))
    (apply-theme! app)
    (render! app)
    (bootstrap! app)
    (register-pwa!)
    (let [keydown (fn [event] (on-keydown app event))
          popstate (fn [_] (on-popstate app))
          pointerdown (fn [event] (start-swipe! app event))
          pointerup (fn [event] (end-swipe! app event))
          pointercancel (fn [_] (cancel-swipe! app))
          touchstart (fn [event] (start-touch-swipe! app event))
          touchmove (fn [event] (move-touch-swipe! app event))
          touchend (fn [event] (end-touch-swipe! app event))
          touchcancel (fn [_] (cancel-swipe! app))
          touch-options #js {:passive false}
          resize (fn [_] (on-resize app))
          focus (fn [_] (file-inspector/dispatch! state #(request-render! app) :focus))]
      (.addEventListener js/window "keydown" keydown true)
      (.addEventListener js/window "popstate" popstate)
      (.addEventListener js/window "pointerdown" pointerdown true)
      (.addEventListener js/window "pointerup" pointerup true)
      (.addEventListener js/window "pointercancel" pointercancel true)
      (.addEventListener js/window "touchstart" touchstart touch-options)
      (.addEventListener js/window "touchmove" touchmove touch-options)
      (.addEventListener js/window "touchend" touchend)
      (.addEventListener js/window "touchcancel" touchcancel)
      (.addEventListener js/window "resize" resize)
      (.addEventListener js/window "focus" focus)
      (let [listeners [[js/window "keydown" keydown true]
                       [js/window "popstate" popstate nil]
                       [js/window "pointerdown" pointerdown true]
                       [js/window "pointerup" pointerup true]
                       [js/window "pointercancel" pointercancel true]
                       [js/window "touchstart" touchstart touch-options]
                       [js/window "touchmove" touchmove touch-options]
                       [js/window "touchend" touchend nil]
                       [js/window "touchcancel" touchcancel nil]
                       [js/window "resize" resize nil]
                       [js/window "focus" focus nil]]]
        (swap! app* assoc :listeners listeners)
        (reset! current (assoc app :listeners listeners))))
    app))
