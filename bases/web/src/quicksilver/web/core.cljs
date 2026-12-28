(ns quicksilver.web.core
  "Browser lifecycle entry point: pure Renderer/Nexus wiring, DOM lifecycle
  listeners, focus/IME guards, and environment-derived initial state."
  (:require [clojure.string :as str]
            [nexus.core :as nexus]
            [replicant.dom :as r]
            [quicksilver.id.api :as id]
            [quicksilver.ui.api :as ui]
            [quicksilver.web.effects :as effects]
            [quicksilver.web.outbox :as outbox]
            [quicksilver.web.pwa :as pwa]
            [quicksilver.workbench.api :as workbench]))

(defonce ^:private runtime (atom nil))
(defonce ^:private resize-timer (atom nil))

(defn- browser-zone []
  (try
    (or (.. (js/Intl.DateTimeFormat.) resolvedOptions -timeZone) "UTC")
    (catch :default _ "UTC")))

(defn- local-day [zone]
  (try
    (let [formatter (js/Intl.DateTimeFormat.
                     "en-CA"
                     #js {:timeZone zone :year "numeric" :month "2-digit" :day "2-digit"})
          parts (.formatToParts formatter (js/Date.))
          part-value (fn [part-type]
                       (some (fn [part]
                               (when (= part-type (.-type part)) (.-value part)))
                             (array-seq parts)))]
      (str (part-value "year") "-" (part-value "month") "-" (part-value "day")))
    (catch :default _
      (subs (.toISOString (js/Date.)) 0 10))))

(defn- viewport-for [width]
  (let [{:keys [mobile tablet]} (get (ui/layout-spec) :layout/breakpoints)]
    (cond
      (< width mobile) :mobile
      (< width tablet) :tablet
      :else :desktop)))

(defn- current-viewport []
  (viewport-for (.-innerWidth js/window)))

(defn- initial-mode []
  (let [requested (some-> (js/URLSearchParams. (.-search js/window.location))
                          (.get "view"))]
    (case requested
      "capture" :capture
      "resume" :resume
      "calendar" :calendar
      "effort" :effort
      "horizon" :horizon
      "lab" :lab
      "today" :today
      :today)))

(defn- dispatch! [actions dispatch-data]
  (when-let [{:keys [model state]} @runtime]
    (nexus/dispatch model state dispatch-data (vec actions))))

(defn- dom-event [dispatch-data]
  (or (:replicant/dom-event dispatch-data)
      (when (object? dispatch-data) dispatch-data)))

(defn- form-field [event field]
  (let [target (.-target event)
        form (if (and target (.-form target))
               (.-form target)
               target)]
    (when (and form (.-elements form))
      (when-let [element (.namedItem (.-elements form) field)]
        (if (= "checkbox" (.-type element))
          (.-checked element)
          (.-value element))))))

(defn- event-placeholder [event value]
  (if (and (keyword? value) (= "event" (namespace value)))
    (let [placeholder (name value)]
      (cond
        (= "target.value" placeholder) (.-value (.-target event))
        (= "target.checked" placeholder) (.-checked (.-target event))
        (= "key" placeholder) (.-key event)
        (= "ctrlKey" placeholder) (.-ctrlKey event)
        (= "metaKey" placeholder) (.-metaKey event)
        (str/starts-with? placeholder "form.") (form-field event (subs placeholder 5))
        :else value))
    value))

(defn- resolve-value [event value]
  (cond
    (vector? value) (mapv #(resolve-value event %) value)
    (map? value) (into {} (map (fn [[k v]] [k (resolve-value event v)]) value))
    :else (event-placeholder event value)))

(defn- normalize-actions [action]
  (cond
    (and (vector? action) (keyword? (first action))) [action]
    (sequential? action) (vec action)
    :else [action]))

(defn- replicant-dispatch [dispatch-data action]
  (let [event (dom-event dispatch-data)]
    (when (and event (= "submit" (.-type event)))
      (.preventDefault event))
    (let [actions (->> (normalize-actions action)
                       (mapv #(resolve-value event %)))]
      (dispatch! actions dispatch-data))))

(defn- focus-selector! [selector]
  (js/setTimeout
   (fn []
     (when-let [node (js/document.querySelector selector)]
       (.focus node)))
   0))

(defn- focus-mode! [mode]
  (case mode
    :today (focus-selector! "#qs-main-content")
    :resume (focus-selector! "#qs-main-content")
    :calendar (focus-selector! "#qs-main-content")
    :effort (focus-selector! "#qs-main-content")
    :horizon (focus-selector! "#qs-main-content")
    :lab (focus-selector! "#qs-main-content")
    (focus-selector! "#qs-capture-body")))

(defn- restore-focus! [previous next-state]
  (let [connection-open? (get-in next-state [:connection :connection/open?])
        previous-open? (get-in previous [:connection :connection/open?])
        capture-status (get-in next-state [:capture :capture/status])
        previous-capture-status (get-in previous [:capture :capture/status])
        mode (:mode next-state)
        previous-mode (:mode previous)]
    (cond
      (nil? previous)
      (when-not connection-open?
        (focus-mode! mode))

      (and connection-open? (not previous-open?))
      (focus-selector! "#qs-read-token")

      (and previous-open? (not connection-open?))
      (focus-selector! "[data-testid=connection-open]")

      (not= mode previous-mode)
      (focus-mode! mode)

      (and (= capture-status :saved) (= previous-capture-status :sending))
      (focus-selector! "#qs-capture-body")

      :else nil)))

(defn- apply-root-vars! [state]
  (let [root (.-documentElement js/document)
        style (.-style root)
        theme (:theme state)
        viewport (get-in state [:ui :ui/viewport])]
    (doseq [[var-name value] (merge (ui/theme-vars theme)
                                    (ui/layout-vars viewport))]
      (.setProperty style var-name value))
    (.setProperty style "color-scheme" (name theme))
    (.setAttribute root "data-theme" (name theme))
    (.setAttribute root "data-viewport" (name viewport))))

(defn render!
  "Render current state and reconcile document-level design/layout variables."
  []
  (when-let [current-runtime @runtime]
    (let [state @(:state current-runtime)
          previous (:last-state current-runtime)]
      (apply-root-vars! state)
      (r/render (:root current-runtime) (workbench/render state))
      (restore-focus! previous state)
      (swap! runtime assoc :last-state state))))

(defn- sync-viewport! []
  (when-let [{:keys [state]} @runtime]
    (let [next-viewport (current-viewport)]
      (when (not= next-viewport (get-in @state [:ui :ui/viewport]))
        (dispatch! [[:ui/viewport-changed next-viewport]]
                   {:replicant/trigger :quicksilver/resize})))))

(defn- schedule-viewport-sync! []
  (when @resize-timer (js/clearTimeout @resize-timer))
  (reset! resize-timer
          (js/setTimeout sync-viewport! 80)))

(defn- sync-online! [online?]
  (when-let [{:keys [state]} @runtime]
    (when (not= (boolean online?) (get-in @state [:ui :ui/online?]))
      (dispatch! [[:ui/online-changed (boolean online?)]]
                 {:replicant/trigger :quicksilver/network})))
  (when online?
    (dispatch! [[:connection/restore]] {:replicant/trigger :quicksilver/network})))

(defn- composing? [event]
  (or (.-isComposing event)
      (= 229 (.-keyCode event))))

(defn- document-keydown [event]
  (when-not (composing? event)
    (when-let [{:keys [state]} @runtime]
      (let [key-name (.-key event)
            target (.-target event)
            modified? (or (.-ctrlKey event) (.-metaKey event))
            connection-open? (get-in @state [:connection :connection/open?])]
        (cond
          (and (= "Escape" key-name) connection-open?)
          (do (.preventDefault event)
              (dispatch! [[:ui/close-connection]]
                         {:replicant/trigger :quicksilver/keyboard}))

          (and (= "Escape" key-name)
               (get-in @state [:ui :ui/sidebar-open?])
               (not= :desktop (get-in @state [:ui :ui/viewport])))
          (do (.preventDefault event)
              (dispatch! [[:ui/toggle-sidebar]]
                         {:replicant/trigger :quicksilver/keyboard}))

          (and modified?
               (= "Enter" key-name)
               (= :capture (:mode @state))
               (= "qs-capture-body" (.-id target)))
          (do (.preventDefault event)
              (dispatch! [[:capture/submit]]
                         {:replicant/trigger :quicksilver/keyboard}))

          :else nil)))))

(defn- subscribe-outbox! []
  (outbox/subscribe!
   (fn [event]
     (let [data (js->clj (.-data event) :keywordize-keys true)
           ack-id (when (and (= "acked" (:type data)) (string? (:id data)))
                    (try (uuid (:id data)) (catch :default _ nil)))
           ack? (and ack-id
                     (nat-int? (:inserted data))
                     (nat-int? (:skipped data))
                     (pos? (+ (:inserted data) (:skipped data))))]
       (dispatch! (cond-> [[:outbox/reload]]
                    ack? (conj [:capture/ack ack-id (:inserted data) (:skipped data)]))
                  {:replicant/trigger :quicksilver/outbox})))))

(defn- drain-outbox-on-activation! []
  (dispatch! [[:connection/restore] [:outbox/drain]]
             {:replicant/trigger :quicksilver/outbox}))

(defn- install-listeners! []
  (.addEventListener js/window "resize" schedule-viewport-sync!)
  (.addEventListener js/window "online" #(sync-online! true))
  (.addEventListener js/window "offline" #(sync-online! false))
  (.addEventListener js/window "pageshow" #(drain-outbox-on-activation!))
  (.addEventListener js/window "focus" #(drain-outbox-on-activation!))
  (.addEventListener js/document "visibilitychange"
                     (fn []
                       (when (= "visible" (.-visibilityState js/document))
                         (drain-outbox-on-activation!))))
  (.addEventListener js/document "keydown" document-keydown true)
  (subscribe-outbox!))

(defn- expansions []
  (into {}
        (map (fn [action-key]
               [action-key
                (fn [state & args]
                  (workbench/expand state (into [action-key] args)))]))
        workbench/expanded-actions))

(defn- create-model [state]
  {:nexus/system->state deref
   :nexus/expansions (expansions)
   :nexus/effects (effects/effects render!)
   :nexus/on-error
   (fn [_context error]
     (js/console.error "Quicksilver action failed:"
                       (or (ex-message error) (str (type error)))))
   :state state})

(defn init!
  "Initialize the browser application once. The server URL is always this page's
  origin; the preview server proxies /sys, /q, and /cmd to the local API."
  []
  (if @runtime
    (render!)
    (let [root (js/document.getElementById "qs-root")
          zone (browser-zone)
          state (atom (workbench/initial-state
                       {:mode (initial-mode)
                        :theme :dark
                        :zone zone
                        :display-zone zone
                        :today (local-day zone)
                        :viewport (current-viewport)
                        :url (.-origin js/window.location)
                        :online? (.-onLine js/navigator)
                        :plan-id (id/uuid-v7)
                        :plan-revision-id (id/uuid-v7)
                        :main-task-id (id/uuid-v7)
                        :precheck-task-id (id/uuid-v7)}))]
      (when-not root
        (throw (js/Error. "Missing #qs-root")))
      (reset! runtime {:root root :state state :last-state nil})
      (let [model (create-model state)]
        (swap! runtime assoc :model model))
      (r/set-dispatch! replicant-dispatch)
      (install-listeners!)
      (render!)
      (dispatch! [[:knowledge/load]
                  [:outbox/reload]
                  [:connection/restore]] {:replicant/trigger :quicksilver/init})
      (pwa/register!
       #(dispatch! [[:ui/notice
                     "이 브라우저에서는 오프라인 준비를 시작하지 못했습니다. 온라인 기능은 계속 사용할 수 있습니다."]]
                   {:replicant/trigger :quicksilver/pwa})))))
