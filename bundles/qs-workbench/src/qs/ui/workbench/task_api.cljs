(ns qs.ui.workbench.task-api
  "Same-origin browser transport for the authenticated v1 PIM API."
  (:require [cljs.reader :as edn]
            [clojure.string :as str]))

(defn- encode-edn [value]
  ;; Every non-ASCII value in these requests is in a string. Escaping UTF-16
  ;; code units also makes the payload safe for v1 readers that decode chunks.
  (str/replace (pr-str value) #"[^\x00-\x7f]"
               (fn [unit] (str "\\u" (.padStart (.toString (.charCodeAt unit 0) 16) 4 "0")))))

(defn- read-response [response]
  (-> (.text response)
      (.then (fn [text]
               (let [type (some-> (.. response -headers (get "content-type")) str/lower-case)
                     data (when (and type (str/starts-with? type "application/edn"))
                            (try (edn/read-string text) (catch :default _ nil)))
                     status (.-status response)]
                 (cond
                   (not (.-ok response))
                   (throw (ex-info (or (when (string? (:error/message data)) (:error/message data))
                                       (str "v1 returned HTTP " status))
                                   {:status status :code (:error/code data)}))

                   (not (map? data))
                   (throw (ex-info "v1 did not return an EDN response map" {:code :invalid-v1-response}))

                   :else data))))))

(defn- request [space method endpoint body]
  (let [url (str "/v1/spaces/" (js/encodeURIComponent space) endpoint)
        options #js {:method method :mode "same-origin" :credentials "same-origin"
                     :redirect "error" :cache "no-store" :headers #js {:Accept "application/edn"}}]
    (when body
      (aset (.-headers options) "Content-Type" "application/edn")
      (aset options "body" (encode-edn body)))
    (when (exists? js/AbortSignal.timeout)
      (aset options "signal" (js/AbortSignal.timeout 15000)))
    (-> (js/fetch url options) (.then read-response))))

(defn query [space type]
  (request space "POST" "/query" {:limit 100
                                  :where (cond-> {:types #{type}}
                                           (= :pim/capture type) (assoc :tags-all #{"role/journal"}))}))

(defn preview [space op]
  (request space "POST" "/previews" {:ops [op]}))

(defn- transaction-path [transaction-id]
  (str "/transactions/" (js/encodeURIComponent transaction-id)))

(defn commit [space {:keys [transaction-id preview-id preview-digest]}]
  (request space "PUT" (transaction-path transaction-id)
           {:preview-id preview-id :preview-digest preview-digest}))

(defn receipt [space {:keys [transaction-id]}]
  (request space "GET" (transaction-path transaction-id) nil))
