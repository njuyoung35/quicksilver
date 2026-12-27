(ns quicksilver.web.effects
  "Nexus effect handlers. Environment-dependent work (clock, UUID, fetch, memory
  credentials, DOM rendering) lives here; product decisions stay in workbench."
  (:require [clojure.string :as str]
            [quicksilver.id.api :as id]
            [quicksilver.log.api :as log]
            [quicksilver.web.credentials :as credentials]
            [quicksilver.web.http :as http]))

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
                      :token (credentials/read-token)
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

(defn- connection-checked [ctx _system result]
  (dispatch! ctx [[:connection/checked result]]))

(defn- checked-map [health auth-mode read-role append-role read? append? error]
  {:connection/health health
   :connection/auth-mode auth-mode
   :connection/read-role read-role
   :connection/append-role append-role
   :connection/read-configured? read?
   :connection/append-configured? append?
   :connection/error error})

(defn- token-label [field]
  (case field :read "읽기" :append "추가" "토큰"))

(defn- health-error-message [result]
  (case (:kind result)
    :timeout "서버 상태 확인이 지연되었습니다."
    :network "서버에 연결할 수 없습니다."
    "서버 상태를 확인하지 못했습니다."))

(defn- whoami-error-message [field result]
  (case (:kind result)
    :timeout (str (token-label field) " 토큰 확인이 지연되었습니다.")
    :network (str (token-label field) " 토큰을 확인할 서버에 연결할 수 없습니다.")
    (if (auth? (:status result))
      (str (token-label field) " 토큰이 거부되었습니다. 다시 확인해 주세요.")
      (str (token-label field) " 토큰의 역할을 확인하지 못했습니다."))))

(defn- whoami-result [field token]
  (if (nil? token)
    (js/Promise.resolve {:field field
                         :configured? false
                         :role nil
                         :error nil})
    (-> (http/request! {:path "/sys/whoami"
                        :token token
                        :timeout-ms 7000})
        (.then (fn [result]
                 (if (and (:ok result) (= 200 (:status result)))
                   (let [role (get-in result [:data :data :token/role])]
                     {:field field
                      :configured? true
                      :role role
                      :error (when (nil? role)
                               (str (token-label field) " 토큰의 역할을 받지 못했습니다."))})
                   {:field field
                    :configured? true
                    :role nil
                    :error (whoami-error-message field result)})))
        (.catch (fn [_]
                  {:field field
                   :configured? true
                   :role nil
                   :error (str (token-label field) " 토큰의 역할을 확인하지 못했습니다.")})))))

(defn- roles-result [read-result append-result]
  (let [errors (remove nil? [(:error read-result) (:error append-result)])
        both-absent? (and (not (:configured? read-result))
                          (not (:configured? append-result)))]
    (checked-map :ok
                 :enabled
                 (:role read-result)
                 (:role append-result)
                 (:configured? read-result)
                 (:configured? append-result)
                 (cond
                   (seq errors) (str/join " " (distinct errors))
                   both-absent? "토큰을 입력해 주세요."
                   :else nil))))

(defn- check-credentials! [ctx system]
  (-> (http/request! {:path "/sys/health" :timeout-ms 5000})
      (.then (fn [health]
               (let [health-ok? (and (:ok health)
                                     (= 200 (:status health))
                                     (= :ok (get-in health [:data :data :status])))
                     auth-mode (get-in health [:data :data :auth/mode])]
                 (cond
                   (not health-ok?)
                   (connection-checked ctx system
                                       (checked-map :error
                                                    :unknown
                                                    nil nil
                                                    (boolean (credentials/read-token))
                                                    (boolean (credentials/append-token))
                                                    (health-error-message health)))

                   (= :disabled auth-mode)
                   (connection-checked ctx system
                                       (checked-map :ok :disabled nil nil true true nil))

                   (= :enabled auth-mode)
                   (-> (js/Promise.all
                        #js [(whoami-result :read (credentials/read-token))
                             (whoami-result :append (credentials/append-token))])
                       (.then (fn [results]
                                (connection-checked ctx system
                                                    (roles-result (get (vec results) 0)
                                                                  (get (vec results) 1)))))
                       (.catch (fn [_]
                                 (connection-checked ctx system
                                                     (checked-map :ok
                                                                  :enabled
                                                                  nil nil
                                                                  (boolean (credentials/read-token))
                                                                  (boolean (credentials/append-token))
                                                                  "토큰 역할을 확인하지 못했습니다.")))))

                   :else
                   (connection-checked ctx system
                                       (checked-map :ok
                                                    :unknown
                                                    nil nil
                                                    (boolean (credentials/read-token))
                                                    (boolean (credentials/append-token))
                                                    "서버 인증 모드를 확인하지 못했습니다."))))))
      (.catch (fn [_]
                (connection-checked ctx system
                                    (checked-map :error
                                                 :unknown
                                                 nil nil
                                                 (boolean (credentials/read-token))
                                                 (boolean (credentials/append-token))
                                                 "서버 상태를 확인하지 못했습니다."))))))

(defn- capture-error [result]
  (let [status (:status result)
        kind (cond
               (:kind result) (:kind result)
               (auth? status) :auth
               (and status (>= status 500)) :server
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
     :code (get-in result [:data :error])}))

(defn- day-view-error [result]
  (let [status (:status result)
        kind (cond
               (:kind result) (:kind result)
               (auth? status) :auth
               (and status (>= status 500)) :server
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
     :code (get-in result [:data :error])}))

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
                          :token (credentials/read-token)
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

(defn- append-log! [ctx payload]
  (let [request-token (credentials/append-token)]
    (-> (http/request! {:method "POST"
                        :path "/cmd/log"
                        :body payload
                        :token request-token
                        :timeout-ms 12000})
        (.then (fn [result]
                 (let [data (:data result)
                       inserted (get-in data [:data :inserted])
                       skipped (get-in data [:data :skipped])
                       inserted (if (nat-int? inserted) inserted 0)
                       skipped (if (nat-int? skipped) skipped 0)
                       success? (and (:ok result)
                                     (contains? #{200 201} (:status result))
                                     (true? (:ok data))
                                     (pos? (+ inserted skipped)))]
                   (if success?
                     (dispatch! ctx [[:capture/ack (:log/id payload) inserted skipped]])
                     (dispatch! ctx [[:capture/fail (:log/id payload) (capture-error result)]])))))
        (.catch (fn [_]
                  (dispatch! ctx [[:capture/fail (:log/id payload)
                                   {:kind :network
                                    :message "서버에 연결할 수 없습니다. 초안과 UUID를 유지했습니다."
                                    :status nil}]]))))))

(defn effects
  "Return Nexus effects bound to the host's synchronous render callback."
  [render!]
  {:state/apply
   (fn [_ctx system patch]
     (swap! system merge patch)
     (render!)
     nil)

   :credential/configure
   (fn [ctx system credential-map]
     (credentials/configure! credential-map)
     (check-credentials! ctx system)
     nil)

   :credential/clear
   (fn [_ctx _system _]
     (credentials/clear!)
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

   :http/append-log
   (fn [ctx _system payload]
     (append-log! ctx payload)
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
     nil)})
