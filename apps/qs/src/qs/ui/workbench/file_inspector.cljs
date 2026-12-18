(ns qs.ui.workbench.file-inspector
  "Reads on-disk observations only. Each Workbench instance owns its own
   request token and in-memory baseline."
  (:require [cljs.reader :as edn]
            [clojure.string :as str]
            [qs.ui.workbench.file-observation :as observation]))

(defn- read-response [response]
  (-> (.text response)
      (.then (fn [text]
               (let [type (some-> (.get (.-headers response) "content-type") str/lower-case)
                     data (when (and type (str/starts-with? type "application/edn"))
                            (try (edn/read-string text) (catch :default _ nil)))]
                 (if (.-ok response)
                   data
                   (throw (ex-info (or (:error/message data) "The request was rejected.")
                                   {:status (.-status response) :code (:error/code data)}))))))))

(defn- fetch-observation [{:keys [space path]}]
  (let [url (str "/v1/spaces/" (js/encodeURIComponent space) "/file-observation?path="
                 (js/encodeURIComponent path) "&include=preview")
        options #js {:method "GET" :mode "same-origin" :redirect "error"
                     :cache "no-store" :headers #js {:Accept "application/edn"}}]
    (when (exists? js/AbortSignal.timeout)
      (set! (.-signal options) (js/AbortSignal.timeout 15000)))
    (-> (js/fetch url options) (.then read-response))))

(defn- error-message [error]
  (let [{:keys [status code]} (ex-data error)]
    (case status
      401 "File observation requires v1 authentication (HTTP 401)."
      403 "This browser is not authorized to observe this file (HTTP 403)."
      (cond
        status (str "File observation unavailable (HTTP " status
                    (when (keyword? code) (str ", " code)) "): " (ex-message error))
        (= :invalid-v1-response code) "v1 did not return a valid file observation for this page."
        (= "TimeoutError" (.-name error)) "The file observation request timed out."
        :else "Could not reach the v1 file observation endpoint."))))

(defn- current? [state {:keys [context token]}]
  (and (identical? token (get-in state [:file-inspector :pending :token]))
       (= context (observation/context state))))

(defn- finish! [state render! request patch]
  (when (current? @state request)
    (swap! state update :file-inspector #(merge (dissoc % :pending) patch))
    (render!)))

(defn dispatch! [state render! action]
  (let [snapshot @state
        {:keys [baseline pending]} (:file-inspector snapshot)]
    (when-let [context (observation/context snapshot)]
      (when (case action
              :capture (and (not baseline) (not pending))
              :check (some? baseline)
              :focus (and baseline (not pending) (= "visible" (.-visibilityState js/document)))
              false)
        (let [file (dissoc context :view)
              request {:context context :token (js-obj)}]
          ;; Manual checks may supersede a pending recheck. Replace the token
          ;; before sending; even a successful older response then has no effect.
          (swap! state assoc :file-inspector {:locator file :baseline baseline :pending request})
          (render!)
          (-> (fetch-observation file)
              (.then (fn [latest]
                       (when (current? @state request)
                         (when-not (observation/valid-response? file latest)
                           (throw (ex-info "Invalid file observation" {:code :invalid-v1-response})))
                         (finish! state render! request
                                  (if baseline
                                    {:latest (dissoc latest :preview-text)
                                     :comparison (observation/compare-observations baseline latest)}
                                    {:baseline latest})))))
              (.catch (fn [error]
                        (finish! state render! request {:error (error-message error)})))))))))
