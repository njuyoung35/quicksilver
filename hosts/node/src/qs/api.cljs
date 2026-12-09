(ns qs.api
  "The v1 EDN API. Kept separate from the browser/JSON API so the external
  contract can evolve without changing the workbench."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [qs.auth :as auth]
            [qs.http :as http]
            [qs.pim :as pim]
            [qs.spaces :as spaces]
            ["node:fs" :as node-fs]))

(defn- space-exists? [cfg space]
  (boolean (spaces/find-space cfg space)))

(defn- result-response [result]
  (if (:ok result)
    (if (instance? js/Buffer (:body result))
      {:status (or (:status result) 200)
       :headers {"content-type" "application/octet-stream"}
       :body (:body result)}
      {:status (or (:status result) 200)
       :headers {"content-type" "application/edn; charset=utf-8"}
       :body (pr-str (:body result))})
    (http/edn-error (or (:status result) 400)
                    (or (:code result) :invalid-request)
                    (or (:message result) "request failed")
                    (:details result))))

(defn- ensure-space [cfg space handler]
  (if (space-exists? cfg space)
    (handler)
    (http/edn-error 404 :not-found (str "unknown space: " space) nil)))

(defn- authorized [cfg req scope handler]
  (let [check (auth/authorize cfg req scope)]
    (if (:ok check)
      (handler (:subject check))
      (:response check))))

(defn- read-space [cfg req space handler]
  (ensure-space cfg space
                (fn [] (authorized cfg req :space/read (fn [_] (handler))))))

(defn- read-edn-request [req]
  (-> (http/read-body req)
      (.then (fn [body]
               (if (> (count body) (* 4 1024 1024))
                 {:ok false :response (http/edn-error 413 :limit-exceeded "request too large" nil)}
                 (try
                   (let [value (edn/read-string body)]
                     (if (map? value)
                       {:ok true :value value}
                       {:ok false :response (http/edn-error 400 :invalid-request "request body must be an EDN map" nil)}))
                   (catch :default error
                     {:ok false :response (http/edn-error 400 :invalid-request (str "invalid EDN: " (ex-message error)) nil)})))))))

