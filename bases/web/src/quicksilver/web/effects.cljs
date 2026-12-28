(ns quicksilver.web.effects
  "Nexus effect handlers. Environment-dependent work (clock, UUID, fetch, memory
  credentials, DOM rendering) lives here; product decisions stay in workbench."
  (:require [cljs.reader :as edn]
            [clojure.string :as str]
            [quicksilver.id.api :as id]
            [quicksilver.log.api :as log]
            [quicksilver.web.credentials :as credentials]
            [quicksilver.web.http :as http]
            [quicksilver.web.outbox :as outbox]
            [quicksilver.web.session :as session]))

(defn- dispatch! [ctx actions]
  ((:dispatch ctx) actions))

(defn- auth? [status]
  (contains? #{401 403} status))

(declare day-view-error)

(defn- zoned-parts [date zone]
  (let [formatter (js/Intl.DateTimeFormat.
                   "en-GB" #js {:timeZone zone :calendar "iso8601"
                                :numberingSystem "latn" :year "numeric"
                                :month "2-digit" :day "2-digit"
                                :hour "2-digit" :minute "2-digit"
                                :hourCycle "h23"})
        parts (.formatToParts formatter date)
        values (into {} (map (fn [part] [(.-type part) (.-value part)])
                             (array-seq parts)))]
    {:year (js/parseInt (get values "year") 10)
     :month (js/parseInt (get values "month") 10)
     :day (js/parseInt (get values "day") 10)
     :hour (js/parseInt (get values "hour") 10)
     :minute (js/parseInt (get values "minute") 10)}))

(defn- local-time->date
  "Resolve a local YYYY-MM-DD + HH:mm in an IANA zone to an absolute instant.
  The iterative adjustment handles common offset and DST transitions; a time that
  does not exist (for example the spring-forward gap) returns nil."
  [day hm zone]
  (let [[year month date] (map #(js/parseInt % 10) (str/split day #"-"))
        [hour minute] (map #(js/parseInt % 10) (str/split hm #":"))
        desired (js/Date.UTC year (dec month) date hour minute 0 0)
        candidate (js/Date. desired)]
    (when (js/Number.isFinite (.getTime candidate))
      (loop [attempt 0 current candidate]
        (let [{actual-year :year actual-month :month actual-day :day
               actual-hour :hour actual-minute :minute} (zoned-parts current zone)
              actual (js/Date.UTC actual-year (dec actual-month) actual-day
                                  actual-hour actual-minute 0 0)
              difference (- desired actual)]
          (cond
            (zero? difference)
            (when (and (= actual-year year)
                       (= actual-month month)
                       (= actual-day date)
                       (= actual-hour hour)
                       (= actual-minute minute))
              current)

            (< attempt 4)
            (recur (inc attempt) (js/Date. (+ (.getTime current) difference)))

            :else nil))))))

(defn- candidate-window-error []
  {:kind :validation
   :message "가용 시간을 이 시간대의 절대 시각으로 변환하지 못했습니다."
   :status nil
   :code nil})

(defn- resolve-candidate-window! [ctx _system {:keys [request-id day zone window occupied]}]
  (try
    (let [resolve-interval (fn [[start finish]]
                             (let [start-date (local-time->date day start zone)
                                   finish-date (local-time->date day finish zone)]
                               (when (and start-date finish-date
                                          (< (.getTime start-date) (.getTime finish-date)))
                                 [start-date finish-date])))
          bounds (resolve-interval window)
          intervals (mapv resolve-interval (or occupied []))]
      (if (and bounds (every? some? intervals))
        (dispatch! ctx [[:candidate/window-resolved request-id
                         {:candidate/bounds bounds
                          :candidate/occupied intervals}]])
        (dispatch! ctx [[:candidate/window-failed request-id (candidate-window-error)]])))
    (catch :default _
      (dispatch! ctx [[:candidate/window-failed request-id (candidate-window-error)]]))))

(defn- load-knowledge! [ctx _system]
  (-> (http/request! {:path "/knowledge/planning.edn" :timeout-ms 8000})
      (.then (fn [result]
               (if (and (:ok result)
                        (= 200 (:status result))
                        (map? (:data result)))
                 (dispatch! ctx [[:knowledge/loaded (:data result)]])
                 (dispatch! ctx [[:knowledge/failed "계획 지식을 불러오지 못했습니다."]]))))
      (.catch (fn [_]
                (dispatch! ctx [[:knowledge/failed "계획 지식을 불러오지 못했습니다."]])))))

(defn- load-observations! [ctx _system request-id]
  (-> (http/request! {:path "/q/logs"
                      :timeout-ms 12000})
      (.then (fn [result]
               (let [envelope (:data result)
                     logs (:data envelope)]
                 (if (and (:ok result)
                          (= 200 (:status result))
                          (true? (:ok envelope))
                          (vector? logs))
                   (dispatch! ctx [[:observations/loaded request-id logs]])
                   (dispatch! ctx [[:observations/failed request-id (day-view-error result)]])))))
      (.catch (fn [_]
                (dispatch! ctx [[:observations/failed request-id
                                 {:kind :network
                                  :message "서버에 연결할 수 없습니다. 연결을 확인해 주세요."}]])))))

(defn- keyword-or [value fallback]
  (cond
    (keyword? value) value
    (and (string? value) (not (str/blank? value))) (keyword value)
    :else fallback))

(defn- checked-map
  ([health auth-mode read-role append-role read? append? error]
   (checked-map health auth-mode read-role append-role read? append? error false))
  ([health auth-mode read-role append-role read? append? error restore?]
   {:connection/health health
    :connection/auth-mode auth-mode
    :connection/read-role read-role
    :connection/append-role append-role
    :connection/read-configured? read?
    :connection/append-configured? append?
    :connection/session-remembered? nil
    :connection/error error
    :connection/restore? restore?}))

(defn- session-error [result]
  (or (get-in result [:data :error])
      (:error result)
      (case (:kind result)
        :timeout "세션 요청이 지연되었습니다."
        :network "서버에 연결할 수 없습니다."
        (case (:status result)
          401 "세션이 없거나 만료되었습니다."
          403 "요청을 확인하지 못했습니다."
          "세션 서버에 연결할 수 없습니다."))))

(defn- session-result [result restore?]
  (let [data (:data result)
        authenticated? (and (:ok result)
                            (= 200 (:status result))
                            (true? (:authenticated data)))
        reachable? (or (:ok result)
                       (and (integer? (:status result))
                            (>= (:status result) 400)
                            (< (:status result) 500)))]
    (cond
      authenticated?
      (assoc (checked-map :ok
                          (keyword-or (:authMode data) :unknown)
                          (keyword-or (:readRole data) nil)
                          (keyword-or (:appendRole data) nil)
                          (true? (:readConfigured data))
                          (true? (:appendConfigured data))
                          nil)
             :connection/restore? restore?
             :connection/session-remembered? (true? (:remember data)))

      (and (:ok result)
           (= 200 (:status result))
           (false? (:authenticated data)))
      (assoc (checked-map :ok :unknown nil nil false false nil)
             :connection/restore? restore?)

      :else
      (assoc (checked-map (if reachable? :ok :error)
                          :unknown
                          nil nil false false
                          (session-error result))
             :connection/restore? restore?))))

(defn- clear-credential-inputs! []
  (doseq [id ["qs-read-token" "qs-append-token"]
          :let [element (js/document.getElementById id)]]
    (when element (set! (.-value element) ""))))

(defn- restore-session! [ctx _system]
  (-> (session/current!)
      (.then (fn [result]
               (if (and (:ok result)
                        (= 200 (:status result))
                        (true? (get-in result [:data :authenticated])))
                 (credentials/set-csrf-token! (get-in result [:data :csrfToken]))
                 (credentials/clear!))
               (dispatch! ctx [[:connection/checked (session-result result true)]])))))

(defn- login-session! [ctx _system {:keys [read-token append-token remember?]}]
  (clear-credential-inputs!)
  (-> (session/login! {:read-token read-token
                       :append-token append-token
                       :remember? (if (some? remember?) remember? true)})
      (.then (fn [result]
               (if (and (:ok result)
                        (= 200 (:status result))
                        (true? (get-in result [:data :authenticated])))
                 (credentials/set-csrf-token! (get-in result [:data :csrfToken]))
                 (credentials/clear!))
               (dispatch! ctx [[:connection/checked (session-result result false)]])))))

(defn- logout-session! [ctx system]
  (-> (session/logout!)
      (.then (fn [result]
               (if (and (:ok result) (= 200 (:status result)))
                 (credentials/clear!)
                 (dispatch! ctx [[:connection/checked
                                  (checked-map :ok :unknown nil nil
                                               (get-in @system [:connection :connection/read-configured?])
                                               (get-in @system [:connection :connection/append-configured?])
                                               (session-error result))]]))))))

(defn- capture-error [result]
  (let [status (:status result)
        kind (cond
               (contains? #{:timeout :network :storage} (:kind result)) (:kind result)
               (auth? status) :auth
               (and status (>= status 500)) :server
               (= :malformed (:kind result)) :malformed
               (:kind result) (:kind result)
               :else :http)
        message (case kind
                  :timeout "서버 응답이 지연되었습니다. 같은 UUID와 시각으로 다시 시도할 수 있습니다."
                  :network "서버에 연결할 수 없습니다. 초안과 UUID를 유지했습니다."
                  :malformed "서버 응답을 해석할 수 없습니다."
                  :server "서버 오류로 저장하지 못했습니다. 같은 요청으로 다시 시도할 수 있습니다."
                  :auth (if (= 401 status)
                          "추가 토큰이 없거나 거부되었습니다. 연결 설정을 확인해 주세요."
                          "추가 토큰에 저장 권한이 없습니다. 연결 설정을 확인해 주세요.")
                  :http (if (= 400 status)
                          "서버가 기록을 거부했습니다. 내용을 확인해 주세요."
                          "저장하지 못했습니다. 내용을 확인해 주세요."))]
    {:kind kind
     :message message
     :status (when status (if (nat-int? status) status 0))
     :code (get-in result [:data :error :code])}))

(defn- day-view-error [result]
  (let [status (:status result)
        kind (cond
               (contains? #{:timeout :network :storage} (:kind result)) (:kind result)
               (auth? status) :auth
               (and status (>= status 500)) :server
               (= :malformed (:kind result)) :malformed
               (:kind result) (:kind result)
               :else :http)
        message (case kind
                  :timeout "서버 응답이 지연되었습니다. 다시 시도할 수 있습니다."
                  :network "서버에 연결할 수 없습니다. 연결을 확인해 주세요."
                  :malformed "서버 응답을 해석할 수 없습니다."
                  :server "서버 오류로 기록을 불러오지 못했습니다."
                  :auth (if (= 401 status)
                          "읽기 토큰이 없거나 거부되었습니다. 연결 설정을 확인해 주세요."
                          "읽기 토큰에 조회 권한이 없습니다. 연결 설정을 확인해 주세요.")
                  :http "기록을 불러오지 못했습니다. 날짜와 조건을 확인해 주세요.")]
    {:kind kind
     :message message
     :status (when (and (integer? status) (nat-int? status)) status)
     :code (get-in result [:data :error :code])}))

(defn- load-day! [ctx request]
  (let [{:keys [request-id day zone include-retroactive?]} request
        path (if (string? day)
               (when (re-matches #"\d{4}-\d{2}-\d{2}" day)
                 (str "/q/day/" day))
               "/q/today")]
    (if (nil? path)
      (dispatch! ctx [[:today/failed request-id
                       {:kind :validation
                        :message "조회할 날짜가 올바르지 않습니다."}]])
      (-> (http/request! {:path path
                          :query {:tz zone
                                  :include-retroactive include-retroactive?}
                          :timeout-ms 12000})
          (.then (fn [result]
                   (let [envelope (:data result)
                         view (:data envelope)]
                     (if (and (:ok result)
                              (= 200 (:status result))
                              (true? (:ok envelope))
                              (map? view)
                              (string? (:day view)))
                       (dispatch! ctx [[:today/loaded request-id view]])
                       (dispatch! ctx [[:today/failed request-id (day-view-error result)]])))))
          (.catch (fn [_]
                    (dispatch! ctx [[:today/failed request-id
                                     {:kind :network
                                      :message "서버에 연결할 수 없습니다. 연결을 확인해 주세요."}]])))))))

(defn- read-data [result]
  (let [envelope (:data result)]
    (when (and (:ok result)
               (= 200 (:status result))
               (true? (:ok envelope)))
      (:data envelope))))

(defn- calendar-day-result! [day zone]
  (-> (http/request! {:path (str "/q/day/" day)
                      :query {:tz zone :include-retroactive true}
                      :timeout-ms 12000})
      (.then (fn [result]
               (let [envelope (:data result)
                     data (:data envelope)]
                 (if (and (:ok result)
                          (= 200 (:status result))
                          (true? (:ok envelope))
                          (map? data)
                          (string? (:day data)))
                   {:ok true :day day :data data}
                   {:ok false :day day :error (day-view-error result)}))))))

(defn- load-calendar! [ctx {:keys [view day days zone request-id]}]
  (if (= :week view)
    (-> (js/Promise.all (clj->js (mapv #(calendar-day-result! % zone) days)))
        (.then (fn [results]
                 (let [entries (vec (array-seq results))
                       views (vec (keep #(when (:ok %) (:data %)) entries))
                       errors (vec (keep #(when-not (:ok %)
                                            {:day (:day %) :error (:error %)})
                                         entries))]
                   (dispatch! ctx [[:calendar/week-loaded request-id views errors]])))))
    (-> (calendar-day-result! day zone)
        (.then (fn [entry]
                 (if (:ok entry)
                   (dispatch! ctx [[:calendar/loaded request-id (:data entry)]])
                   (dispatch! ctx [[:calendar/failed request-id (:error entry)]])))))))

(defn- load-anchors! [ctx {:keys [request-id]}]
  (-> (http/request! {:path "/q/anchors"
                      :query {:status :all :limit 200}
                      :timeout-ms 12000})
      (.then (fn [result]
               (let [data (read-data result)]
                 (if (vector? data)
                   (dispatch! ctx [[:effort/anchors-loaded request-id data]])
                   (dispatch! ctx [[:effort/anchors-failed request-id (day-view-error result)]])))))
      (.catch (fn [_]
                (dispatch! ctx [[:effort/anchors-failed
                                 request-id
                                 {:kind :network
                                  :message "앵커 목록을 불러오지 못했습니다."}]])))))

(defn- resolve-candidates! [ctx request-id query]
  (-> (http/request! {:path "/q/refs"
                      :query (assoc query :limit 1)
                      :timeout-ms 12000})
      (.then (fn [result]
               (let [candidates (get-in result [:data :error :details :candidates])]
                 (when (vector? candidates)
                   (dispatch! ctx [[:effort/candidates request-id candidates]])))))
      (.catch (fn [_] nil))))

(defn- resolve-anchor! [ctx {:keys [request-id sign scheme]}]
  (let [query (cond-> {:sign sign} scheme (assoc :scheme scheme))]
    (-> (http/request! {:path "/q/resolve"
                        :query query
                        :timeout-ms 12000})
        (.then (fn [result]
                 (let [data (read-data result)]
                   (if (map? data)
                     (do
                       (dispatch! ctx [[:effort/resolved request-id data]])
                       (when (= :ambiguous (:status data))
                         (resolve-candidates! ctx request-id query)))
                     (dispatch! ctx [[:effort/query-failed
                                      request-id
                                      (day-view-error result)]])))))
        (.catch (fn [_]
                  (dispatch! ctx [[:effort/query-failed
                                   request-id
                                   {:kind :network
                                    :message "앵커를 찾지 못했습니다. 연결을 확인해 주세요."}]]))))))

(defn- load-anchor-detail! [ctx {:keys [request-id id]}]
  (-> (http/request! {:path (str "/q/anchors/" id)
                      :timeout-ms 12000})
      (.then (fn [result]
               (let [data (read-data result)]
                 (if (map? data)
                   (dispatch! ctx [[:effort/detail-loaded request-id data]])
                   (dispatch! ctx [[:effort/detail-failed
                                    request-id
                                    (if (= 404 (:status result))
                                      {:kind :http
                                       :message "앵커를 찾을 수 없습니다."
                                       :status 404}
                                      (day-view-error result))]])))))
      (.catch (fn [_]
                (dispatch! ctx [[:effort/detail-failed
                                 request-id
                                 {:kind :network
                                  :message "앵커를 불러오지 못했습니다."}]])))))

(defn- load-refs! [ctx {:keys [request-id id]}]
  (-> (http/request! {:path "/q/refs"
                      :query {:id id :include-absorbed true :limit 200}
                      :timeout-ms 12000})
      (.then (fn [result]
               (let [data (read-data result)]
                 (if (map? data)
                   (dispatch! ctx [[:effort/refs-loaded request-id data]])
                   (dispatch! ctx [[:effort/refs-failed request-id (day-view-error result)]])))))
      (.catch (fn [_]
                (dispatch! ctx [[:effort/refs-failed
                                 request-id
                                 {:kind :network
                                  :message "관련 기록을 불러오지 못했습니다."}]])))))

(defn- load-horizon! [ctx {:keys [request-id lens]}]
  (let [horizon (http/request! {:path "/q/horizon"
                                :query {:lens lens}
                                :timeout-ms 12000})
        queue (http/request! {:path "/q/ttt/queue"
                              :timeout-ms 12000})]
    (-> (js/Promise.all (clj->js [horizon queue]))
        (.then (fn [results]
                 (let [[horizon-result queue-result] (vec (array-seq results))
                       horizon-data (read-data horizon-result)
                       queue-data (read-data queue-result)]
                   (if (map? horizon-data)
                     (dispatch! ctx [[:horizon/loaded request-id horizon-data]])
                     (dispatch! ctx [[:horizon/failed request-id (day-view-error horizon-result)]]))
                   (if (map? queue-data)
                     (dispatch! ctx [[:horizon/queue-loaded request-id queue-data]])
                     (dispatch! ctx [[:horizon/queue-failed request-id (day-view-error queue-result)]])))))
        (.catch (fn [_]
                  (dispatch! ctx [[:horizon/failed
                                   request-id
                                   {:kind :network
                                    :message "시야를 불러오지 못했습니다."}]])
                  (dispatch! ctx [[:horizon/queue-failed
                                   request-id
                                   {:kind :network
                                    :message "임박한 작업을 불러오지 못했습니다."}]]))))))

(defn- scroll-to-calendar-record! [_ctx {:keys [log-id calendar-key]}]
  (when (or (string? log-id) (uuid? log-id))
    (js/setTimeout
     (fn []
       (when-let [node (js/document.querySelector
                        (if (string? calendar-key)
                          (str "[data-testid=\"calendar-record\"][data-calendar-key=\"" calendar-key "\"]")
                          (str "[data-testid=\"calendar-record\"][data-log-id=\"" log-id "\"]")))]
         (.scrollIntoView node #js {:block "center" :behavior "smooth"})
         (when (fn? (.-focus node))
           (.focus node #js {:preventScroll true}))))
     0)))

(defn- current-local-day [zone]
  (let [{:keys [year month day]} (zoned-parts (js/Date.) zone)]
    (str year "-" (if (< month 10) "0" "") month "-" (if (< day 10) "0" "") day)))

(defn- capture-payload [system body props]
  (let [zone (get-in @system [:session :session/zone])
        at (js/Date.)
        payload (cond-> {:log/id (id/uuid-v7 (.getTime at))
                         :log/at at
                         :log/tz zone
                         :log/kind :entry
                         :log/body body}
                  (some? props) (assoc :log/props props))]
    payload))

(defn- outbox-server [] (outbox/current-server))

(declare flush-outbox!)

(defonce ^:private outbox-retry-timer (atom nil))

(defn- clear-outbox-retry! []
  (when-let [{:keys [timer]} @outbox-retry-timer]
    (js/clearTimeout timer))
  (reset! outbox-retry-timer nil))

(defn- schedule-outbox-retry! [ctx system at]
  (when at
    (let [existing @outbox-retry-timer
          at-ms (.getTime at)
          replace? (or (nil? existing) (< at-ms (:at existing)))]
      (when replace?
        (clear-outbox-retry!)
        (let [wait-ms (max 0 (- at-ms (.getTime (js/Date.))))
              timer (js/setTimeout
                     (fn []
                       (reset! outbox-retry-timer nil)
                       (flush-outbox! ctx system {:mode :auto :ids []}))
                     wait-ms)]
          (reset! outbox-retry-timer {:at at-ms :timer timer}))))))

(defn- earliest-outbox-retry [items]
  (some->> items
           (keep :outbox/next-attempt-at)
           seq
           (apply min-key #(.getTime %))))

(defn- outbox-load! [ctx system]
  (-> (outbox/load-items (outbox-server))
      (.then (fn [items]
               (dispatch! ctx [[:outbox/loaded items]])
               (when-let [next-at (earliest-outbox-retry items)]
                 (schedule-outbox-retry! ctx system next-at))))
      (.catch (fn [_]
                (dispatch! ctx [[:outbox/load-failed
                                 "이 기기의 대기열을 불러오지 못했습니다."]])))))

(defn- storage-error [message]
  {:kind :storage :message message :status nil :code nil})

(defn- outbox-enqueue! [ctx _system payload]
  (-> (outbox/enqueue! (outbox-server) payload)
      (.then (fn [item]
               (outbox/broadcast! {:type "changed"})
               (dispatch! ctx [[:outbox/enqueued item]])))
      (.catch (fn [_]
                (dispatch! ctx [[:outbox/enqueue-failed
                                 (:log/id payload)
                                 (storage-error
                                  "이 기기에 저장하지 못했습니다. 원문은 유지됩니다.")]])))))

(defn- outbox-status [error]
  (case (:kind error)
    :auth :auth
    :timeout :retryable
    :network :retryable
    :server :retryable
    :malformed :invalid
    :validation :invalid
    :http :invalid
    :storage :invalid
    :retryable))

(defn- outbox-next-attempt [error attempts]
  (when (and (#{:timeout :network :server} (:kind error))
             (< attempts 3))
    (js/Date. (+ (.getTime (js/Date.)) (* 1000 (bit-shift-left 1 attempts))))))

(defn- outbox-eligible? [record mode ids attempts-limit now]
  (let [status (aget record "status")
        id (aget record "id")
        attempts (aget record "attempts")
        next-at (aget record "nextAttemptAt")
        sending? (= status "sending")]

    (cond
      (= mode "manual") (and (some #(= id %) ids)
                             (not sending?))
      (= mode "reauth") (and (contains? #{"queued" "retryable" "auth" "sending"} status)
                             (or (<= next-at now) (zero? next-at))
                             (or (< attempts attempts-limit)
                                 (= status "auth")
                                 sending?))
      :else (and (contains? #{"queued" "retryable" "sending"} status)
                 (or (<= next-at now) (zero? next-at))
                 (or (< attempts attempts-limit) sending?)))))

(defn- same-instant? [left right]
  (and (instance? js/Date left)
       (instance? js/Date right)
       (= (.getTime left) (.getTime right))))

(defn- entry-matches-payload? [payload entry]
  (and (map? entry)
       (= (:log/id payload) (:log/id entry))
       (same-instant? (:log/at payload) (:log/at entry))
       (= (:log/tz payload) (:log/tz entry))
       (= (:log/kind payload) (:log/kind entry))
       (= (:log/body payload) (:log/body entry))
       (= (or (:log/props payload) {}) (or (:log/props entry) {}))))

(defn- append-success? [record result]
  (let [status (:status result)
        envelope (:data result)
        data (:data envelope)
        inserted (:inserted data)
        skipped (:skipped data)
        entries (:entries data)
        payload (try
                  (edn/read-string (aget record "payloadEdn"))
                  (catch :default _ nil))]
    (and (:ok result)
         (true? (:ok envelope))
         (map? data)
         (vector? entries)
         (or (and (= 201 status)
                  (= 1 inserted)
                  (zero? skipped)
                  (or (empty? entries)
                      (and (= 1 (count entries))
                           (entry-matches-payload? payload (first entries)))))
             (and (= 200 status)
                  (zero? inserted)
                  (= 1 skipped)
                  (empty? entries))))))

(defn- contract-error [result]
  {:kind :malformed
   :message "서버가 저장을 확인하지 못했습니다. 원문과 UUID를 유지하고 다시 확인해 주세요."
   :status (:status result)
   :code nil})

(defn- outbox-fail-record! [ctx system record error]
  (let [id (aget record "id")
        attempts (inc (aget record "attempts"))
        status (outbox-status error)
        next-at (outbox-next-attempt error attempts)]
    (-> (outbox/mark-failed! (outbox-server) id status error attempts next-at)
        (.then (fn [_]
                 (outbox/broadcast! {:type "changed"})
                 (dispatch! ctx [[:outbox/failed
                                  (uuid id)
                                  status
                                  error
                                  attempts
                                  next-at]])
                 (when next-at
                   (schedule-outbox-retry! ctx system next-at))))
        (.then (fn [_] (not= status :auth))))))

(defn- outbox-send! [ctx system record]
  (let [id (aget record "id")
        day (aget record "day")]
    (if (or (not (get-in @system [:connection :connection/append-configured?]))
            (not (.-onLine js/navigator)))
      (js/Promise.resolve false)
      (-> (outbox/mark-sending! (outbox-server) id)
          (.then (fn [_]
                   (outbox/broadcast! {:type "changed"})
                   (dispatch! ctx [[:outbox/sending (uuid id)]])))
          (.then (fn [_]
                   (http/request! {:method "POST"
                                   :path "/cmd/log"
                                   :raw-body (aget record "payloadEdn")
                                   :timeout-ms 12000})))
          (.then (fn [result]
                   (if (append-success? record result)
                     (let [inserted (get-in result [:data :data :inserted])
                           skipped (get-in result [:data :data :skipped])]
                       (-> (outbox/remove! (outbox-server) id)
                           (.then (fn [_]
                                    (outbox/broadcast! {:type "acked"
                                                        :id id
                                                        :inserted inserted
                                                        :skipped skipped
                                                        :day day})
                                    (dispatch! ctx [[:outbox/ack
                                                     (uuid id)
                                                     inserted
                                                     skipped
                                                     day
                                                     (js/Date.)]])))
                           (.then (fn [_] true))))
                     (let [contract? (and (:ok result)
                                          (contains? #{200 201} (:status result)))
                           error (if contract?
                                   (contract-error result)
                                   (capture-error result))]
                       (outbox-fail-record! ctx system record error)))))
          (.then (fn [value] value)
                 (fn [_]
                   (outbox-fail-record!
                    ctx system record
                    {:kind :storage
                     :message "이 기기의 대기열 상태를 갱신하지 못했습니다. 원문과 UUID는 유지됩니다."
                     :status nil})))))))

(defn- flush-outbox-loop! [ctx system records]
  (reduce (fn [promise record]
            (.then promise
                   (fn [continue?]
                     (if continue?
                       (outbox-send! ctx system record)
                       (js/Promise.resolve false)))))
          (js/Promise.resolve true)
          records))

(defn- flush-outbox! [ctx system request]
  (when (get-in @system [:connection :connection/append-configured?])
    (when (.-onLine js/navigator)
      (let [mode (name (or (:mode request) :auto))
            ids (set (map str (or (:ids request) [])))
            attempts-limit 3]
        (-> (outbox/with-lock!
              (fn []
                (-> (outbox/load-records (outbox-server))
                    (.then (fn [records]
                             (let [now (.getTime (js/Date.))
                                   eligible (filter #(outbox-eligible? % mode ids attempts-limit now)
                                                    records)]
                               (flush-outbox-loop! ctx system eligible))))
                    (.then (fn [_] nil)))))
            (.catch (fn [_] nil)))))))

(defn- remove-locked! [ctx id]
  (-> (outbox/read-record (outbox-server) (str id))
      (.then (fn [record]
               (cond
                 (nil? record)
                 (do
                   (dispatch! ctx [[:outbox/remove-failed
                                    "이미 대기열에 없거나 서버로 전송된 항목입니다."]
                                   [:outbox/reload]])
                   (js/Promise.resolve nil))

                 (= "sending" (aget record "status"))
                 (do
                   (dispatch! ctx [[:outbox/remove-failed
                                    "전송 중인 항목은 삭제할 수 없습니다. 전송이 끝난 뒤 다시 시도해 주세요."]])
                   (js/Promise.resolve nil))

                 :else
                 (-> (outbox/remove! (outbox-server) (str id))
                     (.then (fn [_]
                              (outbox/broadcast! {:type "changed"})
                              (dispatch! ctx [[:outbox/removed (uuid id)]])))
                     (.catch (fn [_]
                               (dispatch! ctx [[:outbox/remove-failed
                                                "이 기기에서 대기 항목을 삭제하지 못했습니다. 원문은 유지됩니다."]])))))))
      (.catch (fn [_]
                (dispatch! ctx [[:outbox/remove-failed
                                 "이 기기에서 대기 항목을 삭제하지 못했습니다. 원문은 유지됩니다."]])))))

(defn- outbox-remove! [ctx _system id]
  (when (js/window.confirm
         "이 대기 항목을 이 기기에서 삭제할까요? 아직 서버 저장이 확인되지 않은 원문은 복구할 수 없습니다.")
    (-> (outbox/with-lock!
          (fn [] (remove-locked! ctx id)))
        (.catch (fn [_]
                  (dispatch! ctx [[:outbox/remove-failed
                                   "이 기기에서 대기 항목을 삭제하지 못했습니다. 원문은 유지됩니다."]]))))))

(defn effects
  "Return Nexus effects bound to the host's synchronous render callback."
  [render!]
  {:state/apply
   (fn [_ctx system patch]
     (swap! system merge patch)
     (render!)
     nil)

   :session/restore
   (fn [ctx system _]
     (restore-session! ctx system)
     nil)

   :session/login
   (fn [ctx system credential-map]
     (login-session! ctx system credential-map)
     nil)

   :session/logout
   (fn [ctx system _]
     (logout-session! ctx system)
     nil)

   :capture/prepare
   (fn [ctx system {:keys [body props]}]
     (let [payload (capture-payload system body props)]
       (if (log/validate-input payload)
         (dispatch! ctx [[:capture/prepared payload]])
         (dispatch! ctx [[:capture/preparation-failed
                          {:kind :validation
                           :message "기록 데이터를 준비하지 못했습니다. 다시 시도해 주세요."}]])))
     nil)

   :outbox/load
   (fn [ctx system _]
     (outbox-load! ctx system)
     nil)

   :outbox/enqueue
   (fn [ctx system payload]
     (outbox-enqueue! ctx system payload)
     nil)

   :outbox/flush
   (fn [ctx system request]
     (flush-outbox! ctx system request)
     nil)

   :outbox/remove-request
   (fn [ctx system id]
     (outbox-remove! ctx system id)
     nil)

   :http/load-day
   (fn [ctx _system request]
     (load-day! ctx request)
     nil)

   :http/load-knowledge
   (fn [ctx system _]
     (load-knowledge! ctx system)
     nil)

   :http/load-observations
   (fn [ctx system request-id]
     (load-observations! ctx system request-id)
     nil)

   :host/resolve-candidate-window
   (fn [ctx system request]
     (resolve-candidate-window! ctx system request)
     nil)

   :host/current-day
   (fn [ctx system _]
     (let [zone (get-in @system [:session :session/zone])
           day (current-local-day (or zone "UTC"))]
       (dispatch! ctx [[:session/today-changed day]
                       [:calendar/date-changed day]]))
     nil)

   :http/load-calendar
   (fn [ctx _system request]
     (load-calendar! ctx request)
     nil)

   :http/load-anchors
   (fn [ctx _system request]
     (load-anchors! ctx request)
     nil)

   :http/resolve-anchor
   (fn [ctx _system request]
     (resolve-anchor! ctx request)
     nil)

   :http/load-anchor-detail
   (fn [ctx _system request]
     (load-anchor-detail! ctx request)
     nil)

   :http/load-refs
   (fn [ctx _system request]
     (load-refs! ctx request)
     nil)

   :http/load-horizon
   (fn [ctx _system request]
     (load-horizon! ctx request)
     nil)

   :ui/scroll-to
   (fn [ctx _system request]
     (scroll-to-calendar-record! ctx request)
     nil)})
