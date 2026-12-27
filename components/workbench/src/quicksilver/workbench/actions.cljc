(ns quicksilver.workbench.actions
  "Pure action expansion for the Capture slice. Effects are explicit requests;
  this namespace never performs I/O or mutates state."
  (:require [clojure.string :as str]
            [quicksilver.log.api :as log]
            [quicksilver.workbench.date :as date]))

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

(defn- read-configured? [state]
  (get-in state [:connection :connection/read-configured?]))

(defn- today-load-request
  "Start one Today request. A nil day requests server `/q/today`; otherwise load
  `/q/day/:day`. The request-key includes the selected day, zone, retroactive
  filter, and a monotonic request-id used to reject stale responses."
  ([state] (today-load-request state nil))
  ([state day]
   (let [today (:today state)
         requested-day (or day (:today/day today))
         read? (read-configured? state)
         request-day (when day requested-day)
         request-id (when read? (inc (:today/sequence today)))
         request {:request-id request-id
                  :day request-day
                  :zone (:today/zone today)
                  :include-retroactive? (:today/include-retroactive? today)}]
     (if (and day (not (date/valid-day? day)))
       []
       (cond-> [(state-apply
                 {:today (assoc today
                                :today/day requested-day
                                :today/request-id request-id
                                :today/sequence (inc (:today/sequence today))
                                :today/status (if read? :loading :idle)
                                :today/data nil
                                :today/error nil)})]
         read? (conj [:http/load-day request]))))))

(defn- today-go-today [state]
  (if (read-configured? state)
    (today-load-request state)
    (let [today (:today state)]
      [(state-apply
        {:today (assoc today
                       :today/day (get-in state [:session :session/today])
                       :today/status :idle
                       :today/data nil
                       :today/error nil)})])))

(defn- today-load
  ([state] (today-go-today state))
  ([state day]
   (today-load-request state day))
  ([state day zone]
   (if (and (date/valid-day? day) (log/valid-zone-id? zone))
     (today-load-request (assoc-in state [:today :today/zone] zone) day)
     [])))

(defn- today-prev [state]
  (if-let [day (date/add-days (get-in state [:today :today/day]) -1)]
    (today-load-request state day)
    []))

(defn- today-next [state]
  (if-let [day (date/add-days (get-in state [:today :today/day]) 1)]
    (today-load-request state day)
    []))

(defn- today-date-changed [state value]
  (if (date/valid-day? value)
    (today-load-request state value)
    []))

(defn- today-refresh [state]
  (if (read-configured? state)
    (today-load-request state (get-in state [:today :today/day]))
    []))

(defn- today-retroactive-toggle [state]
  (let [today (update (:today state) :today/include-retroactive? not)
        next-state (assoc state :today today)]
    (today-load-request next-state (:today/day today))))

(defn- today-loaded [state request-id data]
  (let [today (:today state)
        entries (:entries data)
        checkpoints (:checkpoints data)
        retroactive (:retroactive-recorded data)]
    (if (and (integer? request-id)
             (= request-id (:today/request-id today))
             (map? data)
             (date/valid-day? (:day data))
             (every? vector? [entries checkpoints retroactive]))
      [(state-apply
        {:today (assoc today
                       :today/day (:day data)
                       :today/zone (or (:zone-id data) (:today/zone today))
                       :today/status :loaded
                       :today/data (select-keys data
                                                [:day :zone-id :focus :entries
                                                 :checkpoints :retroactive-recorded])
                       :today/error nil)})]
      [])))

(defn- today-failed [state request-id error]
  (let [today (:today state)]
    (if (and (integer? request-id)
             (= request-id (:today/request-id today)))
      [(state-apply
        {:today (assoc today
                       :today/status :error
                       :today/data nil
                       :today/error error)})]
      [])))

(defn- mode-changed [state mode]
  (if (contains? #{:today :capture} mode)
    (let [base [(state-apply {:mode mode})]
          next-state (assoc state :mode mode)]
      (if (and (= mode :today) (read-configured? state))
        (into base (today-load-request next-state (get-in state [:today :today/day])))
        base))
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
                      (nil? (:connection/error connection)))
        base [(state-apply {:connection (assoc connection :connection/open? (not healthy?))})]
        next-state (assoc state :connection connection)]
    (if (and healthy?
             (:connection/read-configured? connection)
             (= :today (:mode state)))
      (into base (today-load-request next-state (get-in state [:today :today/day])))
      base)))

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
            draft (if same-draft? "" current-draft)
            capture-day (log/instant->day (:log/at pending) (:log/tz pending))
            base [(state-apply {:capture (assoc capture
                                                :capture/draft draft
                                                :capture/status (if same-draft? :saved :editing)
                                                :capture/pending nil
                                                :capture/receipt {:log/id id
                                                                  :inserted inserted
                                                                  :skipped skipped}
                                                :capture/error nil)})]]
        (if (and (read-configured? state) (date/valid-day? capture-day))
          (into base (today-load-request state capture-day))
          base))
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
   :today/load today-load
   :today/go-today today-go-today
   :today/refresh today-refresh
   :today/prev today-prev
   :today/next today-next
   :today/date-changed today-date-changed
   :today/retroactive-toggle today-retroactive-toggle
   :today/loaded today-loaded
   :today/failed today-failed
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
