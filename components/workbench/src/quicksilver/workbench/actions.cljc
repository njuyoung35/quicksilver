(ns quicksilver.workbench.actions
  "Pure action expansion for the Capture slice. Effects are explicit requests;
  this namespace never performs I/O or mutates state."
  (:require [clojure.string :as str]
            [quicksilver.log.api :as log]
            [quicksilver.planning.api :as planning]
            [quicksilver.workbench.candidate :as candidate-api]
            [quicksilver.workbench.date :as date]))

(defn- state-apply [patch]
  [:state/apply patch])

(defn- editing-capture [state draft]
  (let [busy? (contains? #{:preparing :queuing :sending} (get-in state [:capture :capture/status]))]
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

(defn- ui-notice [state message]
  (if (string? message)
    [(state-apply {:ui (assoc (:ui state) :ui/notice message)})]
    []))

(defn- dismiss-notice [state]
  [(state-apply {:ui (assoc (:ui state) :ui/notice nil)})])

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

(declare outbox-flush-effect)

(defn- online-changed [state online?]
  (let [online? (boolean online?)
        next-state (assoc-in state [:ui :ui/online?] online?)
        flush-effect (when online? (outbox-flush-effect next-state :auto []))]
    (cond-> [(state-apply {:ui (:ui next-state)})]
      flush-effect (conj flush-effect))))

(declare observations-load-request calendar-load-request effort-anchors-load-request horizon-load-request)

(defn- outbox-has? [state id]
  (boolean (some #(= id (:outbox/id %)) (get-in state [:outbox :outbox/items]))))

(defn- outbox-flush-effect [state mode ids]
  (when (and (get-in state [:connection :connection/append-configured?])
             (get-in state [:ui :ui/online?])
             (seq (get-in state [:outbox :outbox/items])))
    [:outbox/flush {:mode mode :ids (vec ids)}]))

(defn- capture-flush-effect [state id]
  (outbox-flush-effect state :manual [id]))

(defn- read-configured? [state]
  (get-in state [:connection :connection/read-configured?]))

(defn- parse-positive-int [value]
  (let [text (str/trim (str value))]
    (when (re-matches #"[1-9]\d*" text)
      #?(:clj (Long/parseLong text)
         :cljs (js/parseInt text 10)))))

(def ^:private candidate-time-fields
  #{:candidate/window-start :candidate/window-end
    :candidate/prep-start :candidate/prep-end
    :candidate/appointment1-start :candidate/appointment1-end
    :candidate/appointment2-start :candidate/appointment2-end
    :candidate/finish-start :candidate/finish-end})

(def ^:private candidate-fields
  (into candidate-time-fields
        #{:candidate/name :candidate/estimate-min :candidate/continuous?
          :candidate/prerequisites :candidate/equipment
          :candidate/call-cancelled?}))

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
  (if (contains? #{:today :capture :resume :calendar :effort :horizon :lab} mode)
    (let [base [(state-apply {:mode mode})]
          next-state (assoc state :mode mode)
          observations-status (get-in state [:observations :observations/status])]
      (cond-> base
        (and (= mode :today) (read-configured? state))
        (into (today-load-request next-state (get-in state [:today :today/day])))

        (and (contains? #{:resume :lab} mode)
             (read-configured? state)
             (not (contains? #{:loading :loaded} observations-status)))
        (into (observations-load-request next-state))

        (and (= mode :calendar) (read-configured? state))
        (into (calendar-load-request next-state {:preserve-selection? true}))

        (and (= mode :effort) (read-configured? state))
        (into (effort-anchors-load-request next-state))

        (and (= mode :horizon) (read-configured? state))
        (into (horizon-load-request next-state))))
    []))

(defn- connection-configure
  ([state read-token append-token] (connection-configure state read-token append-token true))
  ([state read-token append-token remember?]
   (let [read-token (some-> read-token str str/trim)
         append-token (some-> append-token str str/trim)
         read-token (when-not (str/blank? read-token) read-token)
         append-token (when-not (str/blank? append-token) append-token)
         connection (:connection state)
         remember? (if (some? remember?) (boolean remember?) true)]
     (if (and (nil? read-token) (nil? append-token))
       [(state-apply {:connection (assoc connection
                                         :connection/error "읽기 토큰 또는 추가 토큰을 입력해 주세요.")})]
       [(state-apply {:connection (assoc connection
                                         :connection/open? true
                                         :connection/busy? true
                                         :connection/error nil)})
        [:session/login (cond-> {:remember? remember?}
                          read-token (assoc :read-token read-token)
                          append-token (assoc :append-token append-token))]]))))

(defn- connection-restore [_state]
  [[:session/restore]])

(defn- connection-clear [state]
  [(state-apply {:connection (assoc (:connection state)
                                    :connection/health :unknown
                                    :connection/auth-mode :unknown
                                    :connection/read-role nil
                                    :connection/append-role nil
                                    :connection/read-configured? false
                                    :connection/append-configured? false
                                    :connection/session-remembered? nil
                                    :connection/busy? false
                                    :connection/error nil
                                    :connection/open? true)})
   [:session/logout]])

(defn- connection-checked [state result]
  (let [connection (merge (:connection state)
                          (select-keys result [:connection/health :connection/auth-mode
                                               :connection/read-role :connection/append-role
                                               :connection/read-configured?
                                               :connection/append-configured?
                                               :connection/session-remembered?
                                               :connection/error])
                          {:connection/busy? false})
        healthy? (and (= :ok (:connection/health connection))
                      (nil? (:connection/error connection)))
        restore? (:connection/restore? result)
        base [(state-apply {:connection (assoc connection
                                               :connection/open?
                                               (if restore?
                                                 (:connection/open? connection)
                                                 (not healthy?)))})]
        next-state (assoc state :connection connection)]
    (cond-> base
      (and healthy?
           (:connection/read-configured? connection)
           (= :today (:mode state)))
      (into (today-load-request next-state (get-in state [:today :today/day])))

      (and healthy? (:connection/read-configured? connection))
      (into (observations-load-request next-state))

      (and healthy? (:connection/read-configured? connection) (= :calendar (:mode state)))
      (into (calendar-load-request next-state {:preserve-selection? true}))

      (and healthy? (:connection/read-configured? connection) (= :effort (:mode state)))
      (into (effort-anchors-load-request next-state))

      (and healthy? (:connection/read-configured? connection) (= :horizon (:mode state)))
      (into (horizon-load-request next-state))

      (and healthy?
           (:connection/append-configured? connection)
           (seq (get-in next-state [:outbox :outbox/items])))
      (conj (outbox-flush-effect next-state :reauth [])))))

(defn- capture-input [state value]
  [(state-apply {:capture (:capture (editing-capture state (or value "")))})])

(defn- capture-props [state]
  (let [capture (:capture state)
        spent-text (str/trim (or (:capture/spent-min capture) ""))
        spent (when-not (str/blank? spent-text)
                (parse-positive-int spent-text))
        resume (str/trim (or (:capture/resume capture) ""))
        context (:capture/context capture)]
    (cond
      (and (not (str/blank? spent-text)) (nil? spent))
      {:capture-props-error "실제 소요는 1분 이상의 정수로 입력해 주세요."}

      :else
      (let [props (cond-> {}
                    spent (assoc :planning/spent-min spent)
                    (:capture/outcome capture) (assoc :planning/outcome (:capture/outcome capture))
                    (not (str/blank? resume)) (assoc :planning/resume resume)
                    context (assoc :planning/action-kind (:capture/action-kind context)
                                   :planning/action (:capture/action-title context)))]
        {:capture-props (when (seq props) props)}))))

(defn- same-capture-submission? [state]
  (let [pending (get-in state [:capture :capture/pending])
        draft (str/trim (get-in state [:capture :capture/draft] ""))
        {props :capture-props error :capture-props-error} (capture-props state)]
    (and (nil? error)
         pending
         (= draft (:log/body pending))
         (= props (:log/props pending)))))

(defn- capture-submit [state]
  (let [draft (str/trim (get-in state [:capture :capture/draft] ""))
        status (get-in state [:capture :capture/status])
        pending (get-in state [:capture :capture/pending])
        {props :capture-props error :capture-props-error} (capture-props state)]
    (cond
      (str/blank? draft)
      [(state-apply {:capture (-> (:capture state)
                                  (assoc :capture/status :editing
                                         :capture/error {:kind :validation
                                                         :message "한 줄 이상 입력해 주세요."}))})]

      error
      [(state-apply {:capture (-> (:capture state)
                                  (assoc :capture/status :editing
                                         :capture/error {:kind :validation
                                                         :message error}))})]

      (contains? #{:preparing :queuing :sending} status)
      []

      (same-capture-submission? state)
      (if (outbox-has? state (:log/id pending))
        (let [next-capture (-> (:capture state)
                               (assoc :capture/status :sending
                                      :capture/pending pending
                                      :capture/error nil))
              next-state (assoc state :capture next-capture)
              flush-effect (capture-flush-effect next-state (:log/id pending))]
          (cond-> [(state-apply {:capture next-capture})]
            flush-effect (conj flush-effect)))
        [(state-apply {:capture (-> (:capture state)
                                    (assoc :capture/status :queuing
                                           :capture/pending pending
                                           :capture/error nil))})
         [:outbox/enqueue pending]])

      :else
      (let [prepare (cond-> {:body draft}
                      (seq props) (assoc :props props))]
        [(state-apply {:capture (-> (:capture state)
                                    (assoc :capture/status :preparing
                                           :capture/pending nil
                                           :capture/error nil))})
         [:capture/prepare prepare]]))))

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
                                   :capture/status :queuing
                                   :capture/pending payload
                                   :capture/error nil)})
     [:outbox/enqueue payload]]))

(defn- capture-confirm [state id inserted skipped]
  (let [capture (:capture state)
        pending (:capture/pending capture)]
    (if (and (uuid? id)
             (= id (:log/id pending))
             (nat-int? inserted)
             (nat-int? skipped)
             (pos? (+ inserted skipped)))
      (let [same-submission? (same-capture-submission? state)
            current-draft (get-in state [:capture :capture/draft] "")
            draft (if same-submission? "" current-draft)
            next-capture (cond-> (assoc capture
                                        :capture/draft draft
                                        :capture/status (if same-submission? :saved :editing)
                                        :capture/pending nil
                                        :capture/receipt {:log/id id
                                                          :inserted inserted
                                                          :skipped skipped}
                                        :capture/error nil)
                           same-submission? (assoc :capture/spent-min ""
                                                   :capture/outcome nil
                                                   :capture/resume ""
                                                   :capture/context nil))]
        [(state-apply {:capture next-capture})])
      [])))

(defn- capture-reload-actions [state capture-day]
  (cond-> []
    ;; A background ACK may never replace the day the user is viewing. Refresh
    ;; Today only when that selected day is the acknowledged record's day.
    (and (read-configured? state)
         (date/valid-day? capture-day)
         (= capture-day (get-in state [:today :today/day])))
    (into (today-load-request state capture-day))

    (read-configured? state)
    (into (observations-load-request state))))

(defn- capture-ack [state id inserted skipped]
  (let [actions (capture-confirm state id inserted skipped)
        pending (get-in state [:capture :capture/pending])]
    (if (seq actions)
      (let [capture-day (log/instant->day (:log/at pending) (:log/tz pending))]
        (into actions (capture-reload-actions state capture-day)))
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
        pending (:capture/pending capture)
        id (:log/id pending)]
    (if (and pending
             (not (contains? #{:preparing :queuing :sending} (:capture/status capture))))
      (if (outbox-has? state id)
        (let [next-state (assoc state :capture (assoc capture
                                                      :capture/status :sending
                                                      :capture/error nil))
              flush-effect (capture-flush-effect next-state id)]
          (cond-> [(state-apply {:capture (:capture next-state)})]
            flush-effect (conj flush-effect)))
        [(state-apply {:capture (assoc capture
                                       :capture/status :queuing
                                       :capture/error nil)})
         [:outbox/enqueue pending]])
      [])))

(defn- knowledge-load [state]
  (if (contains? #{:loading :loaded} (get-in state [:knowledge :knowledge/status]))
    []
    [(state-apply {:knowledge {:knowledge/status :loading
                               :knowledge/version (get-in state [:knowledge :knowledge/version])
                               :knowledge/rule (get-in state [:knowledge :knowledge/rule])
                               :knowledge/error nil}})
     [:http/load-knowledge]]))

(defn- knowledge-loaded [_state data]
  (let [version (when (map? data) (:knowledge/version data))
        rule (when (map? data) (:rule/now data))
        result (when (and (integer? version) (map? rule))
                 (planning/evaluate rule {}))]
    (if (and (integer? version)
             (= 1 version)
             (map? rule)
             (map? result)
             (contains? result :decision/state))
      [(state-apply {:knowledge {:knowledge/status :loaded
                                 :knowledge/version version
                                 :knowledge/rule rule
                                 :knowledge/error nil}})]
      [(state-apply {:knowledge {:knowledge/status :error
                                 :knowledge/version nil
                                 :knowledge/rule nil
                                 :knowledge/error "지원하지 않거나 잘못된 계획 지식입니다."}})])))

(defn- knowledge-failed [_state message]
  [(state-apply {:knowledge {:knowledge/status :error
                             :knowledge/version nil
                             :knowledge/rule nil
                             :knowledge/error (or message "계획 지식을 불러오지 못했습니다.")}})])

(defn- observations-load-request [state]
  (if-not (read-configured? state)
    []
    (let [observations (:observations state)
          request-id (inc (:observations/sequence observations))]
      [(state-apply {:observations (assoc observations
                                          :observations/status :loading
                                          :observations/request-id request-id
                                          :observations/sequence (inc (:observations/sequence observations))
                                          :observations/error nil)})
       [:http/load-observations request-id]])))

(defn- observations-loaded [state request-id logs]
  (if (and (integer? request-id)
           (= request-id (get-in state [:observations :observations/request-id]))
           (vector? logs))
    [(state-apply {:observations (assoc (:observations state)
                                        :observations/status :loaded
                                        :observations/data logs
                                        :observations/error nil)})]
    []))

(defn- observations-failed [state request-id error]
  (if (and (integer? request-id)
           (= request-id (get-in state [:observations :observations/request-id])))
    [(state-apply {:observations (assoc (:observations state)
                                        :observations/status :error
                                        :observations/error error)})]
    []))

(defn- observations-refresh [state]
  (observations-load-request state))

(declare candidate-evaluate-actions)

(defn- validation-error [message]
  {:kind :validation :message message :status nil :code nil})

(defn- calendar-entry-ids [data]
  (set (map :log/id (concat (:entries data)
                            (:checkpoints data)
                            (:retroactive-recorded data)))))

(defn- calendar-facet-entries [data facet]
  (case facet
    :entries (:entries data)
    :checkpoints (:checkpoints data)
    :retroactive (:retroactive-recorded data)
    []))

(defn- calendar-data-for-day [calendar day]
  (if (= :week (:calendar/view calendar))
    (some (fn [week-day]
            (when (= day (:calendar/day week-day))
              (:calendar/data week-day)))
          (:calendar/week calendar))
    (when (= day (:calendar/day calendar))
      (:calendar/data calendar))))

(defn- calendar-selection-key-valid?
  ([selection-key id]
   (calendar-selection-key-valid? selection-key id nil))
  ([selection-key id day]
   (and (map? selection-key)
        (uuid? id)
        (= id (:calendar/log-id selection-key))
        (date/valid-day? (:calendar/day selection-key))
        (or (nil? day) (= day (:calendar/day selection-key)))
        (contains? #{:entries :checkpoints :retroactive} (:calendar/facet selection-key)))))

(defn- calendar-selected-visible?
  ([calendar selected] (calendar-selected-visible? calendar selected nil))
  ([calendar selected selection-key]
   (if (and selection-key (= selected (:calendar/log-id selection-key)))
     (let [data (calendar-data-for-day calendar (:calendar/day selection-key))]
       (boolean (some #(= selected (:log/id %))
                      (calendar-facet-entries data (:calendar/facet selection-key)))))
     (or (some #(contains? (calendar-entry-ids %) selected)
               (keep :calendar/data (:calendar/week calendar)))
         (contains? (calendar-entry-ids (:calendar/data calendar)) selected)))))

(defn- calendar-key-string [selection-key]
  (when (calendar-selection-key-valid? selection-key (:calendar/log-id selection-key))
    (str (:calendar/day selection-key) "|" (name (:calendar/facet selection-key)) "|" (:calendar/log-id selection-key))))

(defn- calendar-scroll-action [id selection-key]
  [:ui/scroll-to (cond-> {:log-id id}
                   (calendar-key-string selection-key) (assoc :calendar-key (calendar-key-string selection-key)))])

(defn- calendar-load-request
  ([state] (calendar-load-request state {}))
  ([state {:keys [view day preserve-selection?]}]
   (let [calendar (:calendar state)
         view (or view (:calendar/view calendar))
         day (or day (:calendar/day calendar))]
     (cond
       (not (date/valid-day? day))
       []

       (not (read-configured? state))
       [(state-apply
         {:calendar (cond-> (assoc calendar
                                   :calendar/view view
                                   :calendar/day day
                                   :calendar/status :idle
                                   :calendar/request-id nil
                                   :calendar/data nil
                                   :calendar/week []
                                   :calendar/error nil)
                      (not preserve-selection?) (assoc :calendar/selected-id nil :calendar/selected-key nil))})]

       :else
       (let [next-seq (inc (:calendar/sequence calendar))
             request-id next-seq
             days (when (= :week view) (date/week-dates day))
             request {:request-id request-id
                      :view view
                      :day day
                      :days days
                      :zone (:calendar/zone calendar)}]
         [(state-apply
           {:calendar (cond-> (assoc calendar
                                     :calendar/view view
                                     :calendar/day day
                                     :calendar/status :loading
                                     :calendar/request-id request-id
                                     :calendar/sequence next-seq
                                     :calendar/data nil
                                     :calendar/week []
                                     :calendar/error nil)
                        (not preserve-selection?) (assoc :calendar/selected-id nil :calendar/selected-key nil))})
          [:http/load-calendar request]])))))

(defn- calendar-loaded [state request-id data]
  (let [calendar (:calendar state)]
    (if (and (integer? request-id)
             (= request-id (:calendar/request-id calendar))
             (map? data)
             (date/valid-day? (:day data))
             (every? vector? [(:entries data) (:checkpoints data) (:retroactive-recorded data)]))
      (let [next-calendar (assoc calendar
                                 :calendar/day (:day data)
                                 :calendar/zone (or (:zone-id data) (:calendar/zone calendar))
                                 :calendar/status :loaded
                                 :calendar/data (select-keys data
                                                             [:day :zone-id :focus :entries
                                                              :checkpoints :retroactive-recorded])
                                 :calendar/error nil)]
        (cond-> [(state-apply {:calendar next-calendar})]
          (calendar-selected-visible? next-calendar
                                      (:calendar/selected-id next-calendar)
                                      (:calendar/selected-key next-calendar))
          (conj (calendar-scroll-action (:calendar/selected-id next-calendar)
                                        (:calendar/selected-key next-calendar)))))
      [])))

(defn- calendar-week-loaded [state request-id views errors]
  (let [calendar (:calendar state)]
    (if (and (integer? request-id)
             (= request-id (:calendar/request-id calendar))
             (vector? views)
             (vector? errors))
      (let [week-days (date/week-dates (:calendar/day calendar))
            by-day (into {} (map (juxt :day identity)) views)
            error-by-day (into {} (map (juxt :day :error)) errors)
            week (mapv (fn [day]
                         (if-let [view (get by-day day)]
                           {:calendar/day day
                            :calendar/status :loaded
                            :calendar/data (select-keys view
                                                        [:day :zone-id :focus :entries
                                                         :checkpoints :retroactive-recorded])
                            :calendar/error nil}
                           {:calendar/day day
                            :calendar/status :error
                            :calendar/data nil
                            :calendar/error (or (get error-by-day day)
                                                (validation-error "이 날짜를 불러오지 못했습니다."))}))
                       week-days)
            loaded-count (count (filter #(= :loaded (:calendar/status %)) week))
            status (cond
                     (= loaded-count (count week)) :loaded
                     (pos? loaded-count) :partial
                     :else :error)
            next-calendar (assoc calendar
                                 :calendar/status status
                                 :calendar/week week
                                 :calendar/data nil
                                 :calendar/error (when (not= :loaded status)
                                                   {:kind :server
                                                    :message "일부 날짜를 불러오지 못했습니다. 다시 시도할 수 있습니다."
                                                    :status nil}))]
        (cond-> [(state-apply {:calendar next-calendar})]
          (calendar-selected-visible? next-calendar
                                      (:calendar/selected-id next-calendar)
                                      (:calendar/selected-key next-calendar))
          (conj (calendar-scroll-action (:calendar/selected-id next-calendar)
                                        (:calendar/selected-key next-calendar)))))
      [])))

(defn- calendar-failed [state request-id error]
  (let [calendar (:calendar state)]
    (if (and (integer? request-id) (= request-id (:calendar/request-id calendar)))
      [(state-apply {:calendar (assoc calendar
                                      :calendar/status :error
                                      :calendar/data nil
                                      :calendar/week []
                                      :calendar/error (or error
                                                          (validation-error "달력을 불러오지 못했습니다.")))})]
      [])))

(defn- calendar-date-changed [state day]
  (calendar-load-request state {:day day :preserve-selection? false}))

(defn- calendar-go-today [_state]
  [[:host/current-day]])

(defn- session-today-changed [state day]
  (if (date/valid-day? day)
    [(state-apply {:session (assoc (:session state) :session/today day)})]
    []))

(defn- calendar-view-changed [state view]
  (if (contains? #{:day :week} view)
    (calendar-load-request state {:view view :preserve-selection? false})
    []))

(defn- calendar-step [state delta]
  (let [calendar (:calendar state)
        step (if (= :week (:calendar/view calendar)) 7 1)]
    (if-let [day (date/add-days (:calendar/day calendar) (* delta step))]
      (calendar-load-request state {:day day :preserve-selection? false})
      [])))

(defn- calendar-prev [state] (calendar-step state -1))
(defn- calendar-next [state] (calendar-step state 1))

(defn- calendar-reload [state]
  (calendar-load-request state {:preserve-selection? true}))

(defn- calendar-open-day [state day]
  (calendar-load-request state {:day day :view :day :preserve-selection? false}))

(defn- calendar-select-log [state id & [selection-key]]
  (if (uuid? id)
    (let [selection-key (when (calendar-selection-key-valid? selection-key id) selection-key)]
      [(state-apply {:calendar (assoc (:calendar state)
                                      :calendar/selected-id id
                                      :calendar/selected-key selection-key)})
       (calendar-scroll-action id selection-key)])
    []))

(defn- calendar-close-detail [state]
  [(state-apply {:calendar (assoc (:calendar state)
                                  :calendar/selected-id nil
                                  :calendar/selected-key nil)})])

(defn- mention-query [mention-key]
  (when (string? mention-key)
    (let [[scheme value] (str/split mention-key #":" 2)]
      (case scheme
        "handle" {:sign (str "@" value) :scheme :handle}
        "code" {:sign value :scheme :code}
        nil))))

(defn- effort-anchors-load-request [state]
  (if-not (read-configured? state)
    []
    (let [effort (:effort state)
          next-seq (inc (:effort/sequence effort))
          request-id next-seq]
      [(state-apply {:effort (assoc effort
                                    :effort/anchors-status :loading
                                    :effort/anchors-request-id request-id
                                    :effort/sequence next-seq
                                    :effort/anchors-error nil)})
       [:http/load-anchors {:request-id request-id}]])))

(defn- effort-anchors-loaded [state request-id anchors]
  (let [effort (:effort state)]
    (if (and (integer? request-id)
             (= request-id (:effort/anchors-request-id effort))
             (vector? anchors))
      [(state-apply {:effort (assoc effort
                                    :effort/anchors-status :loaded
                                    :effort/anchors anchors
                                    :effort/anchors-error nil)})]
      [])))

(defn- effort-anchors-failed [state request-id error]
  (let [effort (:effort state)]
    (if (and (integer? request-id) (= request-id (:effort/anchors-request-id effort)))
      [(state-apply
        {:effort (assoc effort
                        :effort/anchors-status :error
                        :effort/anchors-error (or error
                                                  (validation-error "앵커 목록을 불러오지 못했습니다.")))})]
      [])))

(defn- effort-resolve-request [state sign scheme]
  (if-not (read-configured? state)
    []
    (let [effort (:effort state)
          next-seq (inc (:effort/sequence effort))
          request-id next-seq]
      [(state-apply {:effort (assoc effort
                                    :effort/query (str sign)
                                    :effort/query-status :loading
                                    :effort/query-request-id request-id
                                    :effort/sequence next-seq
                                    :effort/query-result nil
                                    :effort/query-error nil
                                    :effort/candidates []
                                    :effort/selected-id nil
                                    :effort/detail nil
                                    :effort/detail-status :idle
                                    :effort/detail-error nil
                                    :effort/refs nil
                                    :effort/refs-status :idle
                                    :effort/refs-error nil)})
       [:http/resolve-anchor {:request-id request-id
                              :sign sign
                              :scheme scheme}]])))

(defn- effort-search [state]
  (let [query (str/trim (or (get-in state [:effort :effort/query]) ""))]
    (cond
      (str/blank? query)
      [(state-apply {:effort (assoc (:effort state)
                                    :effort/query-status :idle
                                    :effort/query-error (validation-error "지칭을 입력해 주세요."))})]

      :else
      (effort-resolve-request state query nil))))

(defn- effort-query-changed [state value]
  [(state-apply {:effort (assoc (:effort state)
                                :effort/query (or value "")
                                :effort/query-error nil)})])

(defn- effort-selection-state [effort id]
  (let [detail-id (inc (:effort/sequence effort))
        refs-id (inc detail-id)]
    (assoc effort
           :effort/sequence refs-id
           :effort/selected-id id
           :effort/detail-status :loading
           :effort/detail-request-id detail-id
           :effort/detail nil
           :effort/detail-error nil
           :effort/refs-status :loading
           :effort/refs-request-id refs-id
           :effort/refs nil
           :effort/refs-error nil)))

(defn- effort-anchor-load-actions [state id]
  (if (and (uuid? id) (read-configured? state))
    (let [effort (:effort state)
          next-effort (effort-selection-state effort id)]
      [(state-apply {:effort next-effort})
       [:http/load-anchor-detail
        {:request-id (:effort/detail-request-id next-effort) :id id}]
       [:http/load-refs
        {:request-id (:effort/refs-request-id next-effort) :id id}]])
    []))

(defn- effort-open-anchor [state id] (effort-anchor-load-actions state id))

(defn- effort-select [state id] (effort-open-anchor state id))

(defn- effort-select-candidate [state candidate]
  (if (and (map? candidate) (uuid? (:desig/target candidate)))
    (effort-open-anchor state (:desig/target candidate))
    []))

(defn- effort-resolved [state request-id result]
  (let [effort (:effort state)
        status (when (map? result) (:status result))]
    (if (and (integer? request-id)
             (= request-id (:effort/query-request-id effort))
             (contains? #{:resolved :redirected :ambiguous :not-found} status))
      (let [anchor-id (when (contains? #{:resolved :redirected} status)
                        (get-in result [:anchor :anchor/id]))]
        (if-let [anchor-id anchor-id]
          (let [base-effort (assoc effort
                                   :effort/query-status status
                                   :effort/query-result result
                                   :effort/query-error nil
                                   :effort/candidates []
                                   :effort/selected-id anchor-id)]
            (effort-anchor-load-actions (assoc state :effort base-effort) anchor-id))
          [(state-apply
            {:effort (assoc effort
                            :effort/query-status status
                            :effort/query-result result
                            :effort/query-error nil
                            :effort/candidates []
                            :effort/selected-id nil
                            :effort/detail nil
                            :effort/detail-status :idle
                            :effort/refs nil
                            :effort/refs-status :idle)})]))
      [])))

(defn- effort-candidates [state request-id candidates]
  (let [effort (:effort state)]
    (if (and (integer? request-id)
             (= request-id (:effort/query-request-id effort))
             (vector? candidates))
      [(state-apply {:effort (assoc effort :effort/candidates candidates)})]
      [])))

(defn- effort-query-failed [state request-id error]
  (let [effort (:effort state)]
    (if (and (integer? request-id) (= request-id (:effort/query-request-id effort)))
      [(state-apply {:effort (assoc effort
                                    :effort/query-status :error
                                    :effort/query-error (or error
                                                            (validation-error "앵커를 찾지 못했습니다.")))})]
      [])))

(defn- effort-detail-loaded [state request-id detail]
  (let [effort (:effort state)]
    (if (and (integer? request-id)
             (= request-id (:effort/detail-request-id effort))
             (map? detail)
             (map? (:anchor detail)))
      [(state-apply {:effort (assoc effort
                                    :effort/detail-status :loaded
                                    :effort/detail detail
                                    :effort/detail-error nil)})]
      [])))

(defn- effort-detail-failed [state request-id error]
  (let [effort (:effort state)]
    (if (and (integer? request-id) (= request-id (:effort/detail-request-id effort)))
      [(state-apply {:effort (assoc effort
                                    :effort/detail-status :error
                                    :effort/detail-error (or error
                                                             (validation-error "앵커를 불러오지 못했습니다.")))})]
      [])))

(defn- effort-refs-loaded [state request-id refs]
  (let [effort (:effort state)]
    (if (and (integer? request-id)
             (= request-id (:effort/refs-request-id effort))
             (map? refs)
             (vector? (:logs refs)))
      [(state-apply {:effort (assoc effort
                                    :effort/refs-status :loaded
                                    :effort/refs refs
                                    :effort/refs-error nil)})]
      [])))

(defn- effort-refs-failed [state request-id error]
  (let [effort (:effort state)]
    (if (and (integer? request-id) (= request-id (:effort/refs-request-id effort)))
      [(state-apply {:effort (assoc effort
                                    :effort/refs-status :error
                                    :effort/refs-error (or error
                                                           (validation-error "관련 기록을 불러오지 못했습니다.")))})]
      [])))

(defn- effort-open-log [state day id facet]
  (if (and (date/valid-day? day) (uuid? id) (contains? #{:entries :checkpoints :retroactive} facet))
    (let [calendar (:calendar state)
          selection-key {:calendar/log-id id :calendar/day day :calendar/facet facet}
          next-state (assoc state
                            :mode :calendar
                            :calendar (assoc calendar
                                             :calendar/day day
                                             :calendar/selected-id id
                                             :calendar/selected-key selection-key))]
      (into [(state-apply {:mode :calendar
                           :calendar (:calendar next-state)})]
            (calendar-load-request next-state {:day day :preserve-selection? true})))
    []))

(defn- effort-return-calendar [state]
  (if-let [return (:calendar/return (:calendar state))]
    (let [calendar (:calendar state)
          next-state (assoc state
                            :mode :calendar
                            :calendar (assoc calendar
                                             :calendar/day (:calendar/day return)
                                             :calendar/selected-id (:calendar/selected-id return)))]
      (into [(state-apply {:mode :calendar
                           :calendar (:calendar next-state)})]
            (calendar-load-request next-state
                                   {:day (:calendar/day return)
                                    :preserve-selection? true})))
    []))

(defn- calendar-open-mention [state mention-key]
  (if-let [{:keys [sign scheme]} (mention-query mention-key)]
    (let [calendar (:calendar state)
          next-state (-> state
                         (assoc :mode :effort)
                         (assoc-in [:calendar :calendar/return]
                                   {:calendar/day (:calendar/day calendar)
                                    :calendar/selected-id (:calendar/selected-id calendar)
                                    :calendar/selected-key (:calendar/selected-key calendar)}))
          effort (:effort next-state)
          query-id (inc (:effort/sequence effort))
          anchors-id (inc query-id)
          next-effort (assoc effort
                             :effort/sequence anchors-id
                             :effort/query (str sign)
                             :effort/query-status :loading
                             :effort/query-request-id query-id
                             :effort/query-result nil
                             :effort/query-error nil
                             :effort/candidates []
                             :effort/selected-id nil
                             :effort/detail nil
                             :effort/detail-status :idle
                             :effort/detail-error nil
                             :effort/refs nil
                             :effort/refs-status :idle
                             :effort/refs-error nil
                             :effort/anchors-status :loading
                             :effort/anchors-request-id anchors-id
                             :effort/anchors-error nil)]
      [(state-apply {:mode :effort
                     :calendar (:calendar next-state)
                     :effort next-effort})
       [:http/resolve-anchor {:request-id query-id
                              :sign sign
                              :scheme scheme}]
       [:http/load-anchors {:request-id anchors-id}]])
    []))

(defn- horizon-load-request [state]
  (if-not (read-configured? state)
    []
    (let [horizon (:horizon state)
          next-seq (inc (:horizon/sequence horizon))
          request-id next-seq]
      [(state-apply {:horizon (assoc horizon
                                     :horizon/status :loading
                                     :horizon/request-id request-id
                                     :horizon/sequence next-seq
                                     :horizon/data nil
                                     :horizon/error nil
                                     :horizon/queue-status :loading
                                     :horizon/queue nil
                                     :horizon/queue-error nil)})
       [:http/load-horizon {:request-id request-id :lens (:horizon/lens horizon)}]])))

(defn- horizon-lens-changed [state lens]
  (if (contains? #{:work :review :all} lens)
    (let [next-state (assoc-in state [:horizon :horizon/lens] lens)]
      (into [(state-apply {:horizon (assoc (:horizon state) :horizon/lens lens)})]
            (horizon-load-request next-state)))
    []))

(defn- horizon-retry [state] (horizon-load-request state))

(defn- horizon-open-anchor [state id]
  (if (uuid? id)
    (let [effort (:effort state)
          anchors-id (inc (:effort/sequence effort))
          detail-id (inc anchors-id)
          refs-id (inc detail-id)
          next-effort (assoc effort
                             :effort/sequence refs-id
                             :effort/anchors-status :loading
                             :effort/anchors-request-id anchors-id
                             :effort/anchors-error nil
                             :effort/selected-id id
                             :effort/detail-status :loading
                             :effort/detail-request-id detail-id
                             :effort/detail nil
                             :effort/detail-error nil
                             :effort/refs-status :loading
                             :effort/refs-request-id refs-id
                             :effort/refs nil
                             :effort/refs-error nil)]
      [(state-apply {:mode :effort :effort next-effort})
       [:http/load-anchors {:request-id anchors-id}]
       [:http/load-anchor-detail {:request-id detail-id :id id}]
       [:http/load-refs {:request-id refs-id :id id}]])
    []))

(defn- horizon-loaded [state request-id data]
  (let [horizon (:horizon state)]
    (if (and (integer? request-id)
             (= request-id (:horizon/request-id horizon))
             (map? data)
             (vector? (:items data))
             (map? (:summary data))
             (map? (:lens data)))
      [(state-apply {:horizon (assoc horizon
                                     :horizon/status :loaded
                                     :horizon/data data
                                     :horizon/error nil)})]
      [])))

(defn- horizon-failed [state request-id error]
  (let [horizon (:horizon state)]
    (if (and (integer? request-id) (= request-id (:horizon/request-id horizon)))
      [(state-apply {:horizon (assoc horizon
                                     :horizon/status :error
                                     :horizon/data nil
                                     :horizon/error (or error
                                                        (validation-error "시야를 불러오지 못했습니다.")))})]
      [])))

(defn- horizon-queue-loaded [state request-id data]
  (let [horizon (:horizon state)]
    (if (and (integer? request-id)
             (= request-id (:horizon/request-id horizon))
             (map? data)
             (vector? (:items data)))
      [(state-apply {:horizon (assoc horizon
                                     :horizon/queue-status :loaded
                                     :horizon/queue data
                                     :horizon/queue-error nil)})]
      [])))

(defn- horizon-queue-failed [state request-id error]
  (let [horizon (:horizon state)]
    (if (and (integer? request-id) (= request-id (:horizon/request-id horizon)))
      [(state-apply {:horizon (assoc horizon
                                     :horizon/queue-status :error
                                     :horizon/queue nil
                                     :horizon/queue-error (or error
                                                              (validation-error "임박한 작업을 불러오지 못했습니다.")))})]
      [])))

(defn- clear-window-resolution [candidate]
  (assoc candidate :candidate/window-status :idle
         :candidate/request-id nil
         :candidate/resolved nil
         :candidate/error nil))

(defn- candidate-set [state field value]
  (let [candidate (:candidate state)]
    (if-not (contains? candidate-fields field)
      []
      (let [time-change? (contains? candidate-time-fields field)
            [next-candidate error]
            (cond
              (= field :candidate/name)
              [(assoc candidate :candidate/name (or value "")) nil]

              (= field :candidate/estimate-min)
              [(assoc candidate :candidate/estimate-min
                      (when-not (str/blank? (str value)) (parse-positive-int value))) nil]

              (contains? #{:candidate/continuous? :candidate/call-cancelled?} field)
              [(assoc candidate field (boolean value)) nil]

              (= field :candidate/prerequisites)
              (let [value (if (keyword? value) value (keyword (str value)))]
                (if (contains? #{:unknown :met :unmet} value)
                  [(assoc candidate field value) nil]
                  [candidate (validation-error "선행 준비 값을 해석하지 못했습니다.")]))

              (= field :candidate/equipment)
              (let [value (if (keyword? value) value (keyword (str value)))]
                (if (contains? #{:unknown :ready :unavailable} value)
                  [(assoc candidate field value) nil]
                  [candidate (validation-error "장비 값을 해석하지 못했습니다.")]))

              :else
              (let [text (some-> value str str/trim)
                    local-time (when-not (str/blank? text)
                                 (when (date/valid-local-time? text) text))]
                (if (and (not (str/blank? text)) (nil? local-time))
                  [candidate (validation-error "시간은 HH:mm 형식으로 입력해 주세요.")]
                  [(assoc candidate field local-time) nil])))]
        (if error
          [(state-apply {:candidate (assoc candidate :candidate/error error)})]
          (let [cleared (cond-> next-candidate
                          (or time-change? (= field :candidate/call-cancelled?))
                          clear-window-resolution)
                next-state (assoc state :candidate cleared)]
            (if (and (= field :candidate/call-cancelled?)
                     (= :resolved (get-in state [:candidate :candidate/window-status])))
              (candidate-evaluate-actions next-state)
              [(state-apply {:candidate cleared})])))))))

(defn- candidate-evaluate-actions [state]
  (let [candidate (:candidate state)
        request-id (inc (:candidate/sequence candidate))
        host (candidate-api/host-window-request state request-id)
        base (assoc candidate
                    :candidate/sequence (inc (:candidate/sequence candidate))
                    :candidate/error nil)]
    (cond
      (:error host)
      [(state-apply {:candidate (assoc base
                                       :candidate/window-status :error
                                       :candidate/request-id nil
                                       :candidate/resolved nil
                                       :candidate/error (validation-error (:error host)))})]

      (:missing host)
      [(state-apply {:candidate (assoc base
                                       :candidate/window-status :unresolved
                                       :candidate/request-id nil
                                       :candidate/resolved nil)})]

      :else
      [(state-apply {:candidate (assoc base
                                       :candidate/window-status :resolving
                                       :candidate/request-id request-id
                                       :candidate/resolved nil)})
       [:host/resolve-candidate-window (:request host)]])))

(defn- candidate-load-demo [state]
  (let [candidate (:candidate state)
        demo (assoc candidate
                    :candidate/demo? true
                    :candidate/name "검사 오류 재현"
                    :candidate/estimate-min 35
                    :candidate/continuous? true
                    :candidate/window-start "19:00"
                    :candidate/window-end "21:00"
                    :candidate/prep-start "19:00"
                    :candidate/prep-end "19:15"
                    :candidate/appointment1-start "19:40"
                    :candidate/appointment1-end "20:10"
                    :candidate/appointment2-start "20:00"
                    :candidate/appointment2-end "20:20"
                    :candidate/finish-start "20:50"
                    :candidate/finish-end "21:00"
                    :candidate/prerequisites :met
                    :candidate/equipment :ready
                    :candidate/call-cancelled? false
                    :candidate/selected nil
                    :candidate/deferred? false
                    :candidate/show-evidence? false
                    :candidate/observation-ids []
                    :candidate/error nil)
        next-state (assoc state :candidate demo)]
    (candidate-evaluate-actions next-state)))

(defn- candidate-reset [state]
  (let [candidate (:candidate state)
        cleared (assoc candidate
                       :candidate/demo? false
                       :candidate/name ""
                       :candidate/estimate-min nil
                       :candidate/continuous? true
                       :candidate/window-start nil
                       :candidate/window-end nil
                       :candidate/prep-start nil
                       :candidate/prep-end nil
                       :candidate/appointment1-start nil
                       :candidate/appointment1-end nil
                       :candidate/appointment2-start nil
                       :candidate/appointment2-end nil
                       :candidate/finish-start nil
                       :candidate/finish-end nil
                       :candidate/prerequisites :unknown
                       :candidate/equipment :unknown
                       :candidate/call-cancelled? false
                       :candidate/selected nil
                       :candidate/deferred? false
                       :candidate/show-evidence? false
                       :candidate/window-status :idle
                       :candidate/request-id nil
                       :candidate/resolved nil
                       :candidate/error nil
                       :candidate/observation-ids [])]
    [(state-apply {:candidate cleared})]))

(defn- candidate-evaluate [state]
  (candidate-evaluate-actions state))

(defn- candidate-window-resolved [state request-id resolved]
  (let [candidate (:candidate state)]
    (if (and (integer? request-id)
             (= request-id (:candidate/request-id candidate))
             (= :resolving (:candidate/window-status candidate)))
      [(state-apply {:candidate (assoc candidate
                                       :candidate/window-status :resolved
                                       :candidate/resolved resolved
                                       :candidate/error nil)})]
      [])))

(defn- candidate-window-failed [state request-id error]
  (let [candidate (:candidate state)]
    (if (and (integer? request-id)
             (= request-id (:candidate/request-id candidate)))
      [(state-apply {:candidate (assoc candidate
                                       :candidate/window-status :error
                                       :candidate/resolved nil
                                       :candidate/error error)})]
      [])))

(defn- candidate-select [state kind]
  (if (contains? #{:main :precheck} kind)
    [(state-apply {:candidate (assoc (:candidate state) :candidate/selected kind)})]
    []))

(defn- candidate-record [state kind]
  (let [candidate (:candidate state)
        capture (:capture state)]
    (if (or (:candidate/demo? candidate)
            (not (contains? #{:main :precheck} kind))
            (contains? #{:preparing :sending} (:capture/status capture)))
      []
      (let [title (candidate-api/action-title candidate kind)]
        [(state-apply {:mode :capture
                       :candidate (assoc candidate :candidate/selected kind)
                       :capture (assoc capture
                                       :capture/context {:capture/action-kind kind
                                                         :capture/action-title title}
                                       :capture/spent-min ""
                                       :capture/outcome nil
                                       :capture/resume ""
                                       :capture/receipt nil
                                       :capture/error nil
                                       :capture/status :editing)})]))))

(defn- candidate-defer [state]
  [(state-apply {:candidate (assoc (:candidate state)
                                   :candidate/deferred? true
                                   :candidate/show-evidence? false)})])

(defn- candidate-reconsider [state]
  [(state-apply {:candidate (assoc (:candidate state) :candidate/deferred? false)})])

(defn- candidate-toggle-evidence [state]
  [(state-apply {:candidate (update (:candidate state) :candidate/show-evidence? not)})])

(defn- candidate-toggle-observation [state id]
  (let [ids (get-in state [:candidate :candidate/observation-ids])]
    (if (uuid? id)
      [(state-apply {:candidate (assoc (:candidate state)
                                       :candidate/observation-ids
                                       (if (some #(= id %) ids)
                                         (vec (remove #(= id %) ids))
                                         (conj (vec ids) id)))})]
      [])))

(defn- outbox-reload [state]
  [(state-apply {:outbox (assoc (:outbox state)
                                :outbox/status :loading
                                :outbox/error nil)})
   [:outbox/load]])

(defn- outbox-loaded [state items]
  (if (vector? items)
    (let [next-outbox (assoc (:outbox state)
                             :outbox/status :ready
                             :outbox/items items
                             :outbox/error nil)
          next-state (assoc state :outbox next-outbox)
          flush-effect (outbox-flush-effect next-state :auto [])]
      (cond-> [(state-apply {:outbox next-outbox})]
        flush-effect (conj flush-effect)))
    [(state-apply {:outbox (assoc (:outbox state)
                                  :outbox/status :error
                                  :outbox/error "대기열을 불러오지 못했습니다.")})]))

(defn- outbox-load-failed [state message]
  [(state-apply {:outbox (assoc (:outbox state)
                                :outbox/status :error
                                :outbox/error (or message "대기열을 불러오지 못했습니다."))})])

(defn- replace-outbox-item [items item]
  (conj (vec (remove #(= (:outbox/id item) (:outbox/id %)) items)) item))

(defn- update-outbox-item [items id f]
  (mapv #(if (= id (:outbox/id %)) (f %) %) items))

(defn- outbox-enqueued [state item]
  (let [capture (:capture state)
        pending (:capture/pending capture)
        id (:outbox/id item)
        next-outbox (assoc (:outbox state)
                           :outbox/status :ready
                           :outbox/items (replace-outbox-item (get-in state [:outbox :outbox/items]) item)
                           :outbox/error nil)
        next-capture (if (= id (:log/id pending))
                       (assoc capture
                              :capture/status :queued
                              :capture/error nil)
                       capture)
        next-state (assoc state :outbox next-outbox :capture next-capture)
        flush-effect (outbox-flush-effect next-state :auto [])]
    (cond-> [(state-apply {:outbox next-outbox :capture next-capture})]
      flush-effect (conj flush-effect))))

(defn- outbox-enqueue-failed [state id error]
  (let [pending (get-in state [:capture :capture/pending])]
    (if (= id (:log/id pending))
      [(state-apply {:capture (assoc (:capture state)
                                     :capture/status :error
                                     :capture/error error)})]
      [])))

(defn- outbox-sending [state id]
  (let [capture (:capture state)
        pending (:capture/pending capture)
        next-capture (if (= id (:log/id pending))
                       (assoc capture
                              :capture/status :sending
                              :capture/error nil)
                       capture)]
    [(state-apply {:outbox (assoc (:outbox state)
                                  :outbox/status :ready
                                  :outbox/items (update-outbox-item
                                                 (get-in state [:outbox :outbox/items])
                                                 id
                                                 #(assoc % :outbox/status :sending))
                                  :outbox/error nil)
                   :capture next-capture})]))

(defn- outbox-ack [state id inserted skipped day confirmed-at]
  (let [outbox (:outbox state)
        next-outbox (assoc outbox
                           :outbox/items (vec (remove #(= id (:outbox/id %))
                                                      (:outbox/items outbox)))
                           :outbox/receipt {:outbox/id id
                                            :outbox/inserted inserted
                                            :outbox/skipped skipped
                                            :outbox/day day
                                            :outbox/confirmed-at confirmed-at})
        next-state (assoc state :outbox next-outbox)
        confirm-actions (capture-confirm state id inserted skipped)
        base (into [(state-apply {:outbox next-outbox})] confirm-actions)]
    (if (and (uuid? id) (nat-int? inserted) (nat-int? skipped)
             (date/valid-day? day) (pos? (+ inserted skipped)))
      (into base (capture-reload-actions next-state day))
      base)))

(defn- outbox-failed [state id status error attempts next-attempt-at]
  (let [outbox (:outbox state)
        next-outbox (update outbox
                            :outbox/items
                            update-outbox-item
                            id
                            #(assoc % :outbox/status status
                                    :outbox/error error
                                    :outbox/attempts attempts
                                    :outbox/next-attempt-at next-attempt-at
                                    :outbox/updated-at (or next-attempt-at
                                                           (:outbox/updated-at %))))
        next-state (assoc state :outbox next-outbox)]
    (into [(state-apply {:outbox next-outbox})]
          (capture-fail next-state id error))))

(defn- outbox-retry [state id]
  (if (some #(= id (:outbox/id %)) (get-in state [:outbox :outbox/items]))
    (let [flush-effect (outbox-flush-effect state :manual [id])]
      (cond-> [] flush-effect (conj flush-effect)))
    []))

(defn- outbox-drain [state]
  (if-let [effect (outbox-flush-effect state :auto [])]
    [effect]
    []))

(defn- outbox-remove [state id]
  (if (some #(= id (:outbox/id %)) (get-in state [:outbox :outbox/items]))
    [[:outbox/remove-request id]]
    []))

(defn- outbox-removed [state id]
  (let [capture (:capture state)
        pending (:capture/pending capture)
        next-capture (if (= id (:log/id pending))
                       (assoc capture
                              :capture/pending nil
                              :capture/status :editing
                              :capture/error nil)
                       capture)]
    [(state-apply {:outbox (assoc (:outbox state)
                                  :outbox/items (vec (remove #(= id (:outbox/id %))
                                                             (get-in state [:outbox :outbox/items])))
                                  :outbox/error nil)
                   :capture next-capture})]))

(defn- outbox-remove-failed [state message]
  [(state-apply {:outbox (assoc (:outbox state)
                                :outbox/error (or message
                                                  "대기열에서 삭제하지 못했습니다."))})])

(defn- capture-field [state field value]
  (let [capture (:capture state)]
    [(state-apply {:capture (assoc capture field value
                                   :capture/error nil)})]))

(defn- capture-spent-changed [state value]
  (capture-field state :capture/spent-min (or value "")))

(defn- capture-outcome-changed [state value]
  (let [outcome (cond
                  (contains? #{:completed :incomplete :not-started} value) value
                  (= "completed" value) :completed
                  (= "incomplete" value) :incomplete
                  (= "not-started" value) :not-started
                  :else nil)]
    (capture-field state :capture/outcome outcome)))

(defn- capture-resume-changed [state value]
  (capture-field state :capture/resume (or value "")))

(def ^:private expanders
  {:ui/theme-toggle theme-toggle
   :ui/set-theme set-theme
   :ui/open-connection open-connection
   :ui/close-connection close-connection
   :ui/toggle-sidebar toggle-sidebar
   :ui/viewport-changed viewport-changed
   :ui/online-changed online-changed
   :ui/mode-changed mode-changed
   :ui/notice ui-notice
   :ui/dismiss-notice dismiss-notice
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
   :connection/restore connection-restore
   :capture/input capture-input
   :capture/submit capture-submit
   :capture/preparation-failed capture-preparation-failed
   :capture/prepared capture-prepared
   :capture/ack capture-ack
   :capture/fail capture-fail
   :capture/retry capture-retry
   :outbox/reload outbox-reload
   :outbox/loaded outbox-loaded
   :outbox/load-failed outbox-load-failed
   :outbox/enqueued outbox-enqueued
   :outbox/enqueue-failed outbox-enqueue-failed
   :outbox/sending outbox-sending
   :outbox/ack outbox-ack
   :outbox/failed outbox-failed
   :outbox/retry outbox-retry
   :outbox/remove outbox-remove
   :outbox/removed outbox-removed
   :outbox/remove-failed outbox-remove-failed
   :outbox/drain outbox-drain
   :capture/spent-changed capture-spent-changed
   :capture/outcome-changed capture-outcome-changed
   :capture/resume-changed capture-resume-changed
   :calendar/load calendar-reload
   :calendar/reload calendar-reload
   :calendar/date-changed calendar-date-changed
   :calendar/go-today calendar-go-today
   :session/today-changed session-today-changed
   :calendar/view-changed calendar-view-changed
   :calendar/open-day calendar-open-day
   :calendar/prev calendar-prev
   :calendar/next calendar-next
   :calendar/retry calendar-reload
   :calendar/select-log calendar-select-log
   :calendar/close-detail calendar-close-detail
   :calendar/open-mention calendar-open-mention
   :calendar/loaded calendar-loaded
   :calendar/week-loaded calendar-week-loaded
   :calendar/failed calendar-failed
   :effort/reload-anchors effort-anchors-load-request
   :effort/anchors-loaded effort-anchors-loaded
   :effort/anchors-failed effort-anchors-failed
   :effort/query-changed effort-query-changed
   :effort/search effort-search
   :effort/select effort-select
   :effort/select-candidate effort-select-candidate
   :effort/resolved effort-resolved
   :effort/candidates effort-candidates
   :effort/query-failed effort-query-failed
   :effort/detail-loaded effort-detail-loaded
   :effort/detail-failed effort-detail-failed
   :effort/refs-loaded effort-refs-loaded
   :effort/refs-failed effort-refs-failed
   :effort/open-log effort-open-log
   :effort/return-calendar effort-return-calendar
   :horizon/load horizon-retry
   :horizon/retry horizon-retry
   :horizon/lens-changed horizon-lens-changed
   :horizon/loaded horizon-loaded
   :horizon/failed horizon-failed
   :horizon/queue-loaded horizon-queue-loaded
   :horizon/queue-failed horizon-queue-failed
   :horizon/open-anchor horizon-open-anchor
   :knowledge/load knowledge-load
   :knowledge/loaded knowledge-loaded
   :knowledge/failed knowledge-failed
   :observations/refresh observations-refresh
   :observations/loaded observations-loaded
   :observations/failed observations-failed
   :candidate/set candidate-set
   :candidate/load-demo candidate-load-demo
   :candidate/reset candidate-reset
   :candidate/evaluate candidate-evaluate
   :candidate/window-resolved candidate-window-resolved
   :candidate/window-failed candidate-window-failed
   :candidate/select candidate-select
   :candidate/record candidate-record
   :candidate/defer candidate-defer
   :candidate/reconsider candidate-reconsider
   :candidate/toggle-evidence candidate-toggle-evidence
   :candidate/toggle-observation candidate-toggle-observation})

(def expandable-actions (set (keys expanders)))

(defn expand
  "Expand a UI action into state patches and explicit host effects.
  Unknown or host-effect actions pass through unchanged for Nexus."
  [state action]
  (if-let [expander (get expanders (first action))]
    (apply expander state (rest action))
    [action]))
