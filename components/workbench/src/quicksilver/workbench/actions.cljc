(ns quicksilver.workbench.actions
  "Pure action expansion for the Capture slice. Effects are explicit requests;
  this namespace never performs I/O or mutates state."
  (:require [clojure.string :as str]))

(defn- state-apply [patch]
  [:state/apply patch])

(defn- editing-capture [state draft]
  (let [busy? (contains? #{:preparing :sending} (get-in state [:capture :capture/status]))]
    (cond-> (assoc-in state [:capture :capture/draft] draft)
      (not busy?) (assoc-in [:capture :capture/status] :editing)
      (not busy?) (assoc-in [:capture :capture/error] nil))))

(defn- theme-toggle [state]
  [(state-apply {:theme (if (= :dark (:theme state)) :light :dark)})])

(defn- set-theme [_state theme]
  (if (contains? #{:dark :light} theme)
    [(state-apply {:theme theme})]
    []))

(defn- open-connection [state]
  [(state-apply {:connection (assoc (:connection state)
                                    :connection/open? true
                                    :connection/error nil)})])

(defn- close-connection [state]
  [(state-apply {:connection (assoc (:connection state)
                                    :connection/open? false)})])

(defn- toggle-sidebar [state]
  [(state-apply {:ui (update (:ui state) :ui/sidebar-open? not)})])

(defn- viewport-changed [state viewport]
  (if (contains? #{:mobile :tablet :desktop} viewport)
    (let [ui (:ui state)]
      [(state-apply {:ui (assoc ui
                                :ui/viewport viewport
                                :ui/sidebar-open?
                                (if (= :desktop viewport)
                                  (:ui/sidebar-open? ui)
                                  false))})])
    []))

(defn- online-changed [state online?]
  [(state-apply {:ui (assoc (:ui state) :ui/online? (boolean online?))})])

(defn- mode-changed [state mode]
  (if (contains? #{:capture} mode)
    [(state-apply {:mode mode
                   :ui (assoc (:ui state) :ui/sidebar-open? false)})]
    []))

(defn- connection-configure [state read-token append-token]
  (let [read-token (some-> read-token str str/trim)
        append-token (some-> append-token str str/trim)
        read-token (when-not (str/blank? read-token) read-token)
        append-token (when-not (str/blank? append-token) append-token)
        connection (:connection state)
        existing? (or (:connection/read-configured? connection)
                      (:connection/append-configured? connection))]
    (if (and (nil? read-token) (nil? append-token) (not existing?))
      [(state-apply {:connection (assoc connection
                                        :connection/error "읽기 토큰 또는 추가 토큰을 입력해 주세요.")})]
      [(state-apply {:connection (assoc connection
                                        :connection/open? true
                                        :connection/busy? true
                                        :connection/error nil)})
       [:credential/configure (cond-> {}
                                read-token (assoc :read-token read-token)
                                append-token (assoc :append-token append-token))]])))

(defn- connection-clear [state]
  [(state-apply {:connection (assoc (:connection state)
                                    :connection/health :unknown
                                    :connection/auth-mode :unknown
                                    :connection/read-role nil
                                    :connection/append-role nil
                                    :connection/read-configured? false
                                    :connection/append-configured? false
                                    :connection/busy? false
                                    :connection/error nil
                                    :connection/open? true)})
   [:credential/clear]])

(defn- connection-checked [state result]
  (let [connection (merge (:connection state)
                          (select-keys result [:connection/health :connection/auth-mode
                                               :connection/read-role :connection/append-role
                                               :connection/read-configured?
                                               :connection/append-configured?
                                               :connection/error])
                          {:connection/busy? false})
        healthy? (and (= :ok (:connection/health connection))
                      (nil? (:connection/error connection)))]
    [(state-apply {:connection (assoc connection :connection/open? (not healthy?))})]))

(defn- capture-input [state value]
  [(state-apply {:capture (:capture (editing-capture state (or value "")))})])

(defn- capture-submit [state]
  (let [draft (str/trim (get-in state [:capture :capture/draft] ""))
        status (get-in state [:capture :capture/status])
        pending (get-in state [:capture :capture/pending])]
    (cond
      (str/blank? draft)
      [(state-apply {:capture (-> (:capture state)
                                  (assoc :capture/status :editing
                                         :capture/error {:kind :validation
                                                         :message "한 줄 이상 입력해 주세요."}))})]

      (contains? #{:preparing :sending} status)
      []

      (and pending (= draft (:log/body pending)))
      [(state-apply {:capture (-> (:capture state)
                                  (assoc :capture/status :sending
                                         :capture/pending pending
                                         :capture/error nil))})
       [:http/append-log pending]]

      :else
      [(state-apply {:capture (-> (:capture state)
                                  (assoc :capture/status :preparing
                                         :capture/pending nil
                                         :capture/error nil))})
       [:capture/prepare {:body draft}]])))

(defn- capture-preparation-failed [state error]
  (if (= :preparing (get-in state [:capture :capture/status]))
    [(state-apply {:capture (assoc (:capture state)
                                   :capture/status :editing
                                   :capture/pending nil
                                   :capture/error error)})]
    []))

(defn- capture-prepared [state payload]
  (let [capture (:capture state)]
    [(state-apply {:capture (assoc capture
                                   :capture/status :sending
                                   :capture/pending payload
                                   :capture/error nil)})
     [:http/append-log payload]]))

(defn- capture-ack [state id inserted skipped]
  (let [capture (:capture state)
        pending (:capture/pending capture)]
    (if (and (uuid? id)
             (= id (:log/id pending))
             (nat-int? inserted)
             (nat-int? skipped)
             (pos? (+ inserted skipped)))
      (let [current-draft (get-in state [:capture :capture/draft] "")
            same-draft? (= (str/trim current-draft) (:log/body pending))
            draft (if same-draft? "" current-draft)]
        [(state-apply {:capture (assoc capture
                                       :capture/draft draft
                                       :capture/status (if same-draft? :saved :editing)
                                       :capture/pending nil
                                       :capture/receipt {:log/id id
                                                         :inserted inserted
                                                         :skipped skipped}
                                       :capture/error nil)})])
      [])))

(defn- capture-fail [state id error]
  (let [pending (get-in state [:capture :capture/pending])]
    (if (= id (:log/id pending))
      [(state-apply {:capture (assoc (:capture state)
                                     :capture/status :error
                                     :capture/error error)})]
      [])))

(defn- capture-retry [state]
  (let [capture (:capture state)
        pending (:capture/pending capture)]
    (if (and pending
             (not (contains? #{:preparing :sending} (:capture/status capture))))
      [(state-apply {:capture (assoc capture
                                     :capture/status :sending
                                     :capture/error nil)})
       [:http/append-log pending]]
      [])))

(def ^:private expanders
  {:ui/theme-toggle theme-toggle
   :ui/set-theme set-theme
   :ui/open-connection open-connection
   :ui/close-connection close-connection
   :ui/toggle-sidebar toggle-sidebar
   :ui/viewport-changed viewport-changed
   :ui/online-changed online-changed
   :ui/mode-changed mode-changed
   :connection/configure connection-configure
   :connection/clear connection-clear
   :connection/checked connection-checked
   :capture/input capture-input
   :capture/submit capture-submit
   :capture/preparation-failed capture-preparation-failed
   :capture/prepared capture-prepared
   :capture/ack capture-ack
   :capture/fail capture-fail
   :capture/retry capture-retry})

(def expandable-actions (set (keys expanders)))

(defn expand
  "Expand a UI action into state patches and explicit host effects.
  Unknown or host-effect actions pass through unchanged for Nexus."
  [state action]
  (if-let [expander (get expanders (first action))]
    (apply expander state (rest action))
    [action]))
