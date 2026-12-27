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
     nil)})
