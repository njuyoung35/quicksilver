(ns qs.ui.workbench
  "Data-connected declarative workbench. It consumes the existing QS HTTP API:
   GET /api/spaces and POST /api/commands. No server contract is duplicated."
  (:require [clojure.string :as str]
            [clojure.walk :as walk]
            [replicant.dom :as r]
            [qs.ui.design :as design]
            [qs.ui.scheduler :as scheduler]
            [qs.ui.seed :as seed]
            [qs.ui.workbench.http :as http]
            [qs.ui.workbench.model :as model]
            [qs.ui.workbench.view :as view]))

(defonce ^:private current (atom nil))

(defn- now-string []
  (.toLocaleTimeString (js/Date.) "ko-KR" #js {:hour12 false}))

(defn- log! [app message]
  (swap! (:state app) update :logs
         (fn [logs] (vec (take 50 (cons {:at (now-string) :message (str message)} logs))))))

(defn- render! [{:keys [root state]}]
  (r/render root (view/render-app @state)))

(defn- request-render! [app]
  ((:request! (:scheduler app))))

(defn- update! [app f & args]
  (apply swap! (:state app) f args)
  (request-render! app))

(defn- read-layout []
  (try
    (if-let [raw (js/localStorage.getItem "qs-runtime-layout")]
      (let [value (js->clj (js/JSON.parse raw) :keywordize-keys true)]
        (if (map? value) value {}))
      {})
    (catch :default _ {})))

(defn- persist-layout! [app]
  (try
    (js/localStorage.setItem "qs-runtime-layout"
                             (js/JSON.stringify (clj->js (get-in @(:state app) [:layout]))))
    (catch :default _ nil)))

(defn- apply-theme! [app]
  (try
    (let [{:keys [css constraints]} (design/compile-design
                                     (:tokens seed/documents)
                                     (:recipes seed/documents)
                                     seed/theme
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

(defn- apply-effects! [app effects]
  (doseq [effect effects]
    (case (:effect effect)
      "store/patch"
      (let [patch (:value effect)]
        (swap! (:state app) #(-> (model/merge-patch % patch)
                                 (assoc :loading false :error nil)))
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
        (if (= target "command-palette")
          (swap! (:state app) assoc :palette true :palette-query "" :palette-index 0)
          (do (swap! (:state app) assoc :palette false)
              (log! app (str "overlay not implemented: " target)))))

      "overlay/close"
      (swap! (:state app) assoc :palette false)

      "view/toggle"
      (let [target (:target effect)]
        (case target
          "left" (update! app update-in [:layout :left?] not)
          "right" (update! app update-in [:layout :right?] not)
          "panel" (update! app update-in [:layout :panel?] not)
          (log! app (str "unknown view target: " target)))
        (persist-layout! app))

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
      (swap! (:state app) assoc :loading true :error nil)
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

(defn- palette-key! [app key]
  (let [state @(:state app)
        commands (model/visible-commands state)
        index (min (max 0 (or (:palette-index state) 0)) (max 0 (dec (count commands))))]
    (case key
      "Escape" (update! app assoc :palette false)
      "ArrowDown" (update! app assoc :palette-index (min (max 0 (dec (count commands))) (inc index)))
      "ArrowUp" (update! app assoc :palette-index (max 0 (dec index)))
      "Enter" (when-let [command (nth commands index nil)]
                (update! app assoc :palette false)
                (execute! app (:id command) {}))
      nil)))

(defn- open-palette! [app]
  (update! app assoc :palette true :palette-query "" :palette-index 0)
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

(defn- dom-dispatch! [app event action]
  (let [dom-event (or (:replicant/dom-event event) event)
        action (resolve-action dom-event action)
        [op & args] action]
    (case op
      :wb/switch-space (switch-space! app (first args))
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
      :wb/set-activity (update! app assoc :activity (first args) :filter "")
      :wb/set-panel-tab (update! app assoc :panel-tab (first args))
      :wb/palette-open (open-palette! app)
      :wb/palette-close (update! app assoc :palette false)
      :wb/palette-query (update! app assoc :palette-query (or (first args) "") :palette-index 0)
      :wb/palette-key (palette-key! app (first args))
      :wb/run-command (do (update! app assoc :palette false)
                          (execute! app (first args) {}))
      :wb/resize-start (resize! app (first args) dom-event)
      :wb/dismiss-error (update! app assoc :error nil)
      :wb/noop (.stopPropagation dom-event)
      (do (log! app (str "unhandled action: " (pr-str action)))
          (request-render! app)))))

(defn- on-keydown [app event]
  (let [mod (or (.-ctrlKey event) (.-metaKey event))]
    (cond
      (and mod (= "s" (str/lower-case (.-key event)))) (do (.preventDefault event) (save! app))
      (and mod (contains? #{"?" "/"} (.-key event))) (do (.preventDefault event) (open-palette! app))
      (= "Escape" (.-key event)) (when (:palette @(:state app))
                                   (.preventDefault event)
                                   (update! app assoc :palette false))
      :else nil)))

(defn- on-popstate [app]
  (let [spaces (:spaces @(:state app))
        route (model/parse-route (.. js/window -location -pathname) spaces)]
    (if route
      (try-switch! app [(:space route)] (:path route) false false)
      (try-switch! app [(:space @(:state app))] nil false false))))

(defn- destroy! [{:keys [scheduler root style listeners]}]
  ((:stop! scheduler))
  (doseq [[target event handler options] listeners]
    (.removeEventListener target event handler options))
  (r/unmount root)
  (.remove style))

(defn ^:dev/after-load init! []
  (when-let [previous @current] (destroy! previous))
  (let [root (.getElementById js/document "qs-root")
        style (.createElement js/document "style")
        state (atom (assoc model/initial-state
                           :layout (merge model/initial-layout (read-layout))))
        app* (atom nil)
        scheduler (scheduler/create #(js/requestAnimationFrame %) #(js/cancelAnimationFrame %)
                                    #(render! @app*))
        app {:root root :style style :state state :scheduler scheduler
             :listeners []}]
    (when-not root (throw (ex-info "missing #qs-root" {})))
    (.appendChild (.-head js/document) style)
    (reset! app* app)
    (reset! current app)
    (r/set-dispatch! (fn [event action] (dom-dispatch! app event action)))
    (apply-theme! app)
    (render! app)
    (bootstrap! app)
    (let [keydown (fn [event] (on-keydown app event))
          popstate (fn [_] (on-popstate app))]
      (.addEventListener js/window "keydown" keydown true)
      (.addEventListener js/window "popstate" popstate)
      (let [listeners [[js/window "keydown" keydown true]
                       [js/window "popstate" popstate nil]]]
        (swap! app* assoc :listeners listeners)
        (reset! current (assoc app :listeners listeners))))
    app))
