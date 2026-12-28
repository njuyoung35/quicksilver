(ns quicksilver.web.http
  "Same-origin fetch + EDN boundary. The browser authenticates with its
  HttpOnly web-gateway session cookie and proves state changes with the
  non-bearer X-QS-CSRF header. No M4 bearer token is sent by this namespace."
  (:require [cljs.reader :as edn]
            [clojure.string :as str]
            [quicksilver.web.credentials :as credentials]))

(defn- query-value [value]
  (if (keyword? value) (name value) (str value)))

(defn- query-string [query]
  (let [entries (remove (comp nil? val) query)]
    (if (seq entries)
      (let [params (js/URLSearchParams.)]
        (doseq [[k v] entries]
          (.append params (name k) (query-value v)))
        (str "?" params))
      "")))

(defn- mutating-method? [method]
  (not (contains? #{"GET" "HEAD" "OPTIONS"} (str/upper-case method))))

(defn- header-map [method body?]
  (cond-> {"Accept" "application/edn"}
    body? (assoc "Content-Type" "application/edn")
    (mutating-method? method)
    (assoc "X-QS-CSRF" (or (credentials/csrf-token) ""))))

(defn- failure [kind message & [status raw]]
  (cond-> {:ok false
           :kind kind
           :error message
           :data nil}
    status (assoc :status status)
    raw (assoc :raw raw)))

(defn- parse-body [text]
  (if (str/blank? text)
    {:parsed nil :malformed? false}
    (try
      {:parsed (edn/read-string text) :malformed? false}
      (catch :default _
        {:parsed nil :malformed? true}))))

(defn request!
  "Perform an HTTP request and resolve a map, never a rejected promise:
  {:ok bool :status int :data edn :kind keyword :error text :raw text}.
  The result is used to classify auth, validation, server, network, and timeout
  failures without exposing credentials or response contents to the UI."
  [{:keys [method path query body raw-body timeout-ms]
    :or {method "GET" timeout-ms 10000}}]
  (let [controller (js/AbortController.)
        timer (js/setTimeout (fn [] (.abort controller)) timeout-ms)
        options (clj->js (cond-> {:method (str/upper-case method)
                                  :headers (header-map method (or (some? body) (some? raw-body)))
                                  :cache "no-store"
                                  :credentials "same-origin"
                                  :signal (.-signal controller)}
                           (some? raw-body) (assoc :body raw-body)
                           (some? body) (assoc :body (pr-str body))))]
    (-> (js/fetch (str path (query-string query)) options)
        (.then (fn [response]
                 (-> (.text response)
                     (.then (fn [text]
                              (js/clearTimeout timer)
                              (let [{:keys [parsed malformed?]} (parse-body text)]
                                (if malformed?
                                  (failure :malformed
                                           "서버 응답을 해석할 수 없습니다."
                                           (.-status response) text)
                                  {:ok (and (.-ok response) true)
                                   :status (.-status response)
                                   :data parsed
                                   :raw text}))))
                     (.catch (fn [error]
                               (js/clearTimeout timer)
                               (failure :network
                                        (or (.-message error) "서버에 연결할 수 없습니다.")))))))
        (.catch (fn [error]
                  (js/clearTimeout timer)
                  (if (= "AbortError" (.-name error))
                    (failure :timeout "서버 응답이 지연되었습니다.")
                    (failure :network (or (.-message error) "서버에 연결할 수 없습니다."))))))))
