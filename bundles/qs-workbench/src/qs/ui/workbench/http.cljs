(ns qs.ui.workbench.http
  "Thin browser boundary around the existing QS HTTP API. No retries or
   optimistic writes: a command result is applied only after the server
   responds.")

(defn- read-json [response]
  (-> (.json response)
      (.catch (fn [_] #js {}))
      (.then (fn [body]
               (let [data (js->clj body :keywordize-keys true)]
                 (if (.-ok response)
                   data
                   (throw (ex-info (or (:error data) (str "HTTP " (.-status response)))
                                   {:status (.-status response) :body data}))))))))

(defn- request [url options]
  (-> (js/fetch url (clj->js options))
      (.then read-json)))

(defn list-spaces []
  (request "/api/spaces" {:headers {"accept" "application/json"}}))

(defn command [id args context]
  (request "/api/commands"
           {:method "POST"
            :headers {"content-type" "application/json"}
            :body (js/JSON.stringify
                   (clj->js {:id id :args args :context context
                             :requestId (str "runtime-" (.now js/Date) "-" (js/Math.floor (* 1e6 (js/Math.random))))}))}))
