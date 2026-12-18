(ns qs.host.revision.api
  "Read and manual-snapshot v1 routes for a Space's Git revision store.
  Routes are mounted only when the host config names the Space."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [promesa.core :as p]
            [qs.auth :as auth]
            [qs.host.revision.store :as store]
            [qs.host.revision.service :as service]
            [qs.http :as http]
            [qs.revision.ids :as ids]
            [qs.spaces :as spaces]))

(defn- wire-error [status code message]
  ;; Fully-qualified keys stay readable by the existing CLI EDN decoder.
  (binding [*print-namespace-maps* false]
    (http/edn-error status code message nil)))

(defn- unwrap-error [wrapped]
  (loop [current wrapped depth 0]
    (if (and (< depth 8)
             (= :sci/error (:type (ex-data current)))
             (ex-cause current))
      (recur (ex-cause current) (inc depth))
      current)))

(defn- error-response [wrapped]
  (let [error (unwrap-error wrapped)
        code (:code (ex-data error))
        status (case code
                 (:invalid-revision :invalid-path :invalid-request
                  :invalid-operation-id :invalid-message :invalid-mode :unsupported-mode
                  :unsupported-subset :unsupported-working-diff) 400
                 (:revision-disabled :revision-head-mismatch :revision-locked) 409
                 :limit-exceeded 413
                 :unsupported-file 415
                 :not-found 404
                 503)]
    (wire-error status code (or (ex-message error) "revision request failed"))))

(defn- no-store [response]
  (assoc-in response [:headers "cache-control"] "no-store"))

(defn- respond [operation]
  (-> (p/let [response operation] response)
      (.then no-store)
      (.catch (fn [error] (no-store (error-response error))))))

(defn- allowed? [cfg space]
  (contains? (:revision-spaces cfg) space))

(defn- with-space [cfg space handler]
  (if (and (allowed? cfg space) (spaces/space-root cfg space))
    (handler (spaces/space-root cfg space))
    (no-store (wire-error 404 :not-found "revision store is not available"))))

(defn- authorize [cfg req scope handler]
  (let [check (auth/authorize cfg req scope)]
    (if (:ok check)
      (handler)
      (let [response (:response check)
            parsed (try (edn/read-string (:body response)) (catch :default _ nil))]
        (no-store (wire-error (:status response)
                              (or (:error/code parsed) :forbidden)
                              (or (:error/message parsed) "authorization failed")))))))

(defn- read-body [req]
  (-> (http/read-body req)
      (.then (fn [text]
               (if (> (count text) (* 1024 1024))
                 (throw (ex-info "request body is too large"
                                 {:code :limit-exceeded}))
                 (if (str/blank? text)
                   {}
                   (let [value (edn/read-string text)]
                     (if (map? value)
                       value
                       (throw (ex-info "request body must be an EDN map"
                                       {:code :invalid-request}))))))))))

