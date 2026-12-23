(ns quicksilver.server.routes
  (:require [clojure.string :as str]
            [malli.core :as m]
            [muuntaja.core :as muuntaja]
            [muuntaja.format.json :as json-format]
            [muuntaja.middleware :as middleware]
            [reitit.ring :as ring]
            [reitit.ring.middleware.parameters :as parameters]
            [quicksilver.log.api :as log]
            [quicksilver.server.auth :as auth]
            [quicksilver.server.schema :as schema]
            [quicksilver.store.api :as store])
  (:import [java.time Instant OffsetDateTime]
           [java.time.format DateTimeParseException]
           [java.util Date UUID]))

(def ^:private muuntaja-options
  (-> muuntaja/default-options
      (assoc :default-format "application/edn")
      (assoc-in [:formats "application/json"]
                {:encoder [json-format/encoder {:date-format "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"}]
                 :decoder [json-format/decoder {:decode-key-fn true}]})))

(defn- invalid! [message details]
  (throw (ex-info message {:type :qs/invalid-input :details details})))

(defn- parse-instant [value]
  (cond
    (instance? Date value) value
    (instance? Instant value) (Date/from ^Instant value)
    (string? value) (try
                      (Date/from (Instant/parse ^String value))
                      (catch DateTimeParseException _
                        (try
                          (Date/from (Instant/from (OffsetDateTime/parse ^String value)))
                          (catch DateTimeParseException _ nil))))
    :else nil))

(defn- coerce-instant [value]
  (or (parse-instant value) value))

(defn- value->uuid [value]
  (if (string? value)
    (try
      (UUID/fromString ^String value)
      (catch IllegalArgumentException _ value))
    value))

