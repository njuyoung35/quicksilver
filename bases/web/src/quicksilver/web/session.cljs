(ns quicksilver.web.session
  "Same-origin session bootstrap. Raw M4 bearer tokens are submitted once to the
  web gateway and never retained here. The HttpOnly cookie authenticates later
  requests; only the non-bearer CSRF token and role metadata reach the client."
  (:require [quicksilver.web.credentials :as credentials]))

(defn- header-map [csrf? body?]
  (cond-> {"Accept" "application/json"}
    body? (assoc "Content-Type" "application/json")
    csrf? (assoc "X-QS-CSRF" (or (credentials/csrf-token) ""))))

(defn- timeout-failure []
  {:ok false :kind :timeout :status nil :data nil
   :error "세션 요청이 지연되었습니다."})

(defn- network-failure [error]
  {:ok false :kind :network :status nil :data nil
   :error (or (.-message error) "서버에 연결할 수 없습니다.")})

(defn- parse-json [text]
  (if (or (nil? text) (empty? text))
    {:ok true :data nil}
    (try
      {:ok true :data (js->clj (js/JSON.parse text) :keywordize-keys true)}
      (catch :default _ {:ok false :data nil}))))

(defn- request [method path body]
  (let [controller (js/AbortController.)
        csrf? (= method "DELETE")
        body? (some? body)
        timer (js/setTimeout (fn [] (.abort controller)) 15000)
        options (clj->js
                 (cond-> {:method method
                          :headers (header-map csrf? body?)
                          :credentials "same-origin"
                          :cache "no-store"
                          :signal (.-signal controller)}
                   body? (assoc :body (js/JSON.stringify (clj->js body)))))]
    (-> (js/fetch path options)
        (.then (fn [response]
                 (-> (.text response)
                     (.then (fn [text]
                              (js/clearTimeout timer)
                              (let [{parsed? :ok data :data} (parse-json text)]
                                {:ok (and parsed? (.-ok response))
                                 :status (.-status response)
                                 :kind (when-not parsed? :malformed)
                                 :data data
                                 :error (when-not parsed? "세션 응답을 해석할 수 없습니다.")})))
                     (.catch (fn [error]
                               (js/clearTimeout timer)
                               (network-failure error))))))
        (.catch (fn [error]
                  (js/clearTimeout timer)
                  (if (= "AbortError" (.-name error))
                    (timeout-failure)
                    (network-failure error)))))))

(defn current! []
  (request "GET" "/web/session" nil))

(defn login! [{:keys [read-token append-token remember?]}]
  (request "POST" "/web/session"
           {:readToken (or read-token "")
            :appendToken (or append-token "")
            :remember (boolean remember?)}))

(defn logout! []
  (request "DELETE" "/web/session" nil))
