(ns quicksilver.cli.ttt-test
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [quicksilver.cli.format :as fmt]
            [quicksilver.cli.main :as main]
            [quicksilver.cli.opts :as opts])
  (:import [java.io StringReader StringWriter]
           [java.time ZoneId]
           [java.util UUID]))

(def ^:private target #uuid "019c2000-0000-7000-8000-000000000001")
(def ^:private now #inst "2026-12-24T00:00:00Z")
(def ^:private due #inst "2027-03-24T00:00:00Z")

(def ^:private record
  {:ttt/target target
   :ttt/state :active
   :ttt/rule :rule/effort
   :ttt/entered-at now
   :ttt/touched-at now
   :ttt/due-at due})

(def ^:private item
  (assoc record
         :entity/id target
         :facts/display-sign "@aidlab"
         :tier :focus
         :rank 1
         :visible? true
         :flags #{:cooling}
         :idle-days 0
         :age-days 0
         :due-in-days 90.0))

(def ^:private horizon-data
  {:lens {:lens/id :lens/work :lens/desc "Keep work visible"}
   :as-of now
   :summary {:lens-id :lens/work :total 1 :visible 1 :focus-wip 1 :wip-max 3
             :wip-overflow? false :flagged-count 1}
   :items [item]})

(def ^:private queue-data
  {:as-of now :items [record] :count 1})

(def ^:private tick-data
  {:mode :dry-run
   :now now
   :checked 1
   :transitioned 1
   :extended 0
   :items [{:action :transition :from :snoozed :to :active :reason :until-reached
            :next-record (assoc record :ttt/state :active :ttt/due-at due)}]})

(defn- isolated-env [env]
  (merge {"QS_TZ" "Asia/Seoul"
          "QS_CONFIG" (str (System/getProperty "java.io.tmpdir")
                           "/qs-ttt-no-config-" (UUID/randomUUID) ".edn")}
         env))

(defn- run-cli
  ([args] (run-cli args {}))
  ([args {:keys [env request]}]
   (let [requests (atom [])
         request-fn (fn [request-map]
                      (swap! requests conj request-map)
                      (if request
                        (request request-map)
                        {:ok true :status 200 :data horizon-data :meta {:tx-id 1}}))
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
     {:code code
      :out (str out)
      :err (str err)
      :requests @requests})))

(defn- respond [paths]
  (fn [request]
    (let [path (:path request)
          response (get paths path)]
      (if (fn? response)
        (response request)
        (or response {:ok true :status 200 :data record :meta {:tx-id 1}})))))

(defn- resolution [status]
  {:ok true
   :status 200
   :data {:status status
          :anchor (when (= status :resolved)
                    {:anchor/id target})
          :matched-desig nil
          :redirect-chain (if (= status :resolved) [target] [])
          :via (when (= status :resolved) :active)}
   :meta {:tx-id 1}})

(deftest horizon-command-uses-strict-query-options-and-seven-column-tsv
  (let [{:keys [code out requests]}
        (run-cli ["horizon" "--lens" "review" "--all"
                  "--include-archived" "false"
                  "--as-of" "2027-01-08T00:00:00Z" "--format" "tsv"]
                 {:request (constantly {:ok true :status 200 :data horizon-data})})
        request (first requests)]
    (is (zero? code))
    (is (= 1 (count requests)))
    (is (= :get (:method request)))
    (is (= "/q/horizon" (:path request)))
    (is (= {"lens" "review"
            "include-hidden" "true"
            "include-archived" "false"
            "as-of" "2027-01-08T00:00:00Z"}
           (:query request)))
    (is (= 7 (count (str/split (first (str/split-lines out)) #"\t" -1))))
    (is (= "focus\t@aidlab\tactive\t0\t90.00\tcooling\t019c2000-0000-7000-8000-000000000001\n"
           out)))
  (testing "defaults and human-readable rendering"
    (let [{:keys [code out requests]}
          (run-cli ["horizon"] {:request (constantly {:ok true :status 200 :data horizon-data})})
          request (first requests)]
      (is (zero? code))
      (is (nil? (:query request)))
      (is (str/includes? out "Lens: work | visible 1/1 | focus WIP: 1/3 | flagged: 1"))
      (is (str/includes? out "As of: 2026-12-24T00:00:00Z"))
      (is (str/includes? out "[focus] @aidlab active idle 0d due 90d !cooling"))))
  (testing "invalid filters and timestamps stop before HTTP"
    (doseq [args [["horizon" "--lens" "unknown"]
                  ["horizon" "--include-archived" "maybe"]
                  ["horizon" "--include-archived" "0"]
                  ["horizon" "--as-of" "2027-01-08"]
                  ["horizon" "--as-of" "2027-01-08T00:00:00"]]]
      (let [{:keys [code requests]} (run-cli args)]
        (is (= 2 code) (str args))
        (is (empty? requests) (str args))))))

(deftest ttt-show-and-queue-read-without-changing-anchor-state
  (testing "UUID show is a single detail GET"
    (let [{:keys [code requests]}
          (run-cli ["ttt" "show" (str target) "--format" "edn"]
                   {:request (constantly {:ok true :status 200 :data record})})]
      (is (zero? code))
      (is (= ["/q/ttt/019c2000-0000-7000-8000-000000000001"]
             (mapv :path requests)))))
  (testing "non-UUID show resolves before the detail GET"
    (let [{:keys [code requests]}
          (run-cli ["ttt" "show" "@aidlab" "--format" "edn"]
                   {:request (respond {"/q/resolve" (resolution :resolved)
                                       "/q/ttt/019c2000-0000-7000-8000-000000000001"
                                       {:ok true :status 200 :data record}})})]
      (is (zero? code))
      (is (= ["/q/resolve" "/q/ttt/019c2000-0000-7000-8000-000000000001"]
             (mapv :path requests)))
      (is (= {"sign" "@aidlab"} (:query (first requests))))))
  (testing "lookup failure is fail-closed"
    (let [{:keys [code requests err]}
          (run-cli ["ttt" "show" "@missing"]
                   {:request (respond {"/q/resolve" (resolution :not-found)})})]
      (is (= 1 code))
      (is (= ["/q/resolve"] (mapv :path requests)))
      (is (str/includes? err "not found"))))
  (testing "queue passes RFC3339 and a positive limit"
    (let [{:keys [code requests out]}
          (run-cli ["ttt" "queue" "--as-of" "2027-01-11T00:00:00Z" "--limit" "2"]
                   {:request (constantly {:ok true :status 200 :data queue-data})})]
      (is (zero? code))
      (is (= {"as-of" "2027-01-11T00:00:00Z" "limit" "2"}
             (:query (first requests))))
      (is (str/includes? out "As of: 2026-12-24T00:00:00Z | due: 1")))
    (let [{:keys [code requests]} (run-cli ["ttt" "queue" "--limit" "0"])]
      (is (= 2 code))
      (is (empty? requests)))))

(deftest ttt-mutations-resolve-first-and-preserve-command-shape
  (testing "set normalizes effort and resolves its target"
    (let [{:keys [code requests]}
          (run-cli ["ttt" "set" "@aidlab" "--state" "active" "--rule" "effort"]
                   {:request (respond {"/q/resolve" (resolution :resolved)})})
          command (second requests)]
      (is (zero? code))
      (is (= "/cmd/ttt/set" (:path command)))
      (is (= :post (:method command)))
      (is (= {:ttt/target target :ttt/state :active :ttt/rule :rule/effort}
             (:body command)))))
  (testing "snooze expands a local date at midnight to a UTC instant"
    (let [{:keys [code requests]}
          (run-cli ["ttt" "snooze" "@aidlab" "--until" "2027-01-10"]
                   {:request (respond {"/q/resolve" (resolution :resolved)})})
          command (second requests)]
      (is (zero? code))
      (is (= "/cmd/ttt/transition" (:path command)))
      (is (= {:ttt/target target :to :snoozed :until "2027-01-09T15:00:00Z"}
             (:body command)))))
  (testing "snooze requires until, while explicit RFC3339 is preserved"
    (let [{:keys [code requests]} (run-cli ["ttt" "snooze" "@aidlab"])]
      (is (= 2 code))
      (is (empty? requests)))
    (let [timestamp "2027-01-10T03:04:05+09:00"
          {:keys [code requests]}
          (run-cli ["ttt" "snooze" (str target) "--until" timestamp]
                   {:request (constantly {:ok true :status 200 :data record})})]
      (is (zero? code))
      (is (= timestamp (get-in (first requests) [:body :until])))))
  (testing "move, seal, unseal and touch send only their contract fields"
    (let [{:keys [code requests]}
          (run-cli ["ttt" "move" (str target) "inbox" "--rule" "manual" "--unseal"]
                   {:request (constantly {:ok true :status 200 :data record})})]
      (is (zero? code))
      (is (= {:ttt/target target :to :inbox :rule :rule/manual :unseal? true}
             (:body (first requests)))))
    (let [{:keys [code requests]}
          (run-cli ["ttt" "seal" (str target)]
                   {:request (constantly {:ok true :status 200 :data record})})]
      (is (zero? code))
      (is (= {:ttt/target target :to :sealed} (:body (first requests)))))
    (let [{:keys [code requests]}
          (run-cli ["ttt" "unseal" (str target)]
                   {:request (constantly {:ok true :status 200 :data record})})]
      (is (zero? code))
      (is (= {:ttt/target target :to :active :unseal? true}
             (:body (first requests)))))
    (let [{:keys [code requests]}
          (run-cli ["ttt" "unseal" (str target) "--to" "inbox"]
                   {:request (constantly {:ok true :status 200 :data record})})]
      (is (zero? code))
      (is (= {:ttt/target target :to :inbox :unseal? true}
             (:body (first requests)))))
    (let [{:keys [code requests]}
          (run-cli ["ttt" "touch" (str target)]
                   {:request (constantly {:ok true :status 200 :data record})})]
      (is (zero? code))
      (is (= {:ttt/target target} (:body (first requests))))))
  (testing "unresolved non-UUID targets never reach a command endpoint"
    (let [{:keys [code requests]}
          (run-cli ["ttt" "set" "@missing" "--state" "active"]
                   {:request (respond {"/q/resolve" (resolution :not-found)})})]
      (is (= 1 code))
      (is (= ["/q/resolve"] (mapv :path requests))))
    (let [{:keys [code requests]}
          (run-cli ["ttt" "snooze" "@ambiguous" "--until" "2027-01-10"]
                   {:request (respond {"/q/resolve" (resolution :ambiguous)})})]
      (is (= 1 code))
      (is (= ["/q/resolve"] (mapv :path requests)))))
  (testing "mutating commands never spool a transport failure"
    (let [spool-path (str (System/getProperty "java.io.tmpdir")
                          "/qs-ttt-spool-" (UUID/randomUUID) ".ednl")
          {:keys [code err]}
          (run-cli ["ttt" "touch" (str target)]
                   {:env {"QS_SPOOL_FILE" spool-path}
                    :request (constantly {:ok false :kind :connection :error "down"})})]
      (is (= 1 code))
      (is (str/includes? err "could not reach"))
      (is (not (fs/exists? spool-path))))))

(deftest ttt-tick-defaults-to-dry-run-and-recompute-uses-post
  (let [{:keys [code requests out]}
        (run-cli ["ttt" "tick"]
                 {:request (constantly {:ok true :status 200 :data tick-data})})]
    (is (zero? code))
    (is (= "/sys/ttt/tick" (:path (first requests))))
    (is (= {:dry-run? true} (:body (first requests))))
    (is (str/starts-with? out "[DRY-RUN] checked 1, transitioned 1, extended 0")))
  (let [{:keys [code requests]}
        (run-cli ["ttt" "tick" "--apply" "--as-of" "2027-01-11T00:00:00Z" "--limit" "2"]
                 {:request (constantly {:ok true :status 200 :data tick-data})})]
    (is (zero? code))
    (is (= {:dry-run? false :as-of "2027-01-11T00:00:00Z" :limit 2}
           (:body (first requests)))))
  (let [{:keys [code requests]}
        (run-cli ["ttt" "recompute"]
                 {:request (constantly {:ok true :status 200 :data {:scanned 2 :updated 1}})})]
    (is (zero? code))
    (is (= "/sys/ttt/recompute" (:path (first requests))))
    (is (nil? (:body (first requests))))))

(deftest auth-errors-are-reported-and-rules-are-validated
  (let [{:keys [code err requests]}
        (run-cli ["ttt" "tick" "--apply"]
                 {:request (constantly {:ok false
                                        :kind :forbidden
                                        :status 403
                                        :error {:code :qs/unauthorized
                                                :message "Insufficient role"
                                                :details {:reason :insufficient-role
                                                          :required-role :admin
                                                          :current-role :read}}})})]
    (is (= 1 code))
    (is (= 1 (count requests)))
    (is (str/includes? err "HTTP 403"))
    (is (str/includes? err "current role read lacks required role admin")))
  (doseq [args [["ttt" "set" (str target) "--state" "active" "--rule" "other"]
                ["ttt" "move" (str target) "paused"]
                ["ttt" "unseal" (str target) "--to" "sealed"
                 "--format" "tsv"]]]
    (let [{:keys [code requests]} (run-cli args)]
      (is (= 2 code) (str args))
      (is (empty? requests) (str args)))))

(deftest option-parsers-expand-local-midnight-and-validate-utc-values
  (is (= "2027-01-09T15:00:00Z"
         (opts/parse-until "2027-01-10" (ZoneId/of "Asia/Seoul") nil)))
  (is (= "2027-01-10T00:00:00Z"
         (opts/parse-until "2027-01-10" (ZoneId/of "UTC") nil)))
  (is (= "2027-01-10T03:04:05+09:00"
         (opts/parse-until "2027-01-10T03:04:05+09:00" (ZoneId/of "UTC") nil)))
  (is (= :rule/effort (opts/parse-rule "effort" nil)))
  (is (= :rule/manual (opts/parse-rule "manual" nil)))
  (is (thrown? Exception (opts/parse-until "2027-02-30" (ZoneId/of "UTC") nil)))
  (is (str/includes?
       (fmt/format-tsv (assoc-in horizon-data [:items 0 :due-in-days] nil))
       "\t-\t"))
  (is (str/includes? (fmt/format-tsv
                      (assoc-in horizon-data [:items 0 :due-in-days]
                                89.99999219907407))
                     "\t90.00\tcooling\t"))
  (is (= 7 (count (str/split (first (str/split-lines
                                     (fmt/format-tsv horizon-data)))
                             #"\t" -1)))))