(defn- int-param [req key fallback]
  (let [value (http/query req key)]
    (if (and value (re-matches #"\d+" value))
      (js/parseInt value 10)
      fallback)))

(defn routes
  "Routes under /v1. All successful bodies are application/edn except blob
  reads, which are application/octet-stream."
  [cfg]
  [["POST" "/v1/resolve"
    (fn [req _]
      (authorized cfg req :space/read
                  (fn [_]
                    (-> (read-edn-request req)
                        (.then (fn [parsed]
                                 (if (:ok parsed)
                                   (http/edn (pim/resolve-space cfg (:value parsed)))
                                   (:response parsed))))))))]

   ["GET" "/v1/spaces"
    (fn [req _]
      (authorized cfg req :space/read
                  (fn [_]
                    (http/edn {:spaces (mapv #(select-keys % [:name :kind]) (spaces/list-spaces cfg))}))))]

   ["GET" "/v1/spaces/:space"
    (fn [_req {:keys [space]}]
      (ensure-space cfg space
                    (fn []
                      (authorized cfg _req :space/read
                                  (fn [_] (http/edn (pim/space-info cfg space)))))))]

   ["GET" "/v1/spaces/:space/vocabulary"
    (fn [req {:keys [space]}]
      (ensure-space cfg space
                    (fn []
                      (authorized cfg req :space/read
                                  (fn [_] (http/edn (pim/vocabulary-response cfg space)))))))]

   ["GET" "/v1/spaces/:space/records/:id"
    (fn [req {:keys [space id]}]
      (ensure-space cfg space
                    (fn []
                      (authorized cfg req :space/read
                                  (fn [_]
                                    (result-response (pim/get-record cfg space id (http/query req "revision") (when-let [value (http/query req "at-seq")] (js/parseInt value 10)))))))))]

   ["POST" "/v1/spaces/:space/query"
    (fn [req {:keys [space]}]
      (ensure-space cfg space
                    (fn []
                      (authorized cfg req :space/read
                                  (fn [_]
                                    (-> (read-edn-request req)
                                        (.then (fn [parsed]
                                                 (if (:ok parsed)
                                                   (http/edn (pim/query cfg space (:value parsed)))
                                                   (:response parsed))))))))))]

   ["GET" "/v1/spaces/:space/changes"
    (fn [req {:keys [space]}]
      (ensure-space cfg space
                    (fn []
                      (authorized cfg req :space/read
                                  (fn [_]
                                    (http/edn (pim/changes cfg space
                                                           (int-param req "after" 0)
                                                           (int-param req "limit" 50)
                                                           (int-param req "through" nil))))))))]

   ["GET" "/v1/spaces/:space/model"
    (fn [req {:keys [space]}]
      (read-space cfg req space #(http/edn (pim/object-model cfg space))))]

   ["GET" "/v1/spaces/:space/pages"
    (fn [req {:keys [space]}]
      (read-space cfg req space #(http/edn {:space space :pages (or (spaces/pages cfg space) [])})))]

   ["GET" "/v1/spaces/:space/pages/*path"
    (fn [req {:keys [space path]}]
      (read-space cfg req space
                  #(if-let [page (spaces/read-page-ref cfg {:space space :path (http/decode-file-path path)})]
                     (http/edn (assoc page :space space))
                     (http/edn-error 404 :not-found (str "page not found: " path) nil))))]

   ["GET" "/v1/spaces/:space/objects"
    (fn [req {:keys [space]}]
      (read-space cfg req space
                  #(let [state (pim/state cfg space)
                         records (->> (vals (:records state))
                                      (filter (fn [entry] (= :active (get-in entry [:version :state]))))
                                      vec)]
                     (http/edn {:space/id (:space-id state)
                                :head-seq (:head-seq state)
                                :records records
                                :pages (or (spaces/pages cfg space) [])}))))]

   ["PUT" "/v1/spaces/:space/blobs/:sha"
    (fn [req {:keys [space sha]}]
      (ensure-space cfg space
                    (fn []
                      (authorized cfg req :space/prepare
                                  (fn [_]
                                    (-> (http/read-bytes req)
                                        (.then (fn [buffer]
                                                 (result-response (pim/put-blob cfg space sha buffer))))))))))]

   ["GET" "/v1/spaces/:space/blobs/:sha"
    (fn [req {:keys [space sha]}]
      (ensure-space cfg space
                    (fn []
                      (authorized cfg req :space/read
                                  (fn [_] (result-response (pim/get-blob cfg space sha)))))))]

   ["POST" "/v1/spaces/:space/previews"
    (fn [req {:keys [space]}]
      (ensure-space cfg space
                    (fn []
                      (authorized cfg req :space/prepare
                                  (fn [subject]
                                    (-> (read-edn-request req)
                                        (.then (fn [parsed]
                                                 (if (:ok parsed)
                                                   (result-response (pim/create-preview cfg space (:value parsed) subject))
                                                   (:response parsed))))))))))]

   ["GET" "/v1/spaces/:space/previews/:id"
    (fn [req {:keys [space id]}]
      (ensure-space cfg space
                    (fn []
                      (authorized cfg req :space/read
                                  (fn [_] (result-response (pim/get-preview cfg space id)))))))]

   ["PUT" "/v1/spaces/:space/transactions/:id"
    (fn [req {:keys [space id]}]
      (ensure-space cfg space
                    (fn []
                      (authorized cfg req :space/commit
                                  (fn [subject]
                                    (-> (read-edn-request req)
                                        (.then (fn [parsed]
                                                 (if (:ok parsed)
                                                   (result-response (pim/commit-preview cfg space id (:value parsed) subject))
                                                   (:response parsed))))))))))]

   ["GET" "/v1/spaces/:space/transactions/:id"
    (fn [req {:keys [space id]}]
      (ensure-space cfg space
                    (fn []
                      (authorized cfg req :space/commit
                                  (fn [_] (result-response (pim/get-transaction cfg space id)))))))]])
