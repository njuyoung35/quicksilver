(ns quicksilver.cli.main-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [quicksilver.cli.format :as fmt]
            [quicksilver.cli.http :as http]
            [quicksilver.cli.main :as main])
  (:import [java.io StringReader StringWriter]
           [java.time Instant]))

(def ^:private sample-id
  #uuid "019b9d3f-5b4c-7c43-9a29-3c5a1e0e2f11")

(def ^:private sample-entry
  {:log/id sample-id
   :log/at #inst "2026-12-21T00:30:00Z"
   :log/sys-at #inst "2026-12-21T00:30:00Z"
   :log/tz "Asia/Seoul"
   :log/day "2026-12-21"
   :log/kind :entry
   :log/body "first CLI record"
   :log/tags #{:qs :m2}})

(def ^:private sample-checkpoint
  {:log/id #uuid "019b9d40-5b4c-7c43-9a29-3c5a1e0e2f12"
   :log/at #inst "2026-12-21T01:00:00Z"
   :log/sys-at #inst "2026-12-21T01:00:00Z"
   :log/tz "Asia/Seoul"
   :log/day "2026-12-21"
   :log/kind :checkpoint
   :log/body "M2 first checkpoint"
   :log/tags #{}})

(def ^:private sample-retro
  {:log/id #uuid "019b9d41-5b4c-7c43-9a29-3c5a1e0e2f13"
   :log/at #inst "2024-05-01T00:00:00Z"
   :log/sys-at #inst "2026-12-21T02:00:00Z"
   :log/tz "Asia/Seoul"
   :log/day "2024-05-01"
   :log/kind :entry
   :log/body "retro record"
   :log/tags #{}})

(def ^:private day-view
  {:day "2026-12-21"
   :zone-id "Asia/Seoul"
   :focus "TX-016 CLI 확인"
   :entries [sample-entry]
   :checkpoints [sample-checkpoint]
   :retroactive-recorded [sample-retro]})

(def ^:private append-success
  {:ok true
   :status 201
   :data {:inserted 1
          :skipped 0
          :entries [sample-entry]}
   :meta {:tx-id 1}})

(defn- run-cli
  ([args]
   (run-cli args {}))
  ([args {:keys [env stdin request]}]
   (let [requests (atom [])
         request-fn (fn [request-map]
                      (swap! requests conj request-map)
                      (if request
                        (request request-map)
                        {:ok true
                         :status 200
                         :data {:status :ok}
                         :meta {:tx-id 1}}))
         out (StringWriter.)
         err (StringWriter.)
         code (binding [main/*request-fn* request-fn
                        main/*env* (or env {})
                        *in* (StringReader. (or stdin ""))
                        *out* out
                        *err* err]
                (main/run args))]
     {:code code
      :out (str out)
      :err (str err)
      :requests @requests})))

(deftest parse-tags-test
  (testing "repeated, comma-separated, and prefixed tags"
    (is (= #{:qs :m2} (main/parse-tags ["qs,m2" " m2 " "  "])))
    (is (= #{:a :b :c} (main/parse-tags ["a" "b,c" "#c"])))
    (is (= #{:entry} (main/parse-tags ":entry")))
    (is (= #{} (main/parse-tags nil)))))

(deftest parse-props-test
  (testing "valid EDN map"
    (is (= {:foo 1 :bar {:baz true}}
           (main/parse-props "{:foo 1 :bar {:baz true}}"))))
  (testing "invalid EDN and non-map inputs"
    (is (thrown-with-msg? Exception #"Invalid --props EDN"
                          (main/parse-props "{:foo")))
    (is (thrown-with-msg? Exception #"must be an EDN map"
                          (main/parse-props "[1 2]")))
    (is (thrown-with-msg? Exception #"keys must be keywords"
                          (main/parse-props "{\"foo\" 1}")))))

(deftest parse-at-test
  (let [now (Instant/parse "2026-12-21T00:00:00Z")]
    (testing "HH:MM uses the selected zone's local date"
      (is (= (Instant/parse "2026-12-21T00:30:00Z")
             (main/parse-at "09:30" "Asia/Seoul" now)))
      (is (= (Instant/parse "2026-12-21T08:30:00Z")
             (main/parse-at "09:30" "Europe/Berlin" now))))
    (testing "local date-time and retrospective ISO values"
      (is (= (Instant/parse "2026-12-21T00:30:00Z")
             (main/parse-at "2026-12-21T09:30" "Asia/Seoul" now)))
      (is (= (Instant/parse "2024-05-01T21:00:00Z")
             (main/parse-at "2024-05-01T21:00:00Z" "Asia/Seoul" now)))
      (is (= (Instant/parse "2024-05-01T14:30:00Z")
             (main/parse-at "2024-05-01T23:30:00+09:00" "Asia/Seoul" now))))
    (testing "invalid values and zones are reported"
      (is (thrown-with-msg? Exception #"Invalid time value"
                            (main/parse-at "not-a-time" "Asia/Seoul" now)))
      (is (thrown-with-msg? Exception #"Invalid time zone"
                            (main/parse-at "09:30" "Not/AZone" now))))))

(deftest format-test
  (testing "pretty day view shows focus, timeline, and retroactive records"
    (let [text (fmt/format-pretty day-view)]
      (is (str/includes? text "Focus: TX-016 CLI 확인"))
      (is (str/includes? text "[09:30] first CLI record #m2 #qs"))
      (is (str/includes? text "[10:00] [checkpoint] M2 first checkpoint"))
      (is (str/includes? text "Retroactive recorded:"))
      (is (str/includes? text "retro record"))
      (is (str/includes? text "(recorded 2026-12-21)"))))
  (testing "edn and tsv output contracts"
    (is (= (pr-str day-view) (fmt/format-edn day-view)))
    (let [entry (assoc sample-entry
                       :log/body "line1\nline2\tend"
                       :log/tags #{:b :a})
          row (fmt/format-tsv [entry])]
      (is (= (str "2026-12-21\t09:30\tentry\ta,b\tline1 line2 end\t" sample-id)
             row))
      (is (not (str/includes? row "\n")))
      (is (= 6 (count (str/split row #"\t")))))
    (is (nil? (fmt/format-tsv {:status :ok})))
    (is (str/includes? (fmt/format-pretty {:inserted 0 :skipped 1 :entries []})
                       "skipped 1"))
    (is (= "health: ok" (fmt/format-pretty {:status :ok})))
    (is (= "logs: 2, days: 1" (fmt/format-pretty {:logs 2 :days 1})))))

(deftest http-client-test
  (testing "request serializes EDN and sends contract headers"
    (let [seen (atom nil)
          response {:status 201
                    :body "{:ok true :data {:inserted 1} :meta {:tx-id 7}}"}
          result (http/request {:method :post
                                :url "http://example.test/"
                                :path "/cmd/log"
                                :query {"text" "two words"}
                                :body {:log/body "x"}
                                :client (fn [request-opts]
                                          (reset! seen request-opts)
                                          response)})]
      (is (:ok result))
      (is (= 201 (:status result)))
      (is (= {:inserted 1} (:data result)))
      (is (= 7 (get-in result [:meta :tx-id])))
      (is (= "http://example.test/cmd/log" (:uri @seen)))
      (is (= :post (:method @seen)))
      (is (= {"text" "two words"} (:query-params @seen)))
      (is (false? (:throw @seen)))
      (is (= "application/edn" (get-in @seen [:headers "Accept"])))
      (is (= "application/edn" (get-in @seen [:headers "Content-Type"])))
      (is (= (pr-str {:log/body "x"}) (:body @seen)))))
  (testing "HTTP error envelopes and connection failures normalize"
    (let [result (http/normalize-response
                  {:status 400
                   :body "{:ok false :error {:code :qs/invalid-input :message \"Bad\" :details {}}}"})]
      (is (false? (:ok result)))
      (is (= :http (:kind result)))
      (is (= 400 (:status result)))
      (is (= :qs/invalid-input (get-in result [:error :code]))))
    (let [result (http/request {:url "http://example.test"
                                :path "/sys/health"
                                :client (fn [_]
                                          (throw (java.net.ConnectException. "Connection refused")))})]
      (is (false? (:ok result)))
      (is (= :connection (:kind result)))
      (is (str/includes? (:error result) "Connection refused")))))

(deftest dispatch-test
  (testing "health request and output"
    (let [{:keys [code out requests]} (run-cli ["health"])]
      (is (zero? code))
      (is (= "health: ok\n" out))
      (is (= [{:method :get
               :url "http://127.0.0.1:18081"
               :path "/sys/health"}]
             requests))))
  (testing "add normalizes options into the EDN request body"
    (let [{:keys [code out requests]}
          (run-cli ["add" "first" "log"
                    "-t" "qs,m2"
                    "--id" (str sample-id)
                    "--at" "2026-12-21T09:30"
                    "--tz" "Asia/Seoul"
                    "--props" "{:source :cli}"]
                   {:env {"QS_TZ" "Europe/Berlin"}
                    :request (constantly append-success)})
          request (first requests)]
      (is (zero? code))
      (is (str/includes? out "inserted 1, skipped 0"))
      (is (str/includes? out (str "id: " sample-id)))
      (is (= :post (:method request)))
      (is (= "/cmd/log" (:path request)))
      (is (= "first log" (get-in request [:body :log/body])))
      (is (= #{:qs :m2} (get-in request [:body :log/tags])))
      (is (= sample-id (get-in request [:body :log/id])))
      (is (= "Asia/Seoul" (get-in request [:body :log/tz])))
      (is (not (contains? (:body request) :log/kind)))
      (is (= {:source :cli} (get-in request [:body :log/props])))
      (is (= (inst-ms #inst "2026-12-21T00:30:00Z")
             (inst-ms (get-in request [:body :log/at]))))))
  (testing "checkpoint shortcut sends checkpoint kind"
    (let [{:keys [code requests]}
          (run-cli ["checkpoint" "checkpoint body"
                    "--tz" "Asia/Seoul"]
                   {:request (constantly append-success)})]
      (is (zero? code))
      (is (= :checkpoint (get-in (first requests) [:body :log/kind])))))
  (testing "focus sends the selected day and tz; clear sends nil"
    (let [focus-result {:ok true
                        :status 200
                        :data {:day/key "2026-12-21"
                               :day/updated-at #inst "2026-12-21T00:00:00Z"
                               :day/tz "Asia/Seoul"}}
          set-result (run-cli ["focus" "TX-016 CLI 확인"
                               "--day" "2026-12-21"
                               "--tz" "Asia/Seoul"]
                              {:request (constantly focus-result)})
          clear-result (run-cli ["focus" "--clear"
                                 "--day" "2026-12-21"
                                 "--tz" "Asia/Seoul"]
                                {:request (constantly focus-result)})
          set-body (get-in set-result [:requests 0 :body])
          clear-body (get-in clear-result [:requests 0 :body])]
      (is (zero? (:code set-result)))
      (is (= "TX-016 CLI 확인" (:day/focus set-body)))
      (is (= "2026-12-21" (:day/key set-body)))
      (is (= "Asia/Seoul" (:day/tz set-body)))
      (is (zero? (:code clear-result)))
      (is (contains? clear-body :day/focus))
      (is (nil? (:day/focus clear-body)))
      (is (str/includes? (:out clear-result) "focus cleared"))))
  (testing "today passes tz and retroactive flag; --no-retroactive disables it"
    (let [day-result {:ok true :status 200 :data day-view}
          with-retro (run-cli ["today" "--tz" "Asia/Seoul"]
                              {:request (constantly day-result)})
          without-retro (run-cli ["today" "--no-retroactive" "--tz" "Asia/Seoul"]
                                 {:request (constantly day-result)})]
      (is (zero? (:code with-retro)))
      (is (= {"tz" "Asia/Seoul" "include-retroactive" "true"}
             (get-in with-retro [:requests 0 :query])))
      (is (= "false"
             (get-in without-retro [:requests 0 :query "include-retroactive"])))
      (is (str/includes? (:out with-retro) "Focus: TX-016 CLI 확인"))))
  (testing "logs sends filters and tsv output"
    (let [{:keys [code out requests]}
          (run-cli ["logs"
                    "-t" "qs,m2"
                    "--text" "checkpoint"
                    "--limit" "5"
                    "--format" "tsv"]
                   {:request (constantly {:ok true :status 200 :data [sample-checkpoint]})})]
      (is (zero? code))
      (is (= {"tags" "m2,qs"
              "text" "checkpoint"
              "limit" "5"}
             (get-in requests [0 :query])))
      (is (= (str "2026-12-21\t10:00\tcheckpoint\t\tM2 first checkpoint\t"
                  "019b9d40-5b4c-7c43-9a29-3c5a1e0e2f12\n")
             out))))
  (testing "URL environment default and --url override"
    (let [env-run (run-cli ["health"] {:env {"QS_URL" "http://example.test/"}})
          opt-run (run-cli ["health" "--url" "http://override.test/"])]
      (is (= "http://example.test" (get-in env-run [:requests 0 :url])))
      (is (= "http://override.test" (get-in opt-run [:requests 0 :url])))))
  (testing "stdin and - body input"
    (doseq [args [["add"] ["add" "-"]]]
      (let [{:keys [code requests]}
            (run-cli args {:stdin "from standard input\n"
                           :request (constantly append-success)})]
        (is (zero? code))
        (is (= "from standard input"
               (get-in requests [0 :body :log/body]))))))
  (testing "skip-only response reports skipped 1"
    (let [{:keys [code out]}
          (run-cli ["add" "duplicate" "--id" (str sample-id)]
                   {:request (constantly {:ok true
                                          :status 200
                                          :data {:inserted 0
                                                 :skipped 1
                                                 :entries []}})})]
      (is (zero? code))
      (is (str/includes? out "skipped 1")))))

(deftest exit-code-test
  (testing "success is 0"
    (is (zero? (:code (run-cli ["health"])))))
  (testing "connection and HTTP failures are 1 with server guidance"
    (let [connection (run-cli ["health"]
                              {:request (constantly {:ok false
                                                     :kind :connection
                                                     :error "Connection refused"})})
          http-error (run-cli ["health"]
                              {:request (constantly {:ok false
                                                     :kind :http
                                                     :status 500
                                                     :error {:code :qs/internal-error
                                                             :message "Internal server error"}})})]
      (is (= 1 (:code connection)))
      (is (str/includes? (:err connection) "Connection refused"))
      (is (str/includes? (:err connection) "just server"))
      (is (= 1 (:code http-error)))
      (is (str/includes? (:err http-error) "HTTP 500"))
      (is (str/includes? (:err http-error) "just server"))))
  (testing "CLI argument and syntax errors are 2"
    (let [unknown-command (run-cli ["not-a-command"])
          unknown-option (run-cli ["health" "--bogus" "x"])
          bad-time (run-cli ["add" "body" "--at" "not-a-time"])
          bad-props (run-cli ["add" "body" "--props" "{:foo"])]
      (is (= 2 (:code unknown-command)))
      (is (str/includes? (:err unknown-command) "Unknown command"))
      (is (= 2 (:code unknown-option)))
      (is (str/includes? (:err unknown-option) "Unknown option"))
      (is (= 2 (:code bad-time)))
      (is (str/includes? (:err bad-time) "Invalid time value"))
      (is (= 2 (:code bad-props)))
      (is (str/includes? (:err bad-props) "Invalid --props EDN"))
      (is (empty? (:requests unknown-command)))
      (is (empty? (:requests unknown-option)))
      (is (empty? (:requests bad-time)))
      (is (empty? (:requests bad-props)))))
  (testing "help is 0 and writes usage"
    (let [{:keys [code out]} (run-cli ["add" "--help"])]
      (is (zero? code))
      (is (str/includes? out "Usage: qs add")))))