(defn- int-param [req key fallback]
  (let [value (http/query req key)]
    (if (and value (re-matches #"\d+" value))
      (js/parseInt value 10)
      fallback)))

(defn- text-response [body]
  {:status 200
   :headers {"content-type" "text/plain; charset=utf-8"}
   :body body})

(defn- file-response [body rev file]
  {:status 200
   :headers {"content-type" "application/octet-stream"
             "x-qs-revision" rev}
   :body body})

(defn routes [cfg]
  (when (seq (:revision-spaces cfg))
    [;; Static paths before :rev.
     ["GET" "/v1/spaces/:space/revisions/status"
      (fn [req {:keys [space]}]
        (with-space cfg space
                    (fn [root]
                      (authorize cfg req :space/read
                                 (fn []
                                   (respond (p/let [status (store/status root)]
                                              (http/edn (assoc status :space space)))))))))]
     ["POST" "/v1/spaces/:space/revisions/init"
      (fn [req {:keys [space]}]
        (with-space cfg space
                    (fn [root]
                      (authorize cfg req :space/commit
                                 (fn []
                                   (respond
                                    (-> (read-body req)
                                        (.then (fn [body]
                                                 (store/init! root {:mode (or (:mode body) :manual)})))
                                        (.then (fn [status]
                                                 (service/ensure-space! cfg space)
                                                 (http/edn (assoc status :space space)))))))))))]
     ["GET" "/v1/spaces/:space/revisions"
      (fn [req {:keys [space]}]
        (with-space cfg space
                    (fn [root]
                      (authorize cfg req :space/read
                                 (fn []
                                   (respond
                                    (p/let [log (store/log root
                                                           {:limit (int-param req "limit" 50)
                                                            :before (http/query req "before")
                                                            :q (http/query req "q")
                                                            :path (http/query req "path")})]
                                      (http/edn (assoc log :space space)))))))))]
     ["GET" "/v1/spaces/:space/revisions/diff"
      (fn [req {:keys [space]}]
        (with-space cfg space
                    (fn [root]
                      (authorize cfg req :space/read
                                 (fn []
                                   (respond
                                    (p/let [diff (store/diff root
                                                             {:from (http/query req "from")
                                                              :to (http/query req "to")
                                                              :path (http/query req "path")})]
                                      (text-response (or diff "")))))))))]
     ["GET" "/v1/spaces/:space/revisions/:rev/diff"
      (fn [req {:keys [space rev]}]
        (with-space cfg space
                    (fn [root]
                      (authorize cfg req :space/read
                                 (fn []
                                   (respond
                                    (p/let [diff (store/diff root
                                                             {:to rev
                                                              :path (http/query req "path")})]
                                      (text-response (or diff "")))))))))]
     ["GET" "/v1/spaces/:space/revisions/:rev/changes"
      (fn [req {:keys [space rev]}]
        (with-space cfg space
                    (fn [root]
                      (authorize cfg req :space/read
                                 (fn []
                                   (respond
                                    (p/let [changes (store/changes root rev)]
                                      (http/edn {:revision/changes 1
                                                 :rev rev
                                                 :changes changes}))))))))]
     ["GET" "/v1/spaces/:space/revisions/:rev/files/*path"
      (fn [req {:keys [space rev path]}]
        (with-space cfg space
                    (fn [root]
                      (authorize cfg req :space/read
                                 (fn []
                                   (let [file (http/decode-file-path path)]
                                     (respond
                                      (p/let [bytes (store/show root rev file)]
                                        (if bytes
                                          (file-response bytes rev file)
                                          (wire-error 404 :not-found "file is not present at this revision"))))))))))]
     ["GET" "/v1/spaces/:space/revisions/operations/:id"
      (fn [req {:keys [space id]}]
        (with-space cfg space
                    (fn [root]
                      (authorize cfg req :space/read
                                 (fn []
                                   (respond
                                    (p/let [receipt (store/read-receipt root id)]
                                      (if receipt
                                        (http/edn receipt)
                                        (wire-error 404 :not-found "operation receipt not found")))))))))]
     ["GET" "/v1/spaces/:space/revisions/:rev"
      (fn [req {:keys [space rev]}]
        (with-space cfg space
                    (fn [root]
                      (authorize cfg req :space/read
                                 (fn []
                                   (respond
                                    (p/let [commit (store/commit root rev)]
                                      (if commit
                                        (http/edn commit)
                                        (wire-error 404 :not-found "commit not found")))))))))]
     ["POST" "/v1/spaces/:space/revisions"
      (fn [req {:keys [space]}]
        (with-space cfg space
                    (fn [root]
                      (authorize cfg req :space/commit
                                 (fn []
                                   (respond
                                    (-> (read-body req)
                                        (.then (fn [body]
                                                 (store/snapshot! root
                                                                  {:operation-id (:operation-id body)
                                                                   :message (:message body)
                                                                   :expected-head (:expected-head body)
                                                                   :paths (:paths body)})))
                                        (.then http/edn))))))))]]))