(defn- value->keyword [value]
  (if (string? value)
    (keyword (str/replace ^String value #"^:" ""))
    value))

(defn- value->tags [value]
  (into #{} (map value->keyword) value))

(defn- query-param [request param-name]
  (let [params (:query-params request)]
    (when (map? params)
      (if (contains? params param-name)
        (get params param-name)
        (get params (keyword param-name))))))

(defn- parse-boolean-param [value parameter]
  (if (string? value)
    (case (str/lower-case ^String value)
      "true" true
      "false" false
      (invalid! "Invalid boolean parameter" {:parameter parameter :value value}))
    (invalid! "Invalid boolean parameter" {:parameter parameter :value value})))

(defn- parse-axis [value]
  (if (string? value)
    (case (str/lower-case ^String value)
      "valid" :valid
      "recorded" :recorded
      (invalid! "Invalid axis parameter" {:parameter "axis" :value value}))
    (invalid! "Invalid axis parameter" {:parameter "axis" :value value})))

(defn- parse-instant-param [value parameter]
  (or (parse-instant value)
      (invalid! "Invalid instant parameter" {:parameter parameter :value value})))

(defn- parse-tags-param [value]
  (let [parts (cond
                (string? value) (str/split ^String value #",")
                (sequential? value) (mapcat #(if (string? %)
                                               (str/split ^String % #",")
                                               [%])
                                            value)
                :else (invalid! "Invalid tags parameter" {:parameter "tags" :value value}))
        tags (into #{}
                   (keep (fn [part]
                           (let [part (str/trim (str part))]
                             (when-not (str/blank? part)
                               (value->keyword part)))))
                   parts)]
    (when (seq tags) tags)))

(defn- parse-limit [value parameter]
  (let [limit (try
                (Long/parseLong (str value))
                (catch NumberFormatException _ nil))]
    (if (and limit (pos? limit))
      limit
      (invalid! "Invalid limit parameter" {:parameter parameter :value value}))))

(defn- parse-day-view-query [request]
  (let [tz (query-param request "tz")
        include (query-param request "include-retroactive")
        options (cond-> {:zone-id (if (nil? tz) "Asia/Seoul" tz)}
                  (some? include)
                  (assoc :include-retroactive? (parse-boolean-param include "include-retroactive")))]
    (if (schema/valid-day-view-query? options)
      options
      (invalid! "Invalid day view query" {:validation (schema/explain-day-view-query options)}))))

(defn- parse-query-logs-query [request]
  (let [axis-raw (query-param request "axis")
        from-raw (query-param request "from")
        to-raw (query-param request "to")
        tags-raw (query-param request "tags")
        text-raw (query-param request "text")
        limit-raw (query-param request "limit")
        tags (when (some? tags-raw) (parse-tags-param tags-raw))
        text (cond
               (nil? text-raw) nil
               (string? text-raw) (when-not (str/blank? ^String text-raw) text-raw)
               :else text-raw)
        options (cond-> {}
                  (some? axis-raw) (assoc :axis (parse-axis axis-raw))
                  (some? from-raw) (assoc :from (parse-instant-param from-raw "from"))
                  (some? to-raw) (assoc :to (parse-instant-param to-raw "to"))
                  (some? tags) (assoc :tags tags)
                  (some? text) (assoc :text text)
                  (some? limit-raw) (assoc :limit (parse-limit limit-raw "limit")))]
    (if (schema/valid-query-logs-query? options)
      options
      (invalid! "Invalid query logs options" {:validation (schema/explain-query-logs-query options)}))))

(defn- coerce-log-entry [entry]
  (if (map? entry)
    (cond-> entry
      (string? (:log/id entry)) (update :log/id value->uuid)
      (contains? entry :log/at) (update :log/at coerce-instant)
      (contains? entry :log/sys-at) (update :log/sys-at coerce-instant)
      (string? (:log/kind entry)) (update :log/kind value->keyword)
      (or (set? (:log/tags entry)) (sequential? (:log/tags entry)))
      (update :log/tags value->tags))
    entry))

(defn- coerce-entries [entries]
  (if (sequential? entries)
    (mapv coerce-log-entry entries)
    entries))

(defn- coerce-day-focus [input]
  (if (map? input)
    (if (contains? input :now)
      (update input :now coerce-instant)
      input)
    input))

(defn- ensure-response! [body]
  (when-not (schema/valid-response-envelope? body)
    (throw (ex-info "Invalid server response"
                    {:type ::invalid-response
                     :details {:validation (schema/explain-response-envelope body)}})))
  body)

(defn- error-response [status code message details]
  {:status status
   :body (ensure-response! {:ok false
                            :error {:code code :message message :details details}})})

(defn- success-response [status data tx-id]
  {:status status
   :body (ensure-response! {:ok true :data data :meta {:tx-id tx-id}})})

(defn- store-envelope-response [result]
  (ensure-response! result)
  (cond
    (:ok result)
    {:status (if (pos? (get-in result [:data :inserted] 0)) 201 200)
     :body result}

    (= :qs/invalid-input (get-in result [:error :code]))
    {:status 400 :body result}

    :else
    {:status 500 :body result}))

(defn- health-handler [conn auth-runtime]
  (fn [_]
    (success-response 200 {:status :ok
                           :auth/mode (:auth/mode auth-runtime)}
                      (store/tx-id conn))))

(defn- whoami-handler [conn]
  (fn [request]
    (let [auth-context (auth/context request)]
      (success-response 200 {:auth/mode (:auth/mode auth-context)
                             :token/id (:token/id auth-context)
                             :token/role (:token/role auth-context)}
                        (store/tx-id conn)))))

(defn- stats-handler [conn]
  (fn [_]
    (let [{:keys [logs days tx-id]} (store/stats conn)]
      (success-response 200 {:logs logs :days days} tx-id))))

(defn- export-handler [conn]
  (fn [_]
    {:status 200
     :body (ensure-response! (store/export-snapshot-result conn))}))

(defn- today-handler [conn]
  (fn [request]
    (let [options (parse-day-view-query request)
          day (log/instant->day (Date.) (:zone-id options))
          view (store/get-day-view conn day options)]
      (success-response 200 view (store/tx-id conn)))))

(defn- day-handler [conn]
  (fn [request]
    (let [day (get-in request [:path-params :day])]
      (when-not (schema/valid-day-key? day)
        (invalid! "Invalid day" {:parameter "day"
                                 :value day
                                 :validation (schema/explain-day-key day)}))
      (let [options (parse-day-view-query request)
            view (store/get-day-view conn day options)]
        (success-response 200 view (store/tx-id conn))))))

(defn- logs-handler [conn]
  (fn [request]
    (let [options (parse-query-logs-query request)
          logs (store/query-logs conn options)]
      (success-response 200 logs (store/tx-id conn)))))

(defn- props-handler [conn]
  (fn [_]
    (success-response 200 (store/inspect-props conn) (store/tx-id conn))))

(defn- log-command-handler [conn]
  (fn [request]
    (let [entry (coerce-log-entry (:body-params request))]
      (when-not (schema/valid-log-entry-body? entry)
        (invalid! "Invalid log entry"
                  {:validation (schema/explain-log-entry-body entry)}))
      (store-envelope-response (store/append-log! conn entry)))))

(defn- logs-command-handler [conn]
  (fn [request]
    (let [entries (coerce-entries (:body-params request))]
      (when-not (schema/valid-log-entries-body? entries)
        (invalid! "Invalid log entries"
                  {:validation (schema/explain-log-entries-body entries)}))
      (store-envelope-response (store/append-logs! conn entries)))))

(defn- day-focus-command-handler [conn]
  (fn [request]
    (let [input (coerce-day-focus (:body-params request))]
      (when-not (schema/valid-day-focus-input? input)
        (invalid! "Invalid day focus input"
                  {:validation (schema/explain-day-focus-input input)}))
      (store-envelope-response (store/set-day-focus! conn input)))))

(defn- not-found-handler [_]
  (error-response 404 :qs/not-found "Not found" {}))

(defn- router [conn auth-runtime]
  (let [endpoint (fn [role handler]
                   {:handler handler
                    :middleware [(auth/wrap-role auth-runtime role)
                                 [middleware/wrap-format-request muuntaja-options]
                                 parameters/parameters-middleware]})]
    (ring/router
     [["/sys/health" {:get (endpoint :public (health-handler conn auth-runtime))}]
      ["/sys/whoami" {:get (endpoint :authenticated (whoami-handler conn))}]
      ["/sys/stats" {:get (endpoint :read (stats-handler conn))}]
      ["/sys/export" {:get (endpoint :admin (export-handler conn))}]
      ["/q/today" {:get (endpoint :read (today-handler conn))}]
      ["/q/day/:day" {:get (endpoint :read (day-handler conn))}]
      ["/q/logs" {:get (endpoint :read (logs-handler conn))}]
      ["/q/props" {:get (endpoint :read (props-handler conn))}]
      ["/cmd/log" {:post (endpoint :append (log-command-handler conn))}]
      ["/cmd/logs" {:post (endpoint :append (logs-command-handler conn))}]
      ["/cmd/day-focus" {:post (endpoint :admin (day-focus-command-handler conn))}]])))

(defn- exception->response [exception]
  (let [data (ex-data exception)
        error-type (:type data)]
    (cond
      (= error-type :qs/invalid-input)
      (error-response 400 :qs/invalid-input (or (ex-message exception) "Invalid input")
                      (or (:details data) (dissoc data :type)))

      (= error-type :muuntaja/decode)
      (error-response 400 :qs/invalid-input "Malformed request body"
                      {:format (:format data)})

      :else
      (do
        (binding [*out* *err*]
          (println (str "Unhandled server error: " (or (ex-message exception) (str exception)))))
        (error-response 500 :qs/internal-error "Internal server error" {})))))

(defn- wrap-errors [handler]
  (fn [request]
    (try
      (handler request)
      (catch Exception exception
        (exception->response exception)))))

(defn- build-handler [conn auth-runtime]
  (let [app (ring/ring-handler (router conn auth-runtime) not-found-handler)]
    (-> app
        (wrap-errors)
        (middleware/wrap-format-response muuntaja-options)
        (middleware/wrap-format-negotiate muuntaja-options))))

(m/=> handler
      [:function
       [:=> [:cat schema/store-connection] schema/ring-handler-fn]
       [:=> [:cat schema/store-connection schema/auth-runtime] schema/ring-handler-fn]])
(defn handler
  "Build the Ring handler for a store connection and auth runtime.

  The one-arity form builds an unauthenticated development handler."
  ([conn]
   (handler conn auth/disabled-runtime))
  ([conn auth-runtime]
   (build-handler conn auth-runtime)))

(m/=> ring-handler
      [:function
       [:=> [:cat schema/store-connection] schema/ring-handler-fn]
       [:=> [:cat schema/store-connection schema/auth-runtime] schema/ring-handler-fn]])
(defn ring-handler
  "Build the Ring handler for the Integrant HTTP component."
  ([conn]
   (ring-handler conn auth/disabled-runtime))
  ([conn auth-runtime]
   (handler conn auth-runtime)))
