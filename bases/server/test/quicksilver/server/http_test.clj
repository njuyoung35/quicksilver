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
