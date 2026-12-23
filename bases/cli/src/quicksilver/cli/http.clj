(ns quicksilver.cli.http
  "Thin EDN HTTP client for the Quicksilver server."
  (:require [babashka.http-client :as http]
            [clojure.edn :as edn]
            [clojure.string :as str])
  (:import [java.net ConnectException]
           [java.net.http HttpTimeoutException]))

(def default-timeout-ms 5000)

(defn- exception-message [exception]
  (or (ex-message exception)
      (some-> exception ex-cause ex-message)
      (cond
        (instance? ConnectException exception) "Connection refused"
        (instance? HttpTimeoutException exception) "Request timed out"
        :else (str exception))))

(defn- failure
  ([kind error]
   {:ok false :kind kind :error error})
  ([kind error status]
   {:ok false :kind kind :status status :error error}))

(defn- ok-status? [status]
  (and (integer? status) (<= 200 status 299)))

(defn- parse-edn [body]
  (when-not (str/blank? body)
    (edn/read-string body)))

(defn normalize-response
  "Normalize a babashka.http-client response into the CLI result map."
  [response]
  (let [status (:status response)
        body (:body response)
        parsed (try
                 (parse-edn body)
                 (catch Exception _
                   ::invalid-edn))]
    (cond
      (not (integer? status))
      (failure :http "Response did not include an HTTP status")

      (ok-status? status)
      (cond
        (= ::invalid-edn parsed)
        (failure :http "Response body was not valid EDN" status)

        (and (map? parsed) (true? (:ok parsed)))
        {:ok true
         :status status
         :data (:data parsed)
         :meta (:meta parsed)
         :envelope parsed}

        (and (map? parsed) (false? (:ok parsed)))
        {:ok false
         :kind :http
         :status status
         :error (:error parsed)
         :envelope parsed}

        :else
        (failure :http "Unexpected response envelope" status))

      :else
      (let [error (if (and (map? parsed) (false? (:ok parsed)))
                    (:error parsed)
                    (or (not-empty (str body)) (str "HTTP " status)))
            kind (case status
                   401 :unauthorized
                   403 :forbidden
                   :http)]
        (cond-> {:ok false :kind kind :status status :error error}
          (map? parsed) (assoc :envelope parsed))))))

(defn retryable-failure?
  "Return true for transport failures and HTTP 5xx responses eligible for spooling."
  [result]
  (or (= :connection (:kind result))
      (let [status (:status result)]
        (and (integer? status) (<= 500 status 599)))))

(defn request
  "Perform an EDN HTTP request and return a normalized result map.

  Accept remains application/edn regardless of the CLI's output format.

  Options: :method (:get/:post), :url base URL, :path, :query map, :body EDN
  value, :token for Authorization: Bearer, :timeout milliseconds, and :client
  to override the transport."
  [{:keys [method url path query body token timeout client]
    :or {method :get timeout default-timeout-ms}}]
  (let [base (str/replace (str url) #"/+$" "")
        normalized-path (str (if (str/starts-with? (str path) "/") "" "/") path)
        use-token? (and (string? token) (not (str/blank? token)))
        request-opts (cond-> {:method method
                              :uri (str base normalized-path)
                              :headers (cond-> {"Accept" "application/edn"
                                                "Content-Type" "application/edn"}
                                         use-token?
                                         (assoc "Authorization" (str "Bearer " token)))
                              :throw false
                              :timeout timeout}
                       (seq query) (assoc :query-params query)
                       (some? body) (assoc :body (pr-str body)))
        transport (or client http/request)]
    (try
      (normalize-response (transport request-opts))
      (catch Exception exception
        ;; A transport exception can quote a rejected Authorization header.
        (failure :connection (cond-> (exception-message exception)
                               use-token? (str/replace token "[redacted]")))))))
