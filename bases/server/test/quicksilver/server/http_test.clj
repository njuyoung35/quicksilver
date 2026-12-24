(ns quicksilver.server.http-test
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [malli.instrument :as mi]
            [matcher-combinators.test :refer [match?]]
            [muuntaja.core :as muuntaja]
            [quicksilver.log.api :as log]
            [quicksilver.server.system :as system])
  (:import [java.net URI URLEncoder]
           [java.net.http HttpClient HttpClient$Builder HttpHeaders HttpRequest
            HttpRequest$BodyPublishers HttpRequest$Builder HttpResponse
            HttpResponse$BodyHandlers]
           [java.nio.file Files]
           [java.nio.file.attribute FileAttribute]
           [java.time Duration]
           [java.util Date Optional]))

(def ^:dynamic *base-url* nil)

(use-fixtures :once
  (fn [run-tests]
    (let [options {:filters [(mi/-filter-ns 'quicksilver.server.auth)
                             (mi/-filter-ns 'quicksilver.server.routes)
                             (mi/-filter-ns 'quicksilver.server.system)
                             (mi/-filter-ns 'quicksilver.store.api)
                             (mi/-filter-ns 'quicksilver.log.api)]}]
      (try
        (mi/instrument! options)
        (run-tests)
        (finally
          (mi/unstrument! options))))))

(defn- temp-dir []
  (Files/createTempDirectory "quicksilver-server-test" (into-array FileAttribute [])))

(defn- delete-tree! [dir]
  (doseq [file (reverse (file-seq (io/file (str dir))))]
    (io/delete-file file true)))

(defn- with-server [f]
  (let [dir (temp-dir)
        started (system/start! {:db-path (str dir)
                                :host "127.0.0.1"
                                :port 0})]
    (try
      (binding [*base-url* (str "http://127.0.0.1:" (system/bound-port started))]
        (f))
      (finally
        (system/stop! started)
        (delete-tree! dir)))))

(use-fixtures :each with-server)

(def ^:private http-client
  (-> (HttpClient/newBuilder)
      (HttpClient$Builder/.connectTimeout (Duration/ofSeconds 5))
      (HttpClient$Builder/.build)))

(defn- request
  ([method path] (request method path {}))
  ([method path {:keys [accept content-type body]}]
   (let [builder (HttpRequest/newBuilder (URI/create (str *base-url* path)))]
     (HttpRequest$Builder/.timeout builder (Duration/ofSeconds 15))
     (when accept (HttpRequest$Builder/.header builder "Accept" accept))
     (when content-type (HttpRequest$Builder/.header builder "Content-Type" content-type))
     (HttpRequest$Builder/.method builder method
                                  (if body
                                    (HttpRequest$BodyPublishers/ofString ^String body)
                                    (HttpRequest$BodyPublishers/noBody)))
     (let [http-request (HttpRequest$Builder/.build builder)
           response (HttpClient/.send http-client http-request (HttpResponse$BodyHandlers/ofString))
           headers (HttpResponse/.headers response)]
       {:status (HttpResponse/.statusCode response)
        :content-type (Optional/.orElse (HttpHeaders/.firstValue headers "content-type") nil)
        :body (HttpResponse/.body response)}))))

(defn- parse-edn [response]
  (when (seq (:body response))
    (edn/read-string (:body response))))

(defn- parse-json [response]
  (when (seq (:body response))
    (muuntaja/decode "application/json" (:body response))))

(defn- json-body [data]
  (slurp (muuntaja/encode "application/json" data)))

(defn- encoded [value]
  (URLEncoder/encode (str value) "UTF-8"))

(defn- get-edn [path]
  (request "GET" path {:accept "application/edn"}))

(defn- post-edn [path data]
  (request "POST" path {:accept "application/edn"
                        :content-type "application/edn"
                        :body (pr-str data)}))

(defn- post-json [path data]
  (request "POST" path {:accept "application/json"
                        :content-type "application/json"
                        :body (json-body data)}))

(defn- create-anchor [body]
  (let [response (post-edn "/cmd/anchor" body)
        parsed (parse-edn response)]
    {:response response
     :body parsed
     :id (get-in parsed [:data :anchor/id])}))

(deftest live-export-edn-test
  (let [log-response (post-edn "/cmd/log" {:log/body "백업할 기록"
                                           :log/at #inst "2024-06-03T06:00:00Z"
                                           :log/tz "Asia/Seoul"
                                           :log/tags #{:backup :retroactive}
                                           :log/props {:import/key "original-1"}})
        day-response (post-edn "/cmd/day-focus" {:day/key "2024-06-03"
                                                 :day/focus "백업 드릴"
                                                 :day/tz "Asia/Seoul"})
        ;; The fixture runs without credentials in the disabled development mode.
        export-response (get-edn "/sys/export")
        snapshot (parse-edn export-response)
        original-log (-> log-response parse-edn :data :entries first)
        original-day (:data (parse-edn day-response))]
    (is (= 201 (:status log-response)))
    (is (= 200 (:status day-response)))
    (is (= 200 (:status export-response)))
    (is (str/starts-with? (:content-type export-response) "application/edn"))
    (is (= #{:ok :data :meta} (set (keys snapshot))))
    (is (true? (:ok snapshot)))
    (is (= (:meta (parse-edn day-response)) (:meta snapshot)))
    (is (= 1 (get-in snapshot [:data :version])))
    (is (inst? (get-in snapshot [:data :exported-at])))
    (is (= [original-log] (get-in snapshot [:data :logs])))
    (is (= [original-day] (get-in snapshot [:data :days])))))

(deftest build-config-honors-overrides
  (is (match? {:db-path "/tmp/qs-config-test"
               :host "127.0.0.1"
               :port 0}
              (system/build-config {:db-path "/tmp/qs-config-test"
                                    :host "127.0.0.1"
                                    :port 0}))))

(deftest health-and-stats-report-tx-id
  (let [health-response (request "GET" "/sys/health")
        health (parse-edn health-response)]
    (is (= 200 (:status health-response)))
    (is (str/starts-with? (str (:content-type health-response)) "application/edn"))
    (is (match? {:ok true
                 :data {:status :ok :auth/mode :disabled}
                 :meta {:tx-id int?}}
                health))
    (let [tx-id (:tx-id (:meta health))
          stats-response (get-edn "/sys/stats")
          stats (parse-edn stats-response)]
      (is (= 200 (:status stats-response)))
      (is (match? {:ok true :data {:logs 0 :days 0} :meta {:tx-id tx-id}} stats))
      (let [created-response (post-edn "/cmd/log" {:log/at #inst "2026-12-19T01:15:00Z"
                                                   :log/tz "Asia/Seoul"
                                                   :log/body "tx-id 기록"})
            created (parse-edn created-response)]
        (is (= 201 (:status created-response)))
        (is (match? {:ok true :data {:inserted 1 :skipped 0} :meta {:tx-id int?}} created))
        (is (> (get-in created [:meta :tx-id]) tx-id)))
      (let [after (parse-edn (get-edn "/sys/stats"))]
        (is (match? {:ok true :data {:logs 1 :days 0} :meta {:tx-id int?}} after))
        (is (> (get-in after [:meta :tx-id]) tx-id))))))

(deftest edn-round-trip-and-idempotent-append
  (let [id #uuid "0193b6f0-0000-7000-8000-000000000011"
        event #inst "2026-12-19T01:15:00Z"
        entry {:log/id id
               :log/at event
               :log/tz "Asia/Seoul"
               :log/body "EDN 한글 기록"
               :log/tags #{:journal :work}
               :log/props {:mood "good" :rating 5}}]
    (testing "first append"
      (let [response (post-edn "/cmd/log" entry)
            body (parse-edn response)]
        (is (= 201 (:status response)))
        (is (match? {:ok true
                     :data {:inserted 1
                            :skipped 0
                            :entries [{:log/id id
                                       :log/at event
                                       :log/tz "Asia/Seoul"
                                       :log/day "2026-12-19"
                                       :log/body "EDN 한글 기록"
                                       :log/tags #{:journal :work}
                                       :log/props {:mood "good" :rating 5}}]}
                     :meta {:tx-id int?}} body))))
    (testing "duplicate id is skipped without overwriting"
      (let [response (post-edn "/cmd/log" (assoc entry :log/body "변경 시도"))
            body (parse-edn response)]
        (is (= 200 (:status response)))
        (is (match? {:ok true :data {:inserted 0 :skipped 1 :entries []}
                     :meta {:tx-id int?}} body))))
    (testing "day view and query results keep the original entry"
      (let [day (parse-edn (request "GET" "/q/day/2026-12-19?tz=Asia/Seoul"))]
        (is (match? {:ok true
                     :data {:day "2026-12-19"
                            :zone-id "Asia/Seoul"
                            :focus nil
                            :day-entity nil
                            :entries [{:log/id id
                                       :log/body "EDN 한글 기록"
                                       :log/tags #{:journal :work}
                                       :log/props {:mood "good" :rating 5}}]
                            :checkpoints []
                            :retroactive-recorded []}
                     :meta {:tx-id int?}} day)))
      (let [logs (parse-edn (request "GET" "/q/logs"))]
        (is (match? {:ok true
                     :data [{:log/id id :log/body "EDN 한글 기록"}]
                     :meta {:tx-id int?}} logs)))
      (let [props (parse-edn (get-edn "/q/props"))]
        (is (match? {:ok true
                     :data {:mood {:count 1 :types {:string 1}}
                            :rating {:count 1 :types {:integer 1}}}
                     :meta {:tx-id int?}} props))))))

(deftest json-content-negotiation-and-transit
  (let [id #uuid "0193b6f0-0000-7000-8000-000000000012"
        event #inst "2026-12-19T02:00:00Z"
        entry {:log/id id
               :log/at event
               :log/tz "Asia/Seoul"
               :log/body "JSON 기록"
               :log/tags #{:json}}]
    (let [response (post-json "/cmd/log" entry)
          body (parse-json response)]
      (is (= 201 (:status response)))
      (is (str/starts-with? (str (:content-type response)) "application/json"))
      (is (match? {:ok true
                   :data {:inserted 1
                          :skipped 0
                          :entries [{:log/id (str id)
                                     :log/at "2026-12-19T02:00:00.000Z"
                                     :log/tz "Asia/Seoul"
                                     :log/day "2026-12-19"
                                     :log/body "JSON 기록"
                                     :log/tags ["json"]}]}
                   :meta {:tx-id int?}} body)))
    (let [response (request "GET" "/q/day/2026-12-19?tz=Asia/Seoul" {:accept "application/json"})
          body (parse-json response)]
      (is (= 200 (:status response)))
      (is (str/starts-with? (str (:content-type response)) "application/json"))
      (is (match? {:ok true
                   :data {:day "2026-12-19"
                          :zone-id "Asia/Seoul"
                          :entries [{:log/id (str id)
                                     :log/body "JSON 기록"
                                     :log/tags ["json"]
                                     :log/at "2026-12-19T02:00:00.000Z"}]}
                   :meta {:tx-id int?}} body)))
    (testing "transit+json is also negotiated"
      (let [response (request "GET" "/sys/health" {:accept "application/transit+json"})
            body (muuntaja/decode "application/transit+json" (:body response))]
        (is (= 200 (:status response)))
        (is (str/starts-with? (str (:content-type response)) "application/transit+json"))
        (is (match? {:ok true :data {:status :ok} :meta {:tx-id int?}} body))))))

(deftest today-and-day-view-use-requested-time-zone
  (let [kst-day (log/instant->day (Date.) "Asia/Seoul")
        kst (parse-edn (request "GET" "/q/today?tz=Asia/Seoul"))]
    (is (match? {:ok true
                 :data {:day kst-day :zone-id "Asia/Seoul"}
                 :meta {:tx-id int?}} kst)))
  (let [berlin-day (log/instant->day (Date.) "Europe/Berlin")
        berlin (parse-edn (request "GET" "/q/today?tz=Europe/Berlin&include-retroactive=true"))]
    (is (match? {:ok true
                 :data {:day berlin-day
                        :zone-id "Europe/Berlin"
                        :retroactive-recorded []}
                 :meta {:tx-id int?}} berlin))))

(deftest day-focus-endpoint-updates-and-retracts
  (let [logs-before (get-in (parse-edn (get-edn "/sys/stats")) [:data :logs])
        update-response (post-edn "/cmd/day-focus" {:day/key "2026-12-20"
                                                    :day/focus "집중"
                                                    :day/tz "Asia/Seoul"})
        updated (parse-edn update-response)]
    (is (= 200 (:status update-response)))
    (is (match? {:ok true
                 :data {:day/key "2026-12-20"
                        :day/focus "집중"
                        :day/tz "Asia/Seoul"
                        :day/updated-at inst?}
                 :meta {:tx-id int?}} updated))
    (is (= logs-before (get-in (parse-edn (get-edn "/sys/stats")) [:data :logs])))
    (is (match? {:ok true
                 :data {:day "2026-12-20"
                        :focus "집중"
                        :day-entity {:day/key "2026-12-20"
                                     :day/focus "집중"
                                     :day/tz "Asia/Seoul"}}}
                (parse-edn (request "GET" "/q/day/2026-12-20?tz=Asia/Seoul"))))
    (is (match? {:ok true}
                (parse-edn (post-edn "/cmd/day-focus" {:day/key "2026-12-20"
                                                       :day/focus "수정"}))))
    (is (match? {:data {:focus "수정"}}
                (parse-edn (request "GET" "/q/day/2026-12-20?tz=Asia/Seoul"))))
    (is (match? {:ok true}
                (parse-edn (post-edn "/cmd/day-focus" {:day/key "2026-12-20"
                                                       :day/focus "   "}))))
    (let [retracted (parse-edn (request "GET" "/q/day/2026-12-20?tz=Asia/Seoul"))]
      (is (match? {:ok true
                   :data {:focus nil
                          :day-entity {:day/key "2026-12-20"
                                       :day/tz "Asia/Seoul"}}}
                  retracted))
      (is (not (contains? (get-in retracted [:data :day-entity]) :day/focus))))
    (is (match? {:ok true}
                (parse-edn (post-edn "/cmd/day-focus" {:day/key "2026-12-20"
                                                       :day/focus "다시"}))))
    (is (match? {:ok true}
                (parse-edn (post-edn "/cmd/day-focus" {:day/key "2026-12-20"
                                                       :day/focus nil}))))
    (is (nil? (get-in (parse-edn (request "GET" "/q/day/2026-12-20?tz=Asia/Seoul"))
                      [:data :focus])))
    (is (= logs-before (get-in (parse-edn (get-edn "/sys/stats")) [:data :logs])))))

(deftest batch-append-and-query-axes-and-fts
  (let [retro-id #uuid "0193b6f0-0000-7000-8000-000000000013"
        recent-id #uuid "0193b6f0-0000-7000-8000-000000000014"
        batch [{:log/id retro-id
                :log/at #inst "2024-05-01T07:05:00Z"
                :log/tz "Asia/Seoul"
                :log/body "한글 검색 기록"
                :log/tags #{:work :import}
                :log/props {:project "qs"}}
               {:log/id recent-id
                :log/at #inst "2026-12-19T01:00:00Z"
                :log/tz "Asia/Seoul"
                :log/body "apple pie 기록"
                :log/tags #{:food}}]
        response (post-edn "/cmd/logs" batch)
        body (parse-edn response)]
    (is (= 201 (:status response)))
    (is (match? {:ok true :data {:inserted 2 :skipped 0} :meta {:tx-id int?}} body))
    (testing "valid axis finds the retroactive event"
      (is (match? {:ok true
                   :data [{:log/id retro-id :log/body "한글 검색 기록"}]
                   :meta {:tx-id int?}}
                  (parse-edn (request "GET"
                                      "/q/logs?axis=valid&from=2024-05-01T00:00:00Z&to=2024-05-02T00:00:00Z")))))
    (testing "recorded axis excludes it because ingestion happened now"
      (is (match? {:ok true :data [] :meta {:tx-id int?}}
                  (parse-edn (request "GET"
                                      "/q/logs?axis=recorded&from=2024-05-01T00:00:00Z&to=2024-05-02T00:00:00Z")))))
    (testing "FTS supports Korean and English"
      (is (match? {:ok true
                   :data [{:log/id retro-id :log/body "한글 검색 기록"}]
                   :meta {:tx-id int?}}
                  (parse-edn (request "GET" (str "/q/logs?axis=valid&text=" (encoded "한글"))))))
      (is (match? {:ok true
                   :data [{:log/id recent-id :log/body "apple pie 기록"}]
                   :meta {:tx-id int?}}
                  (parse-edn (request "GET" "/q/logs?axis=valid&text=apple")))))
    (testing "tags and limit filters"
      (is (match? {:ok true
                   :data [{:log/id retro-id}]
                   :meta {:tx-id int?}}
                  (parse-edn (request "GET" "/q/logs?tags=work&limit=5"))))
      (is (match? {:ok true
                   :data [{:log/id retro-id}]
                   :meta {:tx-id int?}}
                  (parse-edn (request "GET" "/q/logs?limit=1")))))
    (testing "retroactive day is queryable by its event day"
      (is (match? {:ok true
                   :data {:day "2024-05-01"
                          :entries [{:log/id retro-id :log/body "한글 검색 기록"}]}
                   :meta {:tx-id int?}}
                  (parse-edn (request "GET" "/q/day/2024-05-01?tz=Asia/Seoul")))))))

(deftest error-boundaries
  (testing "invalid input returns 400 with the standard error envelope"
    (let [response (post-edn "/cmd/log" {:log/body "   "})
          body (parse-edn response)]
      (is (= 400 (:status response)))
      (is (match? {:ok false
                   :error {:code :qs/invalid-input
                           :message string?
                           :details map?}} body))))
  (testing "malformed EDN body returns 400"
    (let [response (request "POST" "/cmd/log"
                            {:accept "application/edn"
                             :content-type "application/edn"
                             :body "{:log/body"})
          body (parse-edn response)]
      (is (= 400 (:status response)))
      (is (match? {:ok false
                   :error {:code :qs/invalid-input
                           :details map?}} body))))
  (testing "invalid day format returns 400"
    (let [response (request "GET" "/q/day/2026-99-99")
          body (parse-edn response)]
      (is (= 400 (:status response)))
      (is (match? {:ok false :error {:code :qs/invalid-input :details map?}} body))))
  (testing "invalid query option returns 400"
    (let [response (request "GET" "/q/logs?axis=bogus")
          body (parse-edn response)]
      (is (= 400 (:status response)))
      (is (match? {:ok false :error {:code :qs/invalid-input :details map?}} body))))
  (testing "unknown path returns 404"
    (let [response (request "GET" "/sys/unknown")
          body (parse-edn response)]
      (is (= 404 (:status response)))
      (is (match? {:ok false
                   :error {:code :qs/not-found
                           :message "Not found"
                           :details {}}} body)))))

(deftest anchor-query-and-lifecycle-routes-test
  (let [{:keys [response body id]} (create-anchor
                                    {:anchor/tags ["ops"]
                                     :desigs [{:desig/scheme "handle" :desig/value "@AidLab"}
                                              {:desig/scheme "code" :desig/value "AL-0014"}
                                              {:desig/scheme "label"
                                               :desig/value "자율주행 시뮬레이터"}]})
        detail-response (get-edn (str "/q/anchors/" id))
        detail (parse-edn detail-response)
        missing #uuid "0193b6f0-0000-7000-8000-000000000099"]
    (is (= 201 (:status response)))
    (is (uuid? id))
    (is (match? {:ok true
                 :data {:anchor/id id
                        :anchor/status :active
                        :anchor/tags #{:ops}}
                 :meta {:tx-id int?}} body))
    (is (= 200 (:status detail-response)))
    (is (match? {:ok true
                 :data {:anchor {:anchor/id id}
                        :absorbed-desigs []}
                 :meta {:tx-id int?}} detail))
    (is (= #{[:handle "@AidLab"]
             [:code "AL-0014"]
             [:label "자율주행 시뮬레이터"]}
           (set (map (juxt :desig/scheme :desig/value)
                     (get-in detail [:data :desigs])))))
    (testing "resolve returns 200 success envelopes for domain results"
      (let [resolved-response (get-edn "/q/resolve?sign=@AidLab")
            resolved (parse-edn resolved-response)
            not-found-response (get-edn "/q/resolve?sign=@missing")]
        (is (= 200 (:status resolved-response)))
        (is (= 200 (:status not-found-response)))
        (is (match? {:ok true
                     :data {:status :resolved
                            :anchor {:anchor/id id}
                            :matched-desig {:desig/scheme :handle
                                            :desig/value "@AidLab"}
                            :redirect-chain [id]
                            :via :active}
                     :meta {:tx-id int?}} resolved))
        (is (match? {:ok true
                     :data {:status :not-found
                            :anchor nil
                            :matched-desig nil
                            :redirect-chain []
                            :via nil}
                     :meta {:tx-id int?}} (parse-edn not-found-response)))))
    (testing "query validation"
      (doseq [path ["/q/resolve"
                    "/q/resolve?sign=@AidLab&scheme=bogus"
                    "/q/anchors?status=bogus"
                    "/q/anchors?limit=0"
                    "/q/anchors?limit=abc"
                    "/q/anchors?tag="]]
        (let [response (get-edn path)]
          (is (= 400 (:status response)) path)
          (is (match? {:ok false
                       :error {:code :qs/invalid-input
                               :details map?}}
                      (parse-edn response)) path))))
    (testing "list filters"
      (doseq [path ["/q/anchors"
                    "/q/anchors?status=all"
                    "/q/anchors?status=active"
                    "/q/anchors?tag=ops"
                    "/q/anchors?limit=1"]]
        (let [response (get-edn path)]
          (is (= 200 (:status response)) path)
          (is (match? {:ok true
                       :data [{:anchor/id id}]
                       :meta {:tx-id int?}}
                      (parse-edn response)) path)))
      (is (match? {:ok true :data [] :meta {:tx-id int?}}
                  (parse-edn (get-edn "/q/anchors?status=archived")))))
    (testing "archive and unarchive"
      (let [archive-response (post-edn "/cmd/anchor/archive" {:anchor/id id})
            archived (parse-edn archive-response)
            archived-list (parse-edn (get-edn "/q/anchors?status=archived"))
            unarchive-response (post-edn "/cmd/anchor/unarchive" {:anchor/id id})]
        (is (= 200 (:status archive-response)))
        (is (match? {:ok true
                     :data {:anchor/id id :anchor/status :archived}
                     :meta {:tx-id int?}} archived))
        (is (match? {:ok true :data [{:anchor/id id}]} archived-list))
        (is (= 200 (:status unarchive-response)))
        (is (match? {:ok true
                     :data {:anchor/id id :anchor/status :active}
                     :meta {:tx-id int?}} (parse-edn unarchive-response)))))
    (testing "detail and lifecycle error boundaries"
      (is (= 404 (:status (get-edn (str "/q/anchors/" missing)))))
      (is (= 400 (:status (get-edn "/q/anchors/not-a-uuid"))))
      (is (= 404 (:status (post-edn "/cmd/anchor/archive" {:anchor/id missing}))))
      (is (= 404 (:status (post-edn "/cmd/anchor/unarchive" {:anchor/id missing}))))
      (is (= 400 (:status (post-edn "/cmd/anchor/archive" {:anchor/id "bad"}))))
      (is (= 400 (:status (post-edn "/cmd/anchor/unarchive" {})))))
    (testing "create conflicts and malformed bodies"
      (let [explicit-id #uuid "0193b6f0-0000-7000-8000-0000000000a1"
            created (post-edn "/cmd/anchor" {:anchor/id explicit-id})
            duplicate (post-edn "/cmd/anchor" {:anchor/id explicit-id})]
        (is (= 201 (:status created)))
        (is (= 409 (:status duplicate)))
        (is (match? {:ok false
                     :error {:code :qs/conflict :details map?}}
                    (parse-edn duplicate))))
      (doseq [body [nil
                    {:desigs "not-a-vector"}
                    {:anchor/tags "not-a-tag-set"}
                    {:desigs [{:desig/scheme "code"
                               :desig/value "not a code"}]}]]
        (let [response (post-edn "/cmd/anchor" body)]
          (is (= 400 (:status response)) (pr-str body))
          (is (match? {:ok false
                       :error {:code :qs/invalid-input
                               :details map?}}
                      (parse-edn response))))))))

(deftest desig-and-merge-routes-test
  (let [source (create-anchor {:desigs [{:desig/scheme "handle"
                                         :desig/value "@source"}]})
        target (create-anchor {:desigs [{:desig/scheme "handle"
                                         :desig/value "@target"}]})
        add-response (post-edn "/cmd/desig" {:desig/target (:id target)
                                             :desig/scheme "handle"
                                             :desig/value "@target-two"
                                             :desig/primary? false})
        added (parse-edn add-response)
        added-id (get-in added [:data :desig/id])
        missing #uuid "0193b6f0-0000-7000-8000-000000000099"]
    (is (= 201 (:status (:response source)) (:status (:response target))))
    (is (= 201 (:status add-response)))
    (is (match? {:ok true
                 :data {:desig/target (:id target)
                        :desig/scheme :handle
                        :desig/value "@target-two"
                        :desig/primary? false}
                 :meta {:tx-id int?}} added))
    (testing "primary and retire transitions"
      (let [primary-response (post-edn "/cmd/desig/primary" {:desig/id added-id})
            retire-response (post-edn "/cmd/desig/retire" {:desig/id added-id})]
        (is (= 200 (:status primary-response)))
        (is (match? {:ok true
                     :data {:desig/id added-id :desig/primary? true}
                     :meta {:tx-id int?}} (parse-edn primary-response)))
        (is (= 200 (:status retire-response)))
        (is (match? {:ok true
                     :data {:desig/id added-id
                            :desig/retired-at inst?
                            :desig/primary? false}
                     :meta {:tx-id int?}} (parse-edn retire-response)))
        (is (= 409 (:status (post-edn "/cmd/desig/primary"
                                      {:desig/id added-id}))))))
    (testing "designation error boundaries"
      (is (= 404 (:status (post-edn "/cmd/desig"
                                    {:desig/target missing
                                     :desig/scheme "handle"
                                     :desig/value "@missing"}))))
      (is (= 409 (:status (post-edn "/cmd/desig"
                                    {:desig/target (:id source)
                                     :desig/scheme "handle"
                                     :desig/value "@target"}))))
      (is (= 400 (:status (post-edn "/cmd/desig"
                                    {:desig/target (:id target)
                                     :desig/scheme "handle"
                                     :desig/value "bad handle!"}))))
      (is (= 404 (:status (post-edn "/cmd/desig/retire" {:desig/id missing}))))
      (is (= 404 (:status (post-edn "/cmd/desig/primary" {:desig/id missing}))))
      (is (= 400 (:status (post-edn "/cmd/desig/retire" {:desig/id "bad"}))))
      (is (= 400 (:status (post-edn "/cmd/desig/primary" {})))))
    (testing "merge redirects and enforces active endpoints"
      (let [merge-response (post-edn "/cmd/anchor/merge"
                                     {:source-id (:id source)
                                      :target-id (:id target)})
            merged (parse-edn merge-response)
            redirect (parse-edn (get-edn "/q/resolve?sign=@source"))
            merged-list (parse-edn (get-edn "/q/anchors?status=merged"))]
        (is (= 200 (:status merge-response)))
        (is (match? {:ok true
                     :data {:anchor/id (:id source)
                            :anchor/status :merged
                            :anchor/merged-into (:id target)}
                     :meta {:tx-id int?}} merged))
        (is (match? {:ok true
                     :data {:status :redirected
                            :anchor {:anchor/id (:id target)}
                            :redirect-chain [(:id source) (:id target)]
                            :via :retired-desig}
                     :meta {:tx-id int?}} redirect))
        (is (match? {:ok true :data [{:anchor/id (:id source)}]}
                    merged-list))
        (is (= 409 (:status (post-edn "/cmd/anchor/archive"
                                      {:anchor/id (:id source)}))))
        (is (= 409 (:status (post-edn "/cmd/anchor/unarchive"
                                      {:anchor/id (:id source)}))))
        (is (= 409 (:status (post-edn "/cmd/anchor/merge"
                                      {:source-id (:id source)
                                       :target-id (:id source)}))))
        (is (= 409 (:status (post-edn "/cmd/anchor/merge"
                                      {:source-id (:id source)
                                       :target-id (:id target)}))))
        (is (= 404 (:status (post-edn "/cmd/anchor/merge"
                                      {:source-id missing
                                       :target-id (:id target)}))))
        (is (= 404 (:status (post-edn "/cmd/anchor/merge"
                                      {:source-id (:id source)
                                       :target-id missing}))))
        (is (= 400 (:status (post-edn "/cmd/anchor/merge"
                                      {:source-id "bad"
                                       :target-id (:id target)}))))
        (is (= 200 (:status (post-edn "/cmd/anchor/archive"
                                      {:anchor/id (:id target)}))))
        (is (= 200 (:status (post-edn "/cmd/anchor/unarchive"
                                      {:anchor/id (:id target)}))))))))

(deftest refs-backtrace-route-test
  (let [capture-log-response (post-edn "/cmd/log"
                                       {:log/at #inst "2026-12-20T01:00:00Z"
                                        :log/tz "Asia/Seoul"
                                        :log/body "오늘 @AidLab에서 AL-0014와 Q42 점검."})
        created (create-anchor {:desigs [{:desig/scheme "handle"
                                          :desig/value "@AidLab"}
                                         {:desig/scheme "code"
                                          :desig/value "AL-0014"}]})
        anchor-id (:id created)
        log-id (get-in (parse-edn capture-log-response)
                       [:data :entries 0 :log/id])
        resolved (parse-edn (get-edn "/q/refs?sign=@AidLab"))
        by-id (parse-edn (get-edn (str "/q/refs?id=" anchor-id)))
        day-hit (parse-edn (get-edn "/q/refs?sign=@AidLab&day=2026-12-20"))
        day-miss (parse-edn (get-edn "/q/refs?sign=@AidLab&day=2026-12-21"))
        scheme-hit (parse-edn (get-edn "/q/refs?sign=@AidLab&scheme=handle"))]
    (is (= 201 (:status capture-log-response)))
    (is (= 201 (:status (:response created))))
    (is (match? {:ok true
                 :data {:resolution {:status :resolved
                                     :anchor {:anchor/id anchor-id}}
                        :logs [{:log/id log-id :log/body "오늘 @AidLab에서 AL-0014와 Q42 점검."}]
                        :count 1}
                 :meta {:tx-id int?}} resolved))
    (is (= #{"handle:aidlab" "code:AL-0014"}
           (set (get-in resolved [:data :keys]))))
    (is (match? {:ok true
                 :data {:count 1 :logs [{:log/id log-id}]}
                 :meta {:tx-id int?}} by-id))
    (is (match? {:ok true :data {:count 1}} day-hit))
    (is (match? {:ok true :data {:count 0 :logs []}} day-miss))
    (is (match? {:ok true :data {:count 1}} scheme-hit))
    (testing "include-absorbed controls merged source matches"
      (let [source (create-anchor {:desigs [{:desig/scheme "handle"
                                             :desig/value "@absorb-src"}]})
            target (create-anchor {:desigs [{:desig/scheme "handle"
                                             :desig/value "@absorb-dst"}]})
            source-log (get-in (parse-edn
                                (post-edn "/cmd/log"
                                          {:log/at #inst "2026-12-20T02:00:00Z"
                                           :log/tz "Asia/Seoul"
                                           :log/body "@absorb-src 원본 기록"}))
                               [:data :entries 0 :log/id])
            target-log (get-in (parse-edn
                                (post-edn "/cmd/log"
                                          {:log/at #inst "2026-12-20T03:00:00Z"
                                           :log/tz "Asia/Seoul"
                                           :log/body "@absorb-dst 대상 기록"}))
                               [:data :entries 0 :log/id])
            merge-response (post-edn "/cmd/anchor/merge"
                                     {:source-id (:id source)
                                      :target-id (:id target)})
            with-absorbed (parse-edn (get-edn "/q/refs?sign=@absorb-dst"))
            without-absorbed (parse-edn
                              (get-edn
                               "/q/refs?sign=@absorb-dst&include-absorbed=false"))]
        (is (= 200 (:status merge-response)))
        (is (match? {:ok true :data {:count 2 :logs vector?}}
                    with-absorbed))
        (is (= #{source-log target-log}
               (set (map :log/id (get-in with-absorbed [:data :logs])))))
        (is (= [target-log]
               (mapv :log/id (get-in without-absorbed [:data :logs]))))))
    (testing "not-found and ambiguous mappings"
      (let [not-found (get-edn "/q/refs?sign=@missing")
            label-a (create-anchor {:desigs [{:desig/scheme "label"
                                              :desig/value "shared label"}]})
            label-b (create-anchor {:desigs [{:desig/scheme "label"
                                              :desig/value "shared label"}]})
            resolve-response (get-edn (str "/q/resolve?sign=" (encoded "shared label")))
            resolve-body (parse-edn resolve-response)
            ambiguous-response (get-edn (str "/q/refs?sign=" (encoded "shared label")))]
        (is (= 201 (:status (:response label-a)) (:status (:response label-b))))
        (is (= 404 (:status not-found)))
        (is (match? {:ok false
                     :error {:code :qs/not-found :details map?}}
                    (parse-edn not-found)))
        (is (= 200 (:status resolve-response)))
        (is (match? {:ok true
                     :data {:status :ambiguous
                            :anchor nil
                            :matched-desig nil
                            :redirect-chain []
                            :via nil}
                     :meta {:tx-id int?}} resolve-body))
        (is (= 409 (:status ambiguous-response)))
        (is (match? {:ok false
                     :error {:code :qs/conflict :details map?}}
                    (parse-edn ambiguous-response)))))
    (testing "refs query validation"
      (doseq [path ["/q/refs"
                    (str "/q/refs?sign=@AidLab&id=" anchor-id)
                    "/q/refs?sign=@AidLab&scheme=bogus"
                    "/q/refs?sign=@AidLab&day=2026-99-99"
                    "/q/refs?sign=@AidLab&limit=0"
                    "/q/refs?sign=@AidLab&include-absorbed=maybe"
                    "/q/refs?id=not-a-uuid"]]
        (let [response (get-edn path)]
          (is (= 400 (:status response)) path)
          (is (match? {:ok false
                       :error {:code :qs/invalid-input
                               :details map?}}
                      (parse-edn response)) path))))))

(deftest anchor-json-coercion-test
  (let [anchor-id #uuid "0193b6f0-0000-7000-8000-0000000000b1"
        response (post-json "/cmd/anchor"
                            {:anchor/id (str anchor-id)
                             :anchor/tags ["json"]
                             :desigs [{:desig/scheme "handle"
                                       :desig/value "@json-anchor"}]})
        body (parse-json response)
        desig-response (post-json "/cmd/desig"
                                  {:desig/target (str anchor-id)
                                   :desig/scheme "handle"
                                   :desig/value "@json-second"
                                   :desig/primary? "true"})
        desig-body (parse-json desig-response)]
    (is (= 201 (:status response)))
    (is (= (str anchor-id) (get-in body [:data :anchor/id])))
    (is (= ["json"] (get-in body [:data :anchor/tags])))
    (is (= 201 (:status desig-response)))
    (is (true? (get-in desig-body [:data :desig/primary?])))
    (is (= (str anchor-id) (get-in desig-body [:data :desig/target])))
    (is (= 200 (:status (get-edn (str "/q/anchors/" anchor-id)))))))

(deftest ttt-routes-over-http-default-to-preview-and-project-horizon
  (let [{:keys [id response]} (create-anchor
                               {:desigs [{:desig/scheme "handle"
                                          :desig/value "@http-ttt"}]})]
    (is (= 201 (:status response)))
    (let [set-response (post-edn "/cmd/ttt/set" {:ttt/target id
                                                 :ttt/state :active
                                                 :ttt/rule :rule/effort})
          detail (get-edn (str "/q/ttt/" id))
          horizon (get-edn "/q/horizon?lens=work&include-hidden=false&include-archived=false")
          invalid-bool (get-edn "/q/horizon?include-hidden=false&include-archived=maybe")
          preview-response (request "POST" "/sys/ttt/tick")
          preview (parse-edn preview-response)
          apply-response (post-json "/sys/ttt/tick"
                                    {:dry-run? false
                                     :as-of "2020-01-01T00:00:00Z"})]
      (is (= 200 (:status set-response)))
      (is (= :active (get-in (parse-edn set-response) [:data :ttt/state])))
      (is (= 200 (:status detail)))
      (is (= 200 (:status horizon)))
      (is (= id (get-in (parse-edn horizon) [:data :items 0 :entity/id])))
      (is (= 400 (:status invalid-bool)))
      (is (= 200 (:status preview-response)))
      (is (= :dry-run (get-in preview [:data :mode])))
      (is (= 200 (:status apply-response)))
      (is (= "apply" (get-in (parse-json apply-response) [:data :mode]))))))

(deftest evt-routes-over-http-test
  (let [event-id #uuid "019d0000-0000-7000-8000-000000000010"
        event-body {:evt/id event-id
                    :evt/kind :sim/http
                    :evt/at #inst "2026-12-24T00:00:00Z"
                    :evt/source "http-test"
                    :evt/summary "an event over HTTP"
                    :evt/refs #{#uuid "019d0000-0000-7000-8000-000000000001"}}
        created (post-edn "/cmd/evt" event-body)
        parsed (parse-edn created)
        id (get-in parsed [:data :events 0 :evt/id])
        duplicate (post-edn "/cmd/evt" event-body)
        json-event (post-json "/cmd/evt"
                              {:evt/kind "sim/http-json"
                               :evt/at "2026-12-24T01:00:00+09:00"
                               :evt/source "http-json"
                               :evt/summary "json event"
                               :evt/refs ["019d0000-0000-7000-8000-000000000001"]})
        batch (post-edn "/cmd/evts"
                        [{:evt/kind :diag/http-batch-a :evt/source "b" :evt/summary "a"}
                         {:evt/kind :diag/http-batch-b :evt/source "b" :evt/summary "b"}])]
    (is (= 201 (:status created)))
    (is (uuid? id))
    (is (= 200 (:status duplicate)))
    (is (= 1 (get-in (parse-edn duplicate) [:data :skipped])))
    (is (= 201 (:status json-event)))
    (is (= 201 (:status batch)))
    (is (= 200 (:status (get-edn "/q/evts"))))
    (is (= 200 (:status (get-edn "/q/evts?kind-ns=sim&pinned=false"))))
    (is (= 400 (:status (get-edn "/q/evts?pinned=maybe"))))
    (is (= 400 (:status (get-edn "/q/evts?ref=not-a-uuid"))))
    (is (= 200 (:status (get-edn (str "/q/evts/" id)))))
    (is (= 400 (:status (get-edn "/q/evts/not-a-uuid"))))
    (is (= 404 (:status (get-edn (str "/q/evts/" (java.util.UUID/randomUUID))))))
    (is (= 200 (:status (post-edn "/cmd/evt/pin" {:evt/id id :pinned? true}))))
    (is (= 400 (:status (post-edn "/cmd/evt/pin" {:evt/id id :pinned? "true"}))))
    (let [preview (request "POST" "/sys/evt/gc" {:accept "application/edn"})
          preview-body (parse-edn preview)]
      (is (= 200 (:status preview)))
      (is (= :dry-run (get-in preview-body [:data :mode]))))
    (let [applied (post-edn "/sys/evt/gc" {:dry-run? false :as-of "2030-01-01T00:00:00Z"})]
      (is (= 200 (:status applied)))
      (is (= :apply (get-in (parse-edn applied) [:data :mode]))))))
