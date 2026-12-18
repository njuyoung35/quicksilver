(ns qs.ui.workbench.revision-inspector
  "Read-only revision history for the current page. The server owns Git."
  (:require [cljs.reader :as edn]
            [clojure.string :as str]
            [qs.ui.workbench.revision :as revision]))

(defn- read-response [response]
  (-> (.text response)
      (.then (fn [text]
               (let [type (some-> (.. response -headers (get "content-type")) str/lower-case)
                     data (when (and type (str/starts-with? type "application/edn"))
                            (try (edn/read-string text) (catch :default _ nil)))]
                 (if (.-ok response)
                   data
                   (throw (ex-info (or (:error/message data) "revision request rejected")
                                   {:status (.-status response) :code (:error/code data)}))))))))

(defn- fetch-edn [url]
  (let [options #js {:method "GET" :mode "same-origin" :redirect "error"
                     :cache "no-store" :headers #js {:Accept "application/edn"}}]
    (when (exists? js/AbortSignal.timeout)
      (set! (.-signal options) (js/AbortSignal.timeout 15000)))
    (-> (js/fetch url options) (.then read-response))))

(defn- fetch-text [url]
  (let [options #js {:method "GET" :mode "same-origin" :redirect "error"
                     :cache "no-store" :headers #js {:Accept "text/plain"}}]
    (when (exists? js/AbortSignal.timeout)
      (set! (.-signal options) (js/AbortSignal.timeout 15000)))
    (-> (js/fetch url options)
        (.then (fn [response]
                 (-> (.text response)
                     (.then (fn [text]
                              (if (.-ok response)
                                text
                                (throw (ex-info (str "revision diff failed (HTTP " (.-status response) ")")
                                                {:status (.-status response)})))))))))))

(defn- base [context]
  (str "/v1/spaces/" (js/encodeURIComponent (:space context)) "/revisions"))

(defn- query [context]
  (str "?path=" (js/encodeURIComponent (:path context)) "&limit=20"))

(defn- error-message [error]
  (let [{:keys [status code]} (ex-data error)]
    (cond
      (= 401 status) "Revision history needs v1 authentication (HTTP 401)."
      (= 403 status) "This browser is not authorized to read revision history (HTTP 403)."
      status (str "Revision history unavailable (HTTP " status (when code (str ", " code)) ").")
      (= :invalid-v1-response code) "v1 did not return revision history."
      (= "TimeoutError" (.-name error)) "The revision request timed out."
      :else "Could not reach the revision API.")))

(defn- post-edn [url body]
  (let [options #js {:method "POST" :mode "same-origin" :redirect "error"
                     :cache "no-store"
                     :headers #js {:Accept "application/edn"
                                   :Content-Type "application/edn"}
                     :body body}]
    (when (exists? js/AbortSignal.timeout)
      (set! (.-signal options) (js/AbortSignal.timeout 15000)))
    (-> (js/fetch url options) (.then read-response))))

(defn- current? [state {:keys [token context]}]
  (and (identical? token (get-in state [:revision-inspector :pending :token]))
       (= context (revision/context state))))

(defn- finish! [state render! request patch]
  (when (current? @state request)
    (swap! state update :revision-inspector #(merge (dissoc % :pending) patch))
    (render!)))

(defn load! [state render!]
  (when-let [context (revision/context @state)]
    (let [request {:context context :token (js-obj)}]
      (swap! state assoc :revision-inspector {:context context :pending request})
      (render!)
      (-> (js/Promise.all
           #js [(fetch-edn (str (base context) "/status"))
                (fetch-edn (str (base context) (query context)))])
          (.then (fn [[status log]]
                   (when (current? @state request)
                     (when-not (and (map? status) (map? log))
                       (throw (ex-info "Invalid revision response" {:code :invalid-v1-response})))
                     (finish! state render! request {:status status :log log}))))
          (.catch (fn [error]
                    (finish! state render! request {:error (error-message error)})))))))

(defn diff! [state render!]
  (when-let [context (revision/context @state)]
    (let [request {:context context :token (js-obj)}
          url (str (base context) "/diff?from=HEAD&to=WORKING&path="
                   (js/encodeURIComponent (:path context)))]
      (swap! state update :revision-inspector #(merge (or % {}) {:context context
                                                                 :pending request
                                                                 :diff nil
                                                                 :diff-error nil}))
      (render!)
      (-> (fetch-text url)
          (.then (fn [diff]
                   (when (current? @state request)
                     (finish! state render! request {:diff diff}))))
          (.catch (fn [error]
                    (finish! state render! request {:diff-error (error-message error)})))))))

(defn- write! [state render! url body]
  (when-let [context (revision/context @state)]
    (let [request {:context context :token (js-obj)}]
      (swap! state assoc :revision-inspector {:context context :pending request})
      (render!)
      (-> (post-edn url body)
          (.then (fn [_]
                   (when (current? @state request)
                     (load! state render!))))
          (.catch (fn [error]
                    (finish! state render! request {:error (error-message error)})))))))

(defn init! [state render! mode]
  (when-let [context (revision/context @state)]
    (let [mode (if (contains? #{:manual :managed} mode) mode :manual)]
      (write! state render! (str (base context) "/init")
              (str "{:mode :" (name mode) "}")))))

(defn snapshot! [state render!]
  (when-let [context (revision/context @state)]
    (write! state render! (base context)
            (str "{:operation-id \"" (random-uuid) "\" :message \"Manual snapshot\"}"))))

(defn dispatch! [state render! action]
  (case action
    :load (load! state render!)
    :diff (diff! state render!)
    :init (init! state render! :manual)
    :snapshot (snapshot! state render!)
    nil))
