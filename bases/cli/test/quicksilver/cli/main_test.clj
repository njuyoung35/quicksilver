(ns quicksilver.cli.main-test
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [quicksilver.cli.format :as fmt]
            [quicksilver.cli.http :as http]
            [quicksilver.cli.main :as main]
            [quicksilver.cli.spool :as spool])
  (:import [java.io StringReader StringWriter]
           [java.nio.file Files]
           [java.security MessageDigest]
           [java.time Instant]
           [java.util HexFormat]))

;; The Babashka task in projects/cli/bb.edn enumerates existing namespaces and
;; must remain untouched by TX-028. Execute the new module suite in this run.
(use-fixtures :once
  (fn [run-tests]
    (try
      (run-tests)
      (finally
        (require 'quicksilver.cli.ttt-test)
        (println "Testing quicksilver.cli.ttt-test")
        (clojure.test/test-vars
         (->> (ns-interns 'quicksilver.cli.ttt-test)
              vals
              (filter (comp :test meta))
              (sort-by (comp str :name meta))))))))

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

(def ^:private anchor-id
  #uuid "019c0260-0000-7000-8000-000000000001")

(def ^:private merged-anchor-id
  #uuid "019c0260-0000-7000-8000-000000000002")

(def ^:private desig-id
  #uuid "019c0260-0000-7000-8000-000000000003")

(def ^:private sample-anchor
  {:anchor/id anchor-id
   :anchor/status :active
   :anchor/created-at #inst "2026-12-21T00:30:00Z"
   :anchor/updated-at #inst "2026-12-21T00:30:00Z"
   :anchor/tags #{:robotics :qs}})

(def ^:private sample-desig
  {:desig/id desig-id
   :desig/target anchor-id
   :desig/scheme :handle
   :desig/value "@AidLab"
   :desig/norm "aidlab"
   :desig/primary? true
   :desig/valid-from #inst "2026-12-21T00:30:00Z"})

(def ^:private anchor-detail
  {:anchor sample-anchor
   :desigs [sample-desig]
   :absorbed-desigs []})

(defn- resolution-data
  ([status anchor via]
   (resolution-data status anchor via nil))
  ([status anchor via redirect-chain]
   {:status status
    :anchor anchor
    :matched-desig (when (contains? #{:resolved :redirected} status) sample-desig)
    :redirect-chain (or redirect-chain (if anchor [(:anchor/id anchor)] []))
    :via via}))

(def ^:private refs-resolution
  (resolution-data :redirected sample-anchor :merged-anchor
                   [merged-anchor-id anchor-id]))

(defn- refs-data [resolution logs]
  {:resolution resolution
   :keys ["handle:aidlab"]
   :logs logs
   :count (count logs)})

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

(def ^:private sample-snapshot
  {:version 1
   :exported-at #inst "2026-12-23T01:00:00Z"
   :logs [(assoc sample-retro
                 :log/body "이전 기록\nsecond line"
                 :log/tags #{:qs :backup}
                 :log/props {:source :cli})
          sample-entry]
   :days [{:day/key "2026-12-21"
           :day/focus "복원 확인"
           :day/updated-at #inst "2026-12-21T00:00:00Z"
           :day/tz "Asia/Seoul"}]
   :future/extra {:keys #{:some/namespaced-key} :ids [sample-id]}})

(def ^:private snapshot-response
  {:status 200
   :body (pr-str {:ok true :data sample-snapshot :meta {:tx-id 7}})})

(def ^:private snapshot-result
  (http/normalize-response snapshot-response))

(defn- isolated-env [env]
  (let [env (or env {})]
    (if (some #(contains? env %) ["QS_CONFIG" "XDG_CONFIG_HOME" "HOME"])
      env
      (assoc env "QS_CONFIG"
             (str (System/getProperty "java.io.tmpdir")
                  "/qs-cli-no-config-"
                  (java.util.UUID/randomUUID)
                  ".edn")))))

(defn- run-cli
  ([args]
   (run-cli args {}))
  ([args {:keys [env stdin request runner]}]
   (let [requests (atom [])
         request-fn (fn [request-map]
                      (swap! requests conj request-map)
                      (if request
                        (request request-map)
                        {:ok true
                         :status 200
                         :data {:status :ok}
                         :meta {:tx-id 1}}))
         process-runner (or runner
                            (fn [argv _]
                              (throw (ex-info "Unexpected external process"
                                              {:argv argv}))))
         out (StringWriter.)
         err (StringWriter.)
         code (binding [main/*request-fn* request-fn
                        main/*env* (isolated-env env)
                        main/*process-runner* process-runner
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
    (is (= "logs: 2, days: 1" (fmt/format-pretty {:logs 2 :days 1})))
    (is (= "auth: enabled, token id: read, role: read"
           (fmt/format-pretty {:auth/mode :enabled
                               :token/id "read"
                               :token/role :read})))
    (is (= "auth: disabled, token id: nil, role: nil"
           (fmt/format-pretty {:auth/mode :disabled
                               :token/id nil
                               :token/role nil})))))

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
      (is (= (pr-str {:log/body "x"}) (:body @seen))))
    (testing "a token attaches an Authorization: Bearer header"
      (let [seen (atom nil)
            response {:status 200
                      :body "{:ok true :data {:auth/mode :enabled} :meta {:tx-id 1}}"}]
        (http/request {:url "http://example.test"
                       :path "/sys/whoami"
                       :token "cli-token-0123456789"
                       :client (fn [request-opts]
                                 (reset! seen request-opts)
                                 response)})
        (is (= "Bearer cli-token-0123456789"
               (get-in @seen [:headers "Authorization"]))))))
  (testing "HTTP error envelopes and connection failures normalize"
    (let [result (http/normalize-response
                  {:status 400
                   :body "{:ok false :error {:code :qs/invalid-input :message \"Bad\" :details {}}}"})]
      (is (false? (:ok result)))
      (is (= :http (:kind result)))
      (is (= 400 (:status result)))
      (is (= :qs/invalid-input (get-in result [:error :code]))))
    (let [result (http/normalize-response
                  {:status 401
                   :body "{:ok false :error {:code :qs/unauthorized :message \"Missing\" :details {:reason :missing-token}}}"})]
      (is (= :unauthorized (:kind result)))
      (is (= 401 (:status result)))
      (is (= :qs/unauthorized (get-in result [:error :code]))))
    (let [result (http/normalize-response
                  {:status 403
                   :body "{:ok false :error {:code :qs/unauthorized :message \"Forbidden\" :details {:required-role :append :current-role :read}}}"})]
      (is (= :forbidden (:kind result)))
      (is (= 403 (:status result)))
      (is (= :qs/unauthorized (get-in result [:error :code]))))
    (let [result (http/request {:url "http://example.test"
                                :path "/sys/health"
                                :client (fn [_]
                                          (throw (java.net.ConnectException. "Connection refused")))})]
      (is (false? (:ok result)))
      (is (= :connection (:kind result)))
      (is (str/includes? (:error result) "Connection refused"))))
  (testing "a transport exception never echoes the token"
    (let [result (http/request {:url "http://example.test"
                                :path "/sys/whoami"
                                :token "cli-token-0123456789"
                                :client (fn [request-opts]
                                          (throw (IllegalArgumentException.
                                                  (get-in request-opts [:headers "Authorization"]))))})]
      (is (= :connection (:kind result)))
      (is (= "Bearer [redacted]" (:error result))))))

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
      (is (= :entry (get-in request [:body :log/kind])))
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

(deftest export-stdout-test
  (testing "the authenticated request and full EDN snapshot ignore valid display formatting"
    (let [seen (atom nil)
          token "admin-cli-token-0123456789"
          {:keys [code out err]}
          (binding [*print-length* 1 *print-level* 1]
            (run-cli ["export" "--format" "tsv"]
                     {:env {"QS_TOKEN" token}
                      :request #(http/request
                                 (assoc % :client (fn [request-opts]
                                                    (reset! seen request-opts)
                                                    snapshot-response)))}))]
      (is (zero? code))
      (is (= "" err))
      (is (= :get (:method @seen)))
      (is (= "http://127.0.0.1:18081/sys/export" (:uri @seen)))
      (is (= "application/edn" (get-in @seen [:headers "Accept"])))
      (is (= (str "Bearer " token) (get-in @seen [:headers "Authorization"])))
      (is (= (str (pr-str sample-snapshot) "\n") out))
      (is (= sample-snapshot (edn/read-string out)))))
  (testing "unsupported formats still follow the existing CLI option rules"
    (let [{:keys [code out requests]} (run-cli ["export" "--format" "json"])]
      (is (= 2 code))
      (is (= "" out))
      (is (empty? requests)))))

(defn- assert-snapshot-files [dir basename]
  (let [snapshot (fs/path dir basename)
        checksum (str snapshot ".sha256")
        file-bytes (Files/readAllBytes snapshot)
        digest (HexFormat/.formatHex (HexFormat/of)
                                     (MessageDigest/.digest (MessageDigest/getInstance "SHA-256") file-bytes))]
    (is (= (str (pr-str sample-snapshot) "\n") (slurp (str snapshot) :encoding "UTF-8")))
    (is (= (str digest "  " basename "\n") (slurp checksum :encoding "UTF-8")))
    (doseq [path [snapshot checksum]]
      (is (= "rw-------" (fs/posix->str (fs/posix-file-permissions path)))))
    (is (= #{basename (str basename ".sha256")} (set (map fs/file-name (fs/list-dir dir)))))))

(deftest export-file-test
  (fs/with-temp-dir [dir {}]
    (let [basename "기록 copy.edn"
          path (str (fs/path dir basename))
          opts {:env {"QS_FORMAT" "tsv"} :request (constantly snapshot-result)}]
      (testing "-o writes both mode-600 files and keeps stdout empty"
        (let [{:keys [code out err]} (run-cli ["export" "-o" path] opts)]
          (is (zero? code))
          (is (= "" out))
          (is (str/includes? err (str basename ".sha256")))
          (assert-snapshot-files dir basename)))
      (testing "--out --force replaces both regular files with fresh private files"
        (doseq [destination [path (str path ".sha256")]]
          (spit destination "old contents")
          (fs/set-posix-file-permissions destination "rw-r--r--"))
        (let [{:keys [code out]} (run-cli ["export" "--out" path "--force"] opts)]
          (is (zero? code))
          (is (= "" out))
          (assert-snapshot-files dir basename))))))

(deftest export-protects-existing-files-test
  (testing "either existing destination refuses the request without --force"
    (doseq [basename ["backup.edn" "backup.edn.sha256"]]
      (fs/with-temp-dir [dir {}]
        (let [existing (str (fs/path dir basename))
              path (str (fs/path dir "backup.edn"))]
          (spit existing "keep me")
          (let [{:keys [code out err requests]} (run-cli ["export" "--out" path])]
            (is (= 2 code))
            (is (= "" out))
            (is (str/includes? err (str "already exists: " existing)))
            (is (empty? requests))
            (is (= "keep me" (slurp existing)))
            (is (= [basename] (mapv fs/file-name (fs/list-dir dir)))))))))
  (testing "a sidecar created after preflight cannot be replaced; both temps are removed"
    (fs/with-temp-dir [dir {}]
      (let [path (str (fs/path dir "backup.edn"))
            checksum (str path ".sha256")
            {:keys [code out err]}
            (run-cli ["export" "--out" path]
                     {:request (fn [_]
                                 (spit checksum "concurrent file")
                                 snapshot-result)})]
        (is (= 2 code))
        (is (= "" out))
        (is (str/includes? err "already exists"))
        (is (= "concurrent file" (slurp checksum)))
        (is (= ["backup.edn.sha256"] (mapv fs/file-name (fs/list-dir dir)))))))
  (testing "--force refuses directories and symlinks, including dangling links, at either destination"
    (doseq [basename ["backup.edn" "backup.edn.sha256"]
            kind [:directory :symlink :dangling-symlink]]
      (fs/with-temp-dir [dir {}]
        (let [existing (fs/path dir basename)
              path (str (fs/path dir "backup.edn"))
              referent (fs/path dir "referent")]
          (if (= :directory kind)
            (fs/create-dir existing)
            (do
              (when (= :symlink kind)
                (spit (str referent) "keep me"))
              (fs/create-sym-link existing referent)))
          (let [{:keys [code out err requests]} (run-cli ["export" "--out" path "--force"])]
            (is (= 2 code))
            (is (= "" out))
            (is (str/includes? err "not a regular file"))
            (is (empty? requests))
            (is (if (= :directory kind) (fs/directory? existing) (fs/sym-link? existing)))
            (when (= :symlink kind)
              (is (= "keep me" (slurp (str referent)))))))))))

(deftest export-invalid-arguments-test
  (doseq [args [["export" "--force"]
                ["export" "-o"]
                ["export" "-o" ""]
                ["export" "-o" "-"]
                ["export" "-o" "file.edn/"]
                ["export" "-o" "line\nbreak.edn"]
                ["export" "-o" "back\\slash.edn"]]]
    (let [{:keys [code out requests]} (run-cli args)]
      (is (= 2 code))
      (is (= "" out))
      (is (empty? requests)))))

(deftest export-response-errors-test
  (fs/with-temp-dir [dir {}]
    (let [args ["export" "-o" (str (fs/path dir "backup.edn"))]]
      (doseq [[status details message]
              [[401 {:reason :missing-token} "missing bearer token"]
               [403 {:required-role :admin :current-role :read} "current role read lacks required role admin"]]]
        (let [{:keys [code out err]}
              (run-cli args {:request (constantly {:ok false :status status
                                                   :error {:details details}})})]
          (is (= 1 code))
          (is (= "" out))
          (is (str/includes? err (str "HTTP " status)))
          (is (str/includes? err message))
          (is (str/includes? err "QS_TOKEN"))
          (is (empty? (fs/list-dir dir)))))
      (testing "a success envelope without a complete v1 snapshot creates no files"
        (let [{:keys [code out err]}
              (run-cli args {:request (constantly (update snapshot-result :data dissoc :days))})]
          (is (= 1 code))
          (is (= "" out))
          (is (str/includes? err "expected a v1 snapshot"))
          (is (empty? (fs/list-dir dir))))))))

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

(deftest config-command-test
  (fs/with-temp-dir [dir {}]
    (testing "missing config file yields defaults"
      (let [config-path (str dir "/missing.edn")
            result (run-cli ["config"] {:env {"QS_CONFIG" config-path}})]
        (is (zero? (:code result)))
        (is (str/includes? (:out result)
                           (str "Config file: " config-path " (missing)")))
        (is (str/includes? (:out result)
                           "url: http://127.0.0.1:18081 [default]"))
        (is (str/includes? (:out result) "limit: none [default]"))
        (is (str/includes? (:out result) "token: nil [default]"))))
    (testing "config file settings and sources are shown"
      (let [config-path (str dir "/config.edn")
            _ (spit config-path
                    "{:url \"http://file\" :tz \"Europe/Berlin\" :format \"edn\" :limit 7}")
            result (run-cli ["config"] {:env {"QS_CONFIG" config-path}})
            parsed (edn/read-string (:out result))]
        (is (zero? (:code result)))
        (is (= config-path (:path parsed)))
        (is (true? (:exists? parsed)))
        (is (= "http://file" (get-in parsed [:settings :url :value])))
        (is (= :file (get-in parsed [:settings :url :source])))
        (is (= 7 (get-in parsed [:settings :limit :value])))
        (is (= :file (get-in parsed [:settings :limit :source])))))
    (testing "flags override environment and file values"
      (let [config-path (str dir "/override.edn")
            _ (spit config-path
                    "{:url \"http://file\" :tz \"Europe/Berlin\" :format \"tsv\"}")
            result (run-cli ["config" "--format" "edn"
                             "--url" "http://flag"
                             "--tz" "Asia/Seoul"]
                            {:env {"QS_CONFIG" config-path
                                   "QS_URL" "http://env"
                                   "QS_TZ" "Europe/Berlin"
                                   "QS_FORMAT" "pretty"}})
            parsed (edn/read-string (:out result))]
        (is (zero? (:code result)))
        (is (= "http://flag" (get-in parsed [:settings :url :value])))
        (is (= :flag (get-in parsed [:settings :url :source])))
        (is (= "Asia/Seoul" (get-in parsed [:settings :tz :value])))
        (is (= :flag (get-in parsed [:settings :tz :source])))
        (is (= :edn (get-in parsed [:settings :format :value])))
        (is (= :flag (get-in parsed [:settings :format :source])))))
    (testing "invalid config file exits 2 without an HTTP request"
      (let [unknown-path (str dir "/unknown.edn")
            malformed-path (str dir "/malformed.edn")]
        (spit unknown-path "{:bogus 1}")
        (spit malformed-path "{:url")
        (let [unknown-result (run-cli ["health"]
                                      {:env {"QS_CONFIG" unknown-path}})
              malformed-result (run-cli ["health"]
                                        {:env {"QS_CONFIG" malformed-path}})]
          (is (= 2 (:code unknown-result)))
          (is (str/includes? (:err unknown-result) "Unknown config key"))
          (is (empty? (:requests unknown-result)))
          (is (= 2 (:code malformed-result)))
          (is (str/includes? (:err malformed-result) "config file"))
          (is (empty? (:requests malformed-result))))))
    (testing "config init writes mode 600 and protects existing files"
      (let [config-path (str dir "/nested/config.edn")
            env {"QS_CONFIG" config-path}
            first-result (run-cli ["config" "init"] {:env env})
            second-result (run-cli ["config" "init"] {:env env})
            forced-result (run-cli ["config" "init" "--force"] {:env env})]
        (is (zero? (:code first-result)))
        (is (str/includes? (:out first-result) "mode 600"))
        (is (fs/exists? config-path))
        (is (= "rw-------"
               (fs/posix->str (fs/posix-file-permissions config-path))))
        (is (= 2 (:code second-result)))
        (is (str/includes? (:err second-result) "already exists"))
        (is (zero? (:code forced-result)))
        (is (= "rw-------"
               (fs/posix->str (fs/posix-file-permissions config-path))))))
    (testing "config limit is the logs default and the flag wins"
      (let [config-path (str dir "/limit.edn")
            _ (spit config-path "{:limit 3}")
            env {"QS_CONFIG" config-path}
            with-file-limit (run-cli ["logs"]
                                     {:env env
                                      :request (constantly {:ok true :status 200 :data []})})
            with-flag-limit (run-cli ["logs" "--limit" "5"]
                                     {:env env
                                      :request (constantly {:ok true :status 200 :data []})})]
        (is (zero? (:code with-file-limit)))
        (is (= "3" (get-in with-file-limit [:requests 0 :query "limit"])))
        (is (zero? (:code with-flag-limit)))
        (is (= "5" (get-in with-flag-limit [:requests 0 :query "limit"])))))))

(deftest grep-and-browse-test
  (let [logs-result {:ok true :status 200 :data [sample-entry sample-checkpoint]}
        tsv (fmt/format-tsv [sample-entry sample-checkpoint])]
    (testing "grep passes the TSV stream to rg and rehydrates matches"
      (let [calls (atom [])
            result (run-cli ["grep" "first" "--ignore-case" "--fixed-strings"
                             "--format" "edn"]
                            {:request (constantly logs-result)
                             :runner (fn [argv stdin]
                                       (reset! calls {:argv argv :stdin stdin})
                                       {:exit 0
                                        :out (fmt/format-tsv [sample-entry])
                                        :err ""})})]
        (is (zero? (:code result)))
        (is (= [sample-entry] (edn/read-string (:out result))))
        (is (= tsv (:stdin @calls)))
        (is (some #{"--ignore-case"} (:argv @calls)))
        (is (some #{"--fixed-strings"} (:argv @calls)))
        (is (= "/q/logs" (:path (first (:requests result)))))))
    (testing "grep no-match is a successful empty result"
      (let [result (run-cli ["grep" "missing" "--format" "edn"]
                            {:request (constantly logs-result)
                             :runner (fn [_ _] {:exit 1 :out "" :err ""})})]
        (is (zero? (:code result)))
        (is (= [] (edn/read-string (:out result))))))
    (testing "grep missing rg exits 1 with install guidance"
      (let [result (run-cli ["grep" "first"]
                            {:request (constantly logs-result)
                             :runner (fn [_ _]
                                       {:exit 127
                                        :out ""
                                        :err "not found"
                                        :spawn-error? true})})]
        (is (= 1 (:code result)))
        (is (str/includes? (:err result) "rg"))
        (is (str/includes? (:err result) "PATH"))))
    (testing "browse rehydrates the fzf selection"
      (let [calls (atom [])
            result (run-cli ["browse" "--format" "edn"
                             "--multi" "--query" "first" "--text" "first"]
                            {:request (constantly logs-result)
                             :runner (fn [argv stdin]
                                       (reset! calls {:argv argv :stdin stdin})
                                       {:exit 0
                                        :out (fmt/format-tsv [sample-entry])
                                        :err ""})})]
        (is (zero? (:code result)))
        (is (= [sample-entry] (edn/read-string (:out result))))
        (is (= tsv (:stdin @calls)))
        (is (some #{"--multi"} (:argv @calls)))
        (is (some #{"--query"} (:argv @calls)))
        (is (= "first" (get-in result [:requests 0 :query "text"])))))
    (testing "browse cancel is a quiet exit 0"
      (let [result (run-cli ["browse" "--format" "edn"]
                            {:request (constantly logs-result)
                             :runner (fn [_ _] {:exit 130 :out "" :err ""})})]
        (is (zero? (:code result)))
        (is (= "" (:out result)))))
    (testing "browse missing fzf exits 1 with install guidance"
      (let [result (run-cli ["browse"]
                            {:request (constantly logs-result)
                             :runner (fn [_ _]
                                       {:exit 127
                                        :out ""
                                        :err "not found"
                                        :spawn-error? true})})]
        (is (= 1 (:code result)))
        (is (str/includes? (:err result) "fzf"))
        (is (str/includes? (:err result) "PATH"))))
    (testing "browse with no logs does not invoke fzf"
      (let [called (atom false)
            result (run-cli ["browse" "--format" "edn"]
                            {:request (constantly {:ok true :status 200 :data []})
                             :runner (fn [_ _]
                                       (reset! called true)
                                       {:exit 0 :out "" :err ""})})]
        (is (zero? (:code result)))
        (is (false? @called))
        (is (= [] (edn/read-string (:out result))))))))

(deftest token-and-whoami-test
  (fs/with-temp-dir [dir {}]
    (let [config-path (str dir "/config.edn")
          file-token "file-token-0123456789"
          env-token "env-token-0123456789"]
      (spit config-path (pr-str {:token file-token}))
      (testing "config pretty output masks the file token and shows its source"
        (let [result (run-cli ["config"] {:env {"QS_CONFIG" config-path}})]
          (is (zero? (:code result)))
          (is (str/includes? (:out result)
                             "token: file...6789 [file]"))
          (is (not (str/includes? (:out result) file-token)))))
      (testing "QS_TOKEN wins over the file token and is masked"
        (let [result (run-cli ["config"]
                              {:env {"QS_CONFIG" config-path
                                     "QS_TOKEN" env-token}})]
          (is (zero? (:code result)))
          (is (str/includes? (:out result)
                             "token: env-...6789 [env]"))
          (is (not (str/includes? (:out result) env-token)))))
      (testing "config --format edn also masks the token"
        (let [result (run-cli ["config" "--format" "edn"]
                              {:env {"QS_CONFIG" config-path
                                     "QS_TOKEN" env-token}})
              parsed (edn/read-string (:out result))]
          (is (zero? (:code result)))
          (is (= "env-...6789"
                 (get-in parsed [:settings :token :value])))
          (is (= :env (get-in parsed [:settings :token :source])))
          (is (not (str/includes? (:out result) env-token)))))
      (testing "a short token is fully hidden"
        (spit config-path (pr-str {:token "tiny"}))
        (let [result (run-cli ["config"] {:env {"QS_CONFIG" config-path}})]
          (is (zero? (:code result)))
          (is (str/includes? (:out result) "token: *** [file]"))
          (is (not (str/includes? (:out result) "tiny")))))
      (testing "invalid token configuration never echoes credential material"
        (doseq [contents [(pr-str {:token [file-token]})
                          (str "{:token {" (pr-str file-token) " 1 " (pr-str file-token) " 2}}")]]
          (spit config-path contents)
          (let [result (run-cli ["config"] {:env {"QS_CONFIG" config-path}})]
            (is (= 2 (:code result)))
            (is (= "" (:out result)))
            (is (not (str/includes? (:err result) file-token))))))
      (testing "whoami renders pretty and EDN while carrying the config token"
        (spit config-path (pr-str {:token file-token}))
        (let [whoami-data {:auth/mode :enabled
                           :token/id "read"
                           :token/role :read}
              success {:ok true
                       :status 200
                       :data whoami-data
                       :meta {:tx-id 1}}
              pretty (run-cli ["whoami"]
                              {:env {"QS_CONFIG" config-path}
                               :request (constantly success)})
              edn-result (run-cli ["whoami" "--format" "edn"]
                                  {:env {"QS_CONFIG" config-path}
                                   :request (constantly success)})]
          (is (zero? (:code pretty)))
          (is (= "auth: enabled, token id: read, role: read\n"
                 (:out pretty)))
          (is (= "/sys/whoami" (:path (first (:requests pretty)))))
          (is (= file-token (:token (first (:requests pretty)))))
          (is (not (str/includes? (:out pretty) file-token)))
          (is (zero? (:code edn-result)))
          (is (= whoami-data (edn/read-string (:out edn-result))))))
      (testing "the CLI deliberately has no --token flag"
        (let [result (run-cli ["whoami" "--token" "abc"])]
          (is (= 2 (:code result)))
          (is (str/includes? (:err result) "Unknown option")))))))

(deftest auth-error-guidance-test
  (testing "401 explains a missing token and how to configure it"
    (let [result (run-cli ["whoami"]
                          {:request (constantly
                                     {:ok false
                                      :kind :unauthorized
                                      :status 401
                                      :error {:code :qs/unauthorized
                                              :message "Authentication required"
                                              :details {:reason :missing-token}}})})]
      (is (= 1 (:code result)))
      (is (= "" (:out result)))
      (is (str/includes? (:err result) "authentication failed (HTTP 401)"))
      (is (str/includes? (:err result) "missing bearer token"))
      (is (str/includes? (:err result) "QS_TOKEN"))
      (is (str/includes? (:err result) "config.edn"))
      (is (not (contains? (first (:requests result)) :token)))))
  (testing "401 explains an invalid token without echoing it"
    (let [token "invalid-cli-token-0123456789"
          result (run-cli ["whoami"]
                          {:env {"QS_TOKEN" token}
                           :request (constantly
                                     {:ok false
                                      :kind :unauthorized
                                      :status 401
                                      :error {:code :qs/unauthorized
                                              :message "Authentication failed"
                                              :details {:reason :invalid-token}}})})]
      (is (= 1 (:code result)))
      (is (str/includes? (:err result) "bearer token is invalid"))
      (is (str/includes? (:err result) "QS_TOKEN"))
      (is (str/includes? (:err result) "config.edn"))
      (is (not (str/includes? (:err result) token)))
      (is (= token (:token (first (:requests result)))))))
  (testing "403 reports the required and current roles"
    (let [token "read-cli-token-0123456789"
          result (run-cli ["add" "blocked"]
                          {:env {"QS_TOKEN" token}
                           :request (constantly
                                     {:ok false
                                      :kind :forbidden
                                      :status 403
                                      :error {:code :qs/unauthorized
                                              :message "Insufficient role"
                                              :details {:reason :insufficient-role
                                                        :required-role :append
                                                        :current-role :read}}})})]
      (is (= 1 (:code result)))
      (is (= "" (:out result)))
      (is (str/includes? (:err result) "permission denied (HTTP 403)"))
      (is (str/includes? (:err result) "current role read"))
      (is (str/includes? (:err result) "required role append"))
      (is (str/includes? (:err result) "QS_TOKEN"))
      (is (str/includes? (:err result) "config.edn"))
      (is (not (str/includes? (:err result) token)))
      (is (= token (:token (first (:requests result))))))))

(defn- spool-env [dir]
  {"QS_CONFIG" (str dir "/missing-config.edn")
   "QS_SPOOL_FILE" (str dir "/spool.ednl")})

(defn- spool-entry [index]
  {:log/id (java.util.UUID/randomUUID)
   :log/at #inst "2026-12-24T00:30:00Z"
   :log/tz "Asia/Seoul"
   :log/kind :entry
   :log/body (str "spool " index)
   :log/tags #{:offline}})

(deftest add-preissues-id-and-time-test
  (testing "default add sends UUIDv7 and event time before the HTTP request"
    (let [{:keys [code requests]}
          (run-cli ["add" "now"] {:request (constantly append-success)})
          body (get-in requests [0 :body])]
      (is (zero? code))
      (is (uuid? (:log/id body)))
      (is (= \7 (nth (str (:log/id body)) 14)))
      (is (inst? (:log/at body)))
      (is (= :entry (:log/kind body))))))

(deftest offline-spool-test
  (fs/with-temp-dir [dir {}]
    (let [env (spool-env dir)
          spool-path (get env "QS_SPOOL_FILE")
          connection-failure {:ok false :kind :connection :error "Connection refused"}]
      (testing "connection failure spools one private line and exits 3"
        (let [{:keys [code out err]}
              (run-cli ["add" "offline capture" "-t" "offline"
                        "--at" "2024-05-01T00:15:00Z" "--tz" "Asia/Seoul"]
                       {:env env
                        :request (constantly connection-failure)})
              loaded (spool/read-spool env)
              entry (first (:entries loaded))]
          (is (= 3 code))
          (is (= "" out))
          (is (str/includes? err "Spooled log entry"))
          (is (str/includes? err "qs sync"))
          (is (= 1 (count (:entries loaded))))
          (is (= "offline capture" (:log/body entry)))
          (is (= #inst "2024-05-01T00:15:00Z" (:log/at entry)))
          (is (= "Asia/Seoul" (:log/tz entry)))
          (is (= :entry (:log/kind entry)))
          (is (= #{:offline} (:log/tags entry)))
          (is (= "rw-------" (fs/posix->str (fs/posix-file-permissions spool-path))))))
      (testing "HTTP 5xx also spools"
        (let [{:keys [code err]}
              (run-cli ["add" "server error"]
                       {:env env
                        :request (constantly {:ok false :kind :http :status 503
                                              :error "Service unavailable"})})]
          (is (= 3 code))
          (is (str/includes? err "Spooled"))
          (is (= 2 (count (:entries (spool/read-spool env)))))))
      (testing "4xx responses never write to the spool and exit 1"
        (let [before (slurp spool-path)]
          (doseq [[status error] [[400 {:code :qs/invalid-input
                                        :message "Bad request"
                                        :details {:index 0 :entry-error {:code :qs/invalid-input}}}]
                                  [401 {:code :qs/unauthorized
                                        :message "Authentication required"
                                        :details {:reason :missing-token}}]
                                  [403 {:code :qs/unauthorized
                                        :message "Insufficient role"
                                        :details {:reason :insufficient-role
                                                  :required-role :append
                                                  :current-role :read}}]]]
            (let [{:keys [code out err requests]}
                  (run-cli ["add" "must not spool"]
                           {:env env
                            :request (constantly {:ok false :kind :http :status status
                                                  :error error})})]
              (is (= 1 code))
              (is (= "" out))
              (is (= 1 (count requests)))
              (is (str/includes? err (str "HTTP " status)))))
          (is (= before (slurp spool-path)))))
      (testing "mutable commands are never spooled"
        (let [before (slurp spool-path)
              {:keys [code requests]}
              (run-cli ["focus" "blocked" "--day" "2026-12-24"]
                       {:env env
                        :request (constantly connection-failure)})]
          (is (= 1 code))
          (is (= 1 (count requests)))
          (is (= before (slurp spool-path))))))))

(deftest sync-test
  (fs/with-temp-dir [dir {}]
    (let [env (assoc (spool-env dir) "QS_TOKEN" "append-token-0123456789")
          spool-path (get env "QS_SPOOL_FILE")
          entries (vec (map spool-entry (range 1 3)))]
      (testing "status reports the path and pending count without a request"
        (spool/rewrite! env entries)
        (let [{:keys [code out requests]}
              (run-cli ["sync" "--status"]
                       {:env env
                        :request (fn [_] (throw (AssertionError. "status made a request")))})]
          (is (zero? code))
          (is (str/includes? out (str "spool: " spool-path)))
          (is (str/includes? out "pending: 2"))
          (is (empty? requests))))
      (testing "status supports EDN output"
        (let [{:keys [code out]}
              (run-cli ["sync" "--status" "--format" "edn"]
                       {:env env
                        :request (fn [_] (throw (AssertionError. "status made a request")))})]
          (is (zero? code))
          (is (= {:path spool-path :pending 2} (edn/read-string out)))))
      (testing "sync posts one batch and removes the confirmed spool"
        (let [{:keys [code out requests]}
              (run-cli ["sync"]
                       {:env env
                        :request (constantly {:ok true
                                              :status 201
                                              :data {:inserted 2 :skipped 0 :entries []}
                                              :meta {:tx-id 1}})})]
          (is (zero? code))
          (is (= "inserted 2, skipped 0, pending 0\n" out))
          (is (= 1 (count requests)))
          (is (= :post (get-in requests [0 :method])))
          (is (= "/cmd/logs" (get-in requests [0 :path])))
          (is (= "append-token-0123456789" (get-in requests [0 :token])))
          (is (= entries (get-in requests [0 :body])))
          (is (not (fs/exists? spool-path)))))
      (testing "malformed spool is preserved and reports the offending line"
        (spit spool-path "{:log/body \"ok\"}\n{:log/body\n")
        (let [before (slurp spool-path)
              sync-result (run-cli ["sync"] {:env env :request (fn [_] (throw (AssertionError. "invalid spool sent a request")))})
              status-result (run-cli ["sync" "--status"] {:env env :request (fn [_] (throw (AssertionError. "invalid status sent a request")))})
              entry-result (run-cli ["add" "x"] {:env env :request (constantly {:ok false :kind :connection :error "down"})})]
          (is (= 1 (:code sync-result)))
          (is (str/includes? (:err sync-result) "spool line 2"))
          (is (empty? (:requests sync-result)))
          (is (= 1 (:code status-result)))
          (is (str/includes? (:err status-result) "spool line 2"))
          (is (= 1 (:code entry-result)))
          (is (= before (slurp spool-path)))))
      (testing "a failed batch preserves every unconfirmed entry"
        (spool/rewrite! env entries)
        (let [before (slurp spool-path)
              {:keys [code err requests]}
              (run-cli ["sync"]
                       {:env env
                        :request (constantly {:ok false :kind :http :status 500
                                              :error {:code :qs/internal-error
                                                      :message "boom"}})})]
          (is (= 1 code))
          (is (str/includes? err "HTTP 500"))
          (is (str/includes? err "preserved"))
          (is (= 1 (count requests)))
          (is (= before (slurp spool-path)))))
      (testing "a later failed chunk leaves only the remaining entries"
        (let [many (vec (map spool-entry (range 1 102)))
              calls (atom [])]
          (spool/rewrite! env many)
          (let [{:keys [code requests]}
                (run-cli ["sync"]
                         {:env env
                          :request (fn [request]
                                     (swap! calls conj request)
                                     (if (= 1 (count @calls))
                                       {:ok true :status 201
                                        :data {:inserted 100 :skipped 0 :entries []}
                                        :meta {:tx-id 1}}
                                       {:ok false :kind :http :status 500
                                        :error {:code :qs/internal-error :message "later failure"}}))})]
            (is (= 1 code))
            (is (= 2 (count requests)))
            (is (= 100 (count (get-in @calls [0 :body]))))
            (is (= 1 (count (get-in @calls [1 :body]))))
            (is (= ["spool 101"] (mapv :log/body (:entries (spool/read-spool env))))))))
      (testing "missing and empty spools finish with zero pending"
        (spool/rewrite! env [])
        (let [{:keys [code out requests]}
              (run-cli ["sync"] {:env env :request (fn [_] (throw (AssertionError. "empty sync made a request")))})]
          (is (zero? code))
          (is (= "inserted 0, skipped 0, pending 0\n" out))
          (is (empty? requests)))))))

(deftest anchor-new-positional-sugar-test
  (let [created {:ok true :status 201 :data sample-anchor :meta {:tx-id 1}}]
    (testing "positional designations become a handle and a code"
      (let [{:keys [code out requests]}
            (run-cli ["anchor" "new" "@aidlab" "AL-0014"
                      "--label" "자율주행 시뮬레이터"
                      "-t" "robotics"]
                     {:request (constantly created)})
            body (get-in requests [0 :body])]
        (is (zero? code))
        (is (str/includes? out (str anchor-id)))
        (is (= 1 (count requests)))
        (is (= :post (get-in requests [0 :method])))
        (is (= "/cmd/anchor" (get-in requests [0 :path])))
        (is (= #{:robotics} (:anchor/tags body)))
        (is (= [{:desig/scheme :handle :desig/value "@aidlab"}
                {:desig/scheme :code :desig/value "AL-0014"}
                {:desig/scheme :label :desig/value "자율주행 시뮬레이터"}]
               (:desigs body)))))
    (testing "explicit scheme flags are combined with positional sugar"
      (let [{:keys [code requests]}
            (run-cli ["anchor" "new" "QS-1"
                      "--handle" "qs"
                      "--label" "Quicksilver"
                      "--nick" "QS"
                      "--uri" "https://Example.com/A"]
                     {:request (constantly created)})
            body (get-in requests [0 :body])]
        (is (zero? code))
        (is (= [{:desig/scheme :code :desig/value "QS-1"}
                {:desig/scheme :handle :desig/value "qs"}
                {:desig/scheme :label :desig/value "Quicksilver"}
                {:desig/scheme :nick :desig/value "QS"}
                {:desig/scheme :uri :desig/value "https://Example.com/A"}]
               (:desigs body)))))))

(deftest anchor-ls-test
  (testing "filters and formatters are applied to the anchor list"
    (let [response (constantly {:ok true :status 200 :data [sample-anchor]})
          tsv (run-cli ["anchor" "ls" "--status" "active"
                        "--tag" "robotics" "--limit" "10"
                        "--format" "tsv"]
                       {:request response})
          pretty (run-cli ["anchor" "ls"] {:request response})
          edn-result (run-cli ["anchor" "ls" "--format" "edn"]
                              {:request response})]
      (is (zero? (:code tsv)))
      (is (= {"status" "active"
              "tag" "robotics"
              "limit" "10"}
             (get-in tsv [:requests 0 :query])))
      (is (= (str anchor-id "\tactive\tqs,robotics\t\n") (:out tsv)))
      (is (zero? (:code pretty)))
      (is (str/includes? (:out pretty) (str "[active] " anchor-id)))
      (is (str/includes? (:out pretty) "#qs #robotics"))
      (is (zero? (:code edn-result)))
      (is (= [sample-anchor] (edn/read-string (:out edn-result))))))
  (testing "invalid status and limit exit 2 without a request"
    (doseq [args [["anchor" "ls" "--status" "deleted"]
                  ["anchor" "ls" "--tag" "qs,robotics"]
                  ["anchor" "ls" "--limit" "0"]
                  ["anchor" "ls" "--limit" "nope"]]]
      (let [{:keys [code requests]} (run-cli args)]
        (is (= 2 code))
        (is (empty? requests))))))

(deftest anchor-show-test
  (testing "a UUID goes directly to the anchor endpoint"
    (let [{:keys [code out requests]}
          (run-cli ["anchor" "show" (str anchor-id)]
                   {:request (constantly {:ok true :status 200
                                          :data anchor-detail})})]
      (is (zero? code))
      (is (= 1 (count requests)))
      (is (= (str "/q/anchors/" anchor-id) (:path (first requests))))
      (is (str/includes? out "Designations:"))
      (is (str/includes? out "@AidLab"))
      (is (str/includes? out "Absorbed designations:"))))
  (testing "a non-UUID resolves first and fetches the canonical anchor"
    (let [{:keys [code requests]}
          (run-cli ["anchor" "show" "@aidlab"]
                   {:request (fn [{:keys [path]}]
                               (if (= path "/q/resolve")
                                 {:ok true :status 200
                                  :data (resolution-data :redirected sample-anchor
                                                         :retired-desig)}
                                 {:ok true :status 200 :data anchor-detail}))})]
      (is (zero? code))
      (is (= ["/q/resolve" (str "/q/anchors/" anchor-id)]
             (mapv :path requests)))
      (is (= {"sign" "@aidlab"} (:query (first requests))))))
  (testing "a resolution failure exits 1 after the resolve request"
    (let [{:keys [code out err requests]}
          (run-cli ["anchor" "show" "@missing"]
                   {:request (constantly
                              {:ok true :status 200
                               :data (resolution-data :not-found nil nil [])})})]
      (is (= 1 code))
      (is (= "" out))
      (is (str/includes? err "not found"))
      (is (= ["/q/resolve"] (mapv :path requests))))))

(deftest anchor-mutation-test
  (let [resolve-ok {:ok true :status 200
                    :data (resolution-data :resolved sample-anchor :active)}
        anchor-response {:ok true :status 200 :data sample-anchor}
        desig-response {:ok true :status 201 :data sample-desig}]
    (testing "archive and unarchive resolve then post the canonical id"
      (doseq [[subcommand endpoint]
              [["archive" "/cmd/anchor/archive"]
               ["unarchive" "/cmd/anchor/unarchive"]]]
        (let [{:keys [code requests]}
              (run-cli ["anchor" subcommand "@aidlab"]
                       {:request (fn [{:keys [path]}]
                                   (if (= path "/q/resolve")
                                     resolve-ok
                                     anchor-response))})]
          (is (zero? code))
          (is (= ["/q/resolve" endpoint] (mapv :path requests)))
          (is (= :post (get-in requests [1 :method])))
          (is (= {:anchor/id anchor-id} (get-in requests [1 :body]))))))
    (testing "a UUID skips resolution for archive"
      (let [{:keys [code requests]}
            (run-cli ["anchor" "archive" (str anchor-id)]
                     {:request (constantly anchor-response)})]
        (is (zero? code))
        (is (= ["/cmd/anchor/archive"] (mapv :path requests)))
        (is (= {:anchor/id anchor-id} (get-in requests [0 :body])))))
    (testing "merge resolves both sides before posting canonical ids"
      (let [source-anchor (assoc sample-anchor
                                 :anchor/id merged-anchor-id
                                 :anchor/status :active
                                 :anchor/tags #{})
            {:keys [code requests]}
            (run-cli ["anchor" "merge" "@old" "@new"]
                     {:request (fn [{:keys [path query]}]
                                 (cond
                                   (not= path "/q/resolve")
                                   {:ok true :status 200 :data sample-anchor}

                                   (= "@old" (get query "sign"))
                                   {:ok true :status 200
                                    :data (resolution-data :resolved source-anchor :active)}

                                   :else
                                   {:ok true :status 200
                                    :data (resolution-data :resolved sample-anchor :active)}))})]
        (is (zero? code))
        (is (= ["/q/resolve" "/q/resolve" "/cmd/anchor/merge"]
               (mapv :path requests)))
        (is (= {:source-id merged-anchor-id :target-id anchor-id}
               (get-in requests [2 :body])))))
    (testing "desig add resolves the target and posts the designation"
      (let [{:keys [code requests]}
            (run-cli ["anchor" "desig" "add" "@aidlab"
                      "--code" "AL-100" "--primary"]
                     {:request (fn [{:keys [path]}]
                                 (if (= path "/q/resolve")
                                   resolve-ok
                                   desig-response))})]
        (is (zero? code))
        (is (= ["/q/resolve" "/cmd/desig"] (mapv :path requests)))
        (is (= {:desig/target anchor-id
                :desig/scheme :code
                :desig/value "AL-100"
                :desig/primary? true}
               (get-in requests [1 :body])))))
    (testing "desig requires exactly one scheme flag"
      (doseq [args [["anchor" "desig" "add" (str anchor-id)]
                    ["anchor" "desig" "add" (str anchor-id)
                     "--code" "A1" "--handle" "a"]]]
        (let [{:keys [code requests]} (run-cli args)]
          (is (= 2 code))
          (is (empty? requests)))))
    (testing "desig primary and retire validate UUIDs and post them"
      (doseq [[subcommand endpoint]
              [["primary" "/cmd/desig/primary"]
               ["retire" "/cmd/desig/retire"]]]
        (let [{:keys [code requests]}
              (run-cli ["anchor" "desig" subcommand (str desig-id)]
                       {:request (constantly desig-response)})]
          (is (zero? code))
          (is (= [endpoint] (mapv :path requests)))
          (is (= {:desig/id desig-id} (get-in requests [0 :body])))))
      (let [{:keys [code requests]}
            (run-cli ["anchor" "desig" "primary" "not-a-uuid"])]
        (is (= 2 code))
        (is (empty? requests))))))

(deftest anchor-fail-closed-test
  (let [not-found {:ok true :status 200
                   :data (resolution-data :not-found nil nil [])}
        ambiguous {:ok true :status 200
                   :data (resolution-data :ambiguous nil nil [])}]
    (testing "unresolved mutable targets never reach /cmd"
      (doseq [args [["anchor" "archive" "@missing"]
                    ["anchor" "unarchive" "@missing"]
                    ["anchor" "merge" "@missing" "@target"]
                    ["anchor" "desig" "add" "@missing" "--code" "X1"]]]
        (let [{:keys [code out err requests]}
              (run-cli args {:request (constantly not-found)})]
          (is (= 1 code))
          (is (= "" out))
          (is (str/includes? err "not found"))
          (is (= 1 (count requests)))
          (is (= ["/q/resolve"] (mapv :path requests))))))
    (testing "ambiguous resolution is reported and not mutated"
      (let [{:keys [code err requests]}
            (run-cli ["anchor" "archive" "@ambiguous"]
                     {:request (constantly ambiguous)})]
        (is (= 1 code))
        (is (str/includes? err "ambiguous"))
        (is (= ["/q/resolve"] (mapv :path requests)))))
    (testing "a target resolution failure happens before the merge request"
      (let [{:keys [code err requests]}
            (run-cli ["anchor" "merge" "@source" "@target"]
                     {:request (fn [{:keys [path query]}]
                                 (if (= path "/q/resolve")
                                   (if (= "@source" (get query "sign"))
                                     {:ok true :status 200
                                      :data (resolution-data :resolved sample-anchor :active)}
                                     not-found)
                                   (throw (AssertionError. "merge reached /cmd"))))})]
        (is (= 1 code))
        (is (str/includes? err "not found"))
        (is (= ["/q/resolve" "/q/resolve"] (mapv :path requests)))
        (is (not-any? #(str/starts-with? (:path %) "/cmd/") requests)))))
  (testing "mutable anchor commands never spool or exit 3"
    (fs/with-temp-dir [dir {}]
      (let [env (spool-env dir)
            spool-path (get env "QS_SPOOL_FILE")
            failure {:ok false :kind :http :status 500
                     :error {:code :qs/internal-error :message "boom"}}
            cases [["anchor" "new" "@x"]
                   ["anchor" "archive" (str anchor-id)]
                   ["anchor" "desig" "primary" (str desig-id)]
                   ["anchor" "merge" (str anchor-id) (str merged-anchor-id)]
                   ["anchor" "desig" "add" (str anchor-id) "--code" "X1"]]]
        (doseq [args cases]
          (let [{:keys [code]} (run-cli args {:env env
                                              :request (constantly failure)})]
            (is (= 1 code))
            (is (not (fs/exists? spool-path)))))))))

(deftest ref-test
  (let [refs (refs-data refs-resolution [sample-entry])
        refs-response (constantly {:ok true :status 200 :data refs})]
    (testing "pretty output shows a redirect banner before the logs"
      (let [{:keys [code out requests]}
            (run-cli ["ref" "@old"] {:request refs-response})]
        (is (zero? code))
        (is (= "/q/refs" (:path (first requests))))
        (is (= {"sign" "@old"} (:query (first requests))))
        (is (str/includes? out "Redirected via merged-anchor"))
        (is (str/includes? out "first CLI record"))
        (is (< (str/index-of out "Redirected")
               (str/index-of out "first CLI record")))))
    (testing "an active resolution has no redirect banner"
      (let [{:keys [code out]}
            (run-cli ["ref" "@aidlab"]
                     {:request (constantly
                                {:ok true :status 200
                                 :data (refs-data
                                        (resolution-data :resolved sample-anchor :active)
                                        [sample-entry])})})]
        (is (zero? code))
        (is (str/includes? out "first CLI record"))
        (is (not (str/includes? out "Redirected")))))
    (testing "tsv is exactly the existing logs TSV columns without a banner"
      (let [{:keys [code out]} (run-cli ["ref" "@old" "--format" "tsv"]
                                        {:request refs-response})]
        (is (zero? code))
        (is (= (str (fmt/format-tsv [sample-entry]) "\n") out))
        (is (not (str/includes? out "Redirected")))))
    (testing "edn emits the complete references response"
      (let [{:keys [code out]} (run-cli ["ref" "@old" "--format" "edn"]
                                        {:request refs-response})]
        (is (zero? code))
        (is (= refs (edn/read-string out)))))
    (testing "UUID input uses id and options map to the refs query"
      (let [{:keys [code requests]}
            (run-cli ["ref" (str anchor-id)
                      "--scheme" "handle"
                      "--day" "2026-12-21"
                      "--limit" "5"
                      "--include-absorbed" "false"]
                     {:request refs-response})]
        (is (zero? code))
        (is (= {"id" (str anchor-id)
                "scheme" "handle"
                "day" "2026-12-21"
                "limit" "5"
                "include-absorbed" "false"}
               (get-in requests [0 :query])))))
    (testing "invalid ref options exit 2 without a request"
      (doseq [args [["ref" "@x" "--scheme" "bogus"]
                    ["ref" "@x" "--day" "2026-12-32"]
                    ["ref" "@x" "--limit" "0"]
                    ["ref" "@x" "--include-absorbed" "maybe"]]]
        (let [{:keys [code requests]} (run-cli args)]
          (is (= 2 code))
          (is (empty? requests)))))
    (testing "resolve-only resolves and reports success"
      (let [{:keys [code out requests]}
            (run-cli ["ref" (str anchor-id) "--resolve-only"]
                     {:request (constantly
                                {:ok true :status 200
                                 :data (resolution-data :resolved sample-anchor :active)})})]
        (is (zero? code))
        (is (= "/q/resolve" (:path (first requests))))
        (is (= {"sign" (str anchor-id)} (:query (first requests))))
        (is (str/includes? out "Resolution: resolved"))))
    (testing "resolve-only exits 0 for redirected designations"
      (let [{:keys [code out]}
            (run-cli ["ref" "@retired" "--scheme" "handle" "--resolve-only"]
                     {:request (constantly
                                {:ok true :status 200
                                 :data (resolution-data :redirected sample-anchor
                                                        :retired-desig)})})]
        (is (zero? code))
        (is (str/includes? out "Resolution: redirected"))
        (is (str/includes? out "Redirected via retired-desig"))))
    (testing "resolve-only exits 1 for missing or ambiguous signs"
      (doseq [[data message]
              [[(resolution-data :not-found nil nil []) "not found"]
               [(resolution-data :ambiguous nil nil []) "ambiguous"]]]
        (let [{:keys [code out err requests]}
              (run-cli ["ref" "@missing" "--resolve-only"]
                       {:request (constantly {:ok true :status 200 :data data})})]
          (is (= 1 code))
          (is (= "" out))
          (is (str/includes? err message))
          (is (= ["/q/resolve"] (mapv :path requests))))))))
