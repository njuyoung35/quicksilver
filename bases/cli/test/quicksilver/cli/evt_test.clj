(ns quicksilver.cli.evt-test
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [quicksilver.cli.format :as fmt]
            [quicksilver.cli.main :as main])
  (:import [java.io StringReader StringWriter]
           [java.util UUID]))

(def ^:private target #uuid "019c5000-0000-7000-8000-000000000001")
(def ^:private target-2 #uuid "019c5000-0000-7000-8000-000000000002")
(def ^:private event-id #uuid "019c5000-0000-7000-8000-000000000010")
(def ^:private run-id #uuid "019c5000-0000-7000-8000-000000000020")
(def ^:private now #inst "2026-12-24T00:00:00Z")

(def ^:private event
  {:evt/id event-id
   :evt/at now
   :evt/sys-at now
   :evt/kind :sim/run-finished
   :evt/source "sim"
   :evt/summary "run finished"
   :evt/refs #{target}
   :evt/run run-id
   :evt/pinned? false
   :evt/props {:run 1}})

(def ^:private event-list
  {:events [event] :count 1})

(def ^:private append-data
  {:inserted 1 :skipped 0 :events [event]})

(def ^:private gc-report
  {:mode :dry-run
   :now now
   :scanned 5
   :keep-count 2
   :protected-by-pin 1
   :protected-by-ref 1
   :archive-required 1
   :delete-ids []
   :deleted 0
   :items []})

(defn- isolated-env [env]
  (merge {"QS_TZ" "Asia/Seoul"
          "QS_CONFIG" (str (System/getProperty "java.io.tmpdir")
                           "/qs-evt-no-config-" (UUID/randomUUID) ".edn")}
         env))

(defn- run-cli
  ([args] (run-cli args {}))
  ([args {:keys [env request]}]
   (let [requests (atom [])
         request-fn (fn [request-map]
                      (swap! requests conj request-map)
                      (if request
                        (request request-map)
                        {:ok true :status 200 :data event-list :meta {:tx-id 1}}))
         out (StringWriter.)
         err (StringWriter.)
         code (binding [main/*request-fn* request-fn
                        main/*env* (isolated-env env)
                        main/*process-runner* (fn [_ _]
                                                (throw (ex-info "Unexpected process" {})))
                        *in* (StringReader. "")
                        *out* out
                        *err* err]
                (main/run args))]
     {:code code :out (str out) :err (str err) :requests @requests})))

(defn- resolution [status]
  {:ok true
   :status 200
   :data {:status status
          :anchor (when (= status :resolved) {:anchor/id target})
          :matched-desig nil
          :redirect-chain (if (= status :resolved) [target] [])
          :via (when (= status :resolved) :active)}
   :meta {:tx-id 1}})

(deftest evt-add-direct-uuid-ref-avoids-resolve-test
  (let [{:keys [code out requests]}
        (run-cli ["evt" "add"
                  "--kind" "sim/run-finished"
                  "--source" "sim"
                  "--summary" "run finished"
                  "--at" "2026-12-24T00:00:00Z"
                  "--dedupe-key" "run-001"
                  "--ref" (str target)
                  "--ref" (str target-2)
                  "--run" (str run-id)
                  "--pinned"
                  "--props" "{:run 1}"
                  "--format" "edn"]
                 {:request (constantly {:ok true :status 201 :data append-data})})]
    (is (zero? code))
    (is (= 1 (count requests)))
    (is (= ["/cmd/evt"] (mapv :path requests)))
    (is (= "http://127.0.0.1:18081" (:url (first requests))))
    (is (= {:evt/kind :sim/run-finished
            :evt/source "sim"
            :evt/summary "run finished"
            :evt/at "2026-12-24T00:00:00Z"
            :evt/dedupe-key "run-001"
            :evt/refs #{target target-2}
            :evt/run run-id
            :evt/pinned? true
            :evt/props {:run 1}}
           (:body (first requests))))
    (is (= append-data (edn/read-string out))))
  (testing "pretty output reports inserted and skipped counts"
    (let [{:keys [code out requests]}
          (run-cli ["evt" "add" "--kind" "sim/run-finished" "--source" "sim"
                    "--summary" "run finished" "--ref" (str target)]
                   {:request (constantly {:ok true :status 201 :data append-data})})]
      (is (zero? code))
      (is (= 1 (count requests)))
      (is (str/includes? out "inserted 1, skipped 0"))
      (is (str/includes? out (str event-id))))))

(deftest evt-add-non-uuid-ref-resolves-and-fails-closed-test
  (testing "a non-UUID reference resolves before the append request"
    (let [{:keys [code requests]}
          (run-cli ["evt" "add" "--kind" "sim/run-finished" "--source" "sim"
                    "--summary" "run finished" "--ref" "@aidlab"]
                   {:request (fn [request]
                               (if (= "/q/resolve" (:path request))
                                 (resolution :resolved)
                                 {:ok true :status 201 :data append-data}))})]
      (is (zero? code))
      (is (= ["/q/resolve" "/cmd/evt"] (mapv :path requests)))
      (is (= {"sign" "@aidlab"} (:query (first requests))))
      (is (= #{target} (get-in requests [1 :body :evt/refs])))))
  (testing "resolution failure never reaches /cmd/evt and explains direct UUIDs"
    (doseq [[result expected]
            [[{:ok false
               :kind :forbidden
               :status 403
               :error {:code :qs/unauthorized
                       :message "Insufficient role"
                       :details {:reason :insufficient-role
                                 :required-role :read
                                 :current-role :append}}}
              "permission denied (HTTP 403)"]
             [(resolution :not-found) "not found"]]]
      (let [{:keys [code err requests]}
            (run-cli ["evt" "add" "--kind" "sim/run-finished" "--source" "sim"
                      "--summary" "run finished" "--ref" "@aidlab"]
                     {:request (constantly result)})]
        (is (= 1 code))
        (is (= ["/q/resolve"] (mapv :path requests)))
        (is (str/includes? err expected))
        (is (str/includes? err "UUID directly"))
        (is (str/includes? err "--ref")))))
  (testing "UUID validation and blank options fail before HTTP"
    (doseq [args [["evt" "add" "--kind" "bad" "--source" "s" "--summary" "x"]
                  ["evt" "add" "--kind" "sim/x" "--source" "s" "--summary" "x"
                   "--run" "not-a-uuid"]
                  ["evt" "add" "--kind" "sim/x" "--source" "s" "--summary" "x"
                   "--at" "2026-12-24"]
                  ["evt" "add" "--kind" "sim/x" "--source" "s" "--summary" "x"
                   "--dedupe-key" "   "]]]
      (let [{:keys [code requests]} (run-cli args)]
        (is (= 2 code) (pr-str args))
        (is (empty? requests) (pr-str args))))))

(deftest evt-ls-filters-six-column-tsv-and-resolution-test
  (testing "UUID refs bypass resolution and all filters are forwarded"
    (let [{:keys [code requests]}
          (run-cli ["evt" "ls" "--kind" "sim/run-finished" "--kind-ns" "sim"
                    "--source" "sim" "--ref" (str target) "--run" (str run-id)
                    "--pinned" "false" "--from" "2026-12-01T00:00:00Z"
                    "--to" "2026-12-31T00:00:00Z" "--limit" "3"
                    "--format" "tsv"]
                   {:request (constantly {:ok true :status 200 :data event-list})})]
      (is (zero? code))
      (is (= ["/q/evts"] (mapv :path requests)))
      (is (= {"kind" "sim/run-finished"
              "kind-ns" "sim"
              "source" "sim"
              "ref" (str target)
              "run" (str run-id)
              "pinned" "false"
              "from" "2026-12-01T00:00:00Z"
              "to" "2026-12-31T00:00:00Z"
              "limit" "3"}
             (:query (first requests))))))
  (testing "TSV is six columns with pinned false encoded explicitly"
    (let [{:keys [code out]}
          (run-cli ["evt" "ls" "--format" "tsv"]
                   {:request (constantly {:ok true :status 200 :data event-list})})
          row (first (str/split-lines out))]
      (is (zero? code))
      (is (= (str "2026-12-24T00:00:00Z\tsim/run-finished\tsim\tfalse\t"
                  "run finished\t" event-id)
             row))
      (is (= 6 (count (str/split row #"\t" -1)))))
    (testing "a non-UUID ref resolves before the list query"
      (let [{:keys [code requests]}
            (run-cli ["evt" "ls" "--ref" "@aidlab"]
                     {:request (fn [request]
                                 (if (= "/q/resolve" (:path request))
                                   (resolution :resolved)
                                   {:ok true :status 200 :data event-list}))})]
        (is (zero? code))
        (is (= ["/q/resolve" "/q/evts"] (mapv :path requests)))
        (is (= (str target) (get-in requests [1 :query "ref"])))))
    (testing "preview and pretty output use the event formatters"
      (let [{:keys [code out]}
            (run-cli ["evt" "ls"]
                     {:request (constantly {:ok true :status 200 :data event-list})})]
        (is (zero? code))
        (is (str/includes? out "sim/run-finished"))
        (is (str/includes? out "run finished")))
      (let [{:keys [code out]}
            (run-cli ["evt" "ls" "--format" "edn"]
                     {:request (constantly {:ok true :status 200 :data event-list})})]
        (is (zero? code))
        (is (= event-list (edn/read-string out)))))
    (testing "invalid filters fail before HTTP"
      (doseq [args [["evt" "ls" "--pinned" "maybe"]
                    ["evt" "ls" "--from" "2026-12-24"]
                    ["evt" "ls" "--run" "not-a-uuid"]
                    ["evt" "ls" "--limit" "0"]]]
        (let [{:keys [code requests]} (run-cli args)]
          (is (= 2 code) (pr-str args))
          (is (empty? requests) (pr-str args)))))))

(deftest evt-show-pin-unpin-gc-and-spool-test
  (testing "show is a UUID-only detail GET and formats one event"
    (let [{:keys [code out requests]}
          (run-cli ["evt" "show" (str event-id)]
                   {:request (constantly {:ok true :status 200 :data event})})]
      (is (zero? code))
      (is (= [(str "/q/evts/" event-id)] (mapv :path requests)))
      (is (str/includes? out (str "Event: " event-id)))
      (is (str/includes? out "Kind: sim/run-finished"))
      (is (str/includes? out "Pinned: false")))
    (let [{:keys [code requests]} (run-cli ["evt" "show" "not-a-uuid"])]
      (is (= 2 code))
      (is (empty? requests)))
    (let [{:keys [code requests]} (run-cli ["evt" "show" (str event-id) "--format" "tsv"])]
      (is (= 2 code))
      (is (empty? requests))))
  (testing "pin and unpin post explicit booleans"
    (doseq [[subcommand pinned?] [["pin" true] ["unpin" false]]]
      (let [{:keys [code requests]}
            (run-cli ["evt" subcommand (str event-id) "--format" "edn"]
                     {:request (constantly {:ok true :status 200 :data event})})]
        (is (zero? code))
        (is (= ["/cmd/evt/pin"] (mapv :path requests)))
        (is (= {:evt/id event-id :pinned? pinned?} (:body (first requests)))))))
  (testing "gc defaults to dry-run and only apply/purge/as-of change the body"
    (let [{:keys [code out requests]}
          (run-cli ["evt" "gc"]
                   {:request (constantly {:ok true :status 200 :data gc-report})})]
      (is (zero? code))
      (is (= {:dry-run? true} (:body (first requests))))
      (is (str/starts-with? out "[DRY-RUN] scanned 5, keep 2"))
      (is (str/includes? out "protected-pin 1"))
      (is (str/includes? out "protected-ref 1"))
      (is (str/includes? out "archive-required 1")))
    (let [{:keys [code requests]}
          (run-cli ["evt" "gc" "--apply" "--purge-archived"
                    "--as-of" "2027-01-01T00:00:00Z" "--format" "edn"]
                   {:request (constantly {:ok true :status 200 :data gc-report})})]
      (is (zero? code))
      (is (= ["/sys/evt/gc"] (mapv :path requests)))
      (is (= {:dry-run? false
              :allow-purge-archived? true
              :as-of "2027-01-01T00:00:00Z"}
             (:body (first requests)))))
    (let [{:keys [code out]}
          (run-cli ["evt" "gc" "--apply" "--purge-archived"
                    "--as-of" "2027-01-01T00:00:00Z" "--format" "edn"]
                   {:request (constantly {:ok true :status 200 :data gc-report})})]
      (is (zero? code))
      (is (= gc-report (edn/read-string out)))))
  (testing "gc output format is pretty or edn and invalid options exit 2"
    (doseq [args [["evt" "gc" "--format" "tsv"]
                  ["evt" "gc" "--as-of" "2027-01-01"]
                  ["evt" "gc" "--bogus"]]]
      (let [{:keys [code requests]} (run-cli args)]
        (is (= 2 code) (pr-str args))
        (is (empty? requests) (pr-str args))))))
(testing "evt commands never fall back to the offline spool"
  (let [spool-path (str (System/getProperty "java.io.tmpdir")
                        "/qs-evt-spool-" (UUID/randomUUID) ".ednl")
        {:keys [code err]}
        (run-cli ["evt" "add" "--kind" "sim/run-finished" "--source" "sim"
                  "--summary" "run finished"]
                 {:env {"QS_SPOOL_FILE" spool-path}
                  :request (constantly {:ok false :kind :connection :error "down"})})]
    (is (= 1 code))
    (is (not= 3 code))
    (is (str/includes? err "could not reach"))
    (is (not (fs/exists? spool-path))))
  (let [spool-path (str (System/getProperty "java.io.tmpdir")
                        "/qs-evt-spool-" (UUID/randomUUID) ".ednl")
        {:keys [code]}
        (run-cli ["evt" "gc"]
                 {:env {"QS_SPOOL_FILE" spool-path}
                  :request (constantly {:ok false :kind :connection :error "down"})})]
    (is (= 1 code))
    (is (not (fs/exists? spool-path)))))

(deftest evt-format-helper-test
  (is (= 6 (count (str/split (first (str/split-lines
                                     (fmt/format-tsv event-list)))
                             #"\t" -1))))
  (is (str/includes? (fmt/format-pretty event) "Event: ")))
