(ns quicksilver.server.evt-test
  (:require [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [malli.instrument :as mi]
            [muuntaja.core :as muuntaja]
            [quicksilver.server.routes :as routes]
            [quicksilver.store.api :as store])
  (:import [java.nio.file Files]
           [java.nio.file.attribute FileAttribute]))

(use-fixtures :once
  (fn [run-tests]
    (let [options {:filters [(mi/-filter-ns 'quicksilver.server.routes)
                             (mi/-filter-ns 'quicksilver.server.routes-evt)
                             (mi/-filter-ns 'quicksilver.store.api)
                             (mi/-filter-ns 'quicksilver.evt.api)]}]
      (try
        (mi/instrument! options)
        (run-tests)
        (finally
          (mi/unstrument! options))))))

(defn- with-store [f]
  (let [dir (Files/createTempDirectory "quicksilver-evt-route-test"
                                       (into-array FileAttribute []))]
    (try
      (let [conn (store/open-conn dir)]
        (try
          (f conn (routes/handler conn))
          (finally (store/close-conn conn))))
      (finally
        (doseq [file (reverse (file-seq (io/file (str dir))))]
          (io/delete-file file true))))))

(def ^:private seeded-at #inst "2026-12-24T00:00:00Z")
(def ^:private old-at #inst "2020-01-01T00:00:00Z")
(def ^:private anchor #uuid "019c3000-0000-7000-8000-000000000010")
(def ^:private first-id #uuid "019c3000-0000-7000-8000-000000000001")
(def ^:private second-id #uuid "019c3000-0000-7000-8000-000000000002")
(def ^:private third-id #uuid "019c3000-0000-7000-8000-000000000003")
(def ^:private fourth-id #uuid "019c3000-0000-7000-8000-000000000004")
(def ^:private old-id #uuid "019c3000-0000-7000-8000-000000000005")
(def ^:private ops-id #uuid "019c3000-0000-7000-8000-000000000006")

(defn- event-input [id kind at & [fields]]
  (merge {:evt/id id
          :evt/kind kind
          :evt/at at
          :evt/source "tests"
          :evt/summary (str "event " (name kind))}
         fields))

(defn- seed! [conn id kind at & [fields]]
  (let [result (store/append-evt! conn (event-input id kind at fields) {:now seeded-at})]
    (is (:ok result) (pr-str result))
    (:data result)))

(defn- call [app method uri request]
  (let [response (app (assoc request :request-method method :uri uri))]
    (update response :body #(muuntaja/decode "application/edn" %))))

(defn- post [app uri input]
  (call app :post uri {:body-params input}))

(defn- list-data [app query]
  (let [response (call app :get "/q/evts" {:query-string query})]
    (is (= 200 (:status response)) query)
    (get-in response [:body :data])))

(deftest evt-read-filters-detail-and-strict-boolean-test
  (with-store
    (fn [conn app]
      (seed! conn first-id :sim/run-finished #inst "2026-12-20T00:00:00Z"
             {:evt/refs #{anchor} :evt/run anchor :evt/pinned? true})
      (seed! conn second-id :diag/sil-crash #inst "2026-12-21T00:00:00Z")
      (seed! conn third-id :diag/other #inst "2026-12-22T00:00:00Z")
      (testing "list returns events and count with ANDed filters"
        (let [all (list-data app "")]
          (is (= #{:events :count} (set (keys all))))
          (is (= 3 (:count all)))
          (is (= [first-id second-id third-id] (mapv :evt/id (:events all)))))
        (is (= [second-id third-id] (mapv :evt/id (:events (list-data app "kind-ns=diag")))))
        (is (= [second-id] (mapv :evt/id (:events (list-data app "kind=diag/sil-crash")))))
        (is (= [first-id] (mapv :evt/id (:events (list-data app (str "ref=" anchor))))))
        (is (= [first-id] (mapv :evt/id (:events (list-data app "pinned=true")))))
        (is (= [second-id third-id] (mapv :evt/id (:events (list-data app "pinned=false")))))
        (is (= [second-id] (mapv :evt/id (:events
                                          (list-data app "from=2026-12-21T00:00:00Z&to=2026-12-21T00:00:00Z")))))
        (is (= 2 (count (:events (list-data app "limit=2"))))))
      (testing "invalid query values are 400, not truthy coercion"
        (doseq [query ["pinned=maybe" "pinned=0" "ref=not-a-uuid"
                       "from=2026-12-21" "limit=0" "kind=no-namespace"]]
          (let [response (call app :get "/q/evts" {:query-string query})]
            (is (= 400 (:status response)) query)
            (is (= :qs/invalid-input (get-in response [:body :error :code])) query))))
      (testing "detail returns one event and distinguishes invalid from missing"
        (is (= 200 (:status (call app :get (str "/q/evts/" first-id) {}))))
        (is (= first-id (get-in (call app :get (str "/q/evts/" first-id) {})
                                [:body :data :evt/id])))
        (is (= 400 (:status (call app :get "/q/evts/not-a-uuid" {}))))
        (is (= 404 (:status (call app :get (str "/q/evts/" (random-uuid)) {}))))))))

(deftest evt-append-batch-pin-status-conventions-test
  (with-store
    (fn [_conn app]
      (let [single (post app "/cmd/evt"
                         (event-input fourth-id :sim/single seeded-at))
            duplicate (post app "/cmd/evt"
                            (event-input fourth-id :sim/single seeded-at))
            batch (post app "/cmd/evts"
                        [(event-input first-id :diag/batch-a seeded-at)
                         (event-input second-id :diag/batch-b seeded-at)])
            batch-duplicate (post app "/cmd/evts"
                                  [(event-input first-id :diag/batch-a seeded-at)])]
        (testing "single and batch appends mirror POST /cmd/log and /cmd/logs"
          (is (= 201 (:status single)))
          (is (= 1 (get-in single [:body :data :inserted])))
          (is (= 200 (:status duplicate)))
          (is (= 1 (get-in duplicate [:body :data :skipped])))
          (is (= 201 (:status batch)))
          (is (= 2 (get-in batch [:body :data :inserted])))
          (is (= 200 (:status batch-duplicate)))
          (is (= 1 (get-in batch-duplicate [:body :data :skipped]))))
        (testing "pin changes one event and missing or invalid input is rejected"
          (let [pinned (post app "/cmd/evt/pin" {:evt/id fourth-id :pinned? true})]
            (is (= 200 (:status pinned)))
            (is (true? (get-in pinned [:body :data :evt/pinned?]))))
          (is (= 1 (count (:events (list-data app "pinned=true")))))
          (is (= 404 (:status (post app "/cmd/evt/pin"
                                    {:evt/id (random-uuid) :pinned? true}))))
          (is (= 400 (:status (post app "/cmd/evt/pin"
                                    {:evt/id fourth-id :pinned? "true"}))))
          (is (= 400 (:status (post app "/cmd/evt"
                                    {:evt/kind "no-namespace" :evt/source "s" :evt/summary "x"})))))
        (testing "pin false is encoded as an explicit false result"
          (let [unpinned (post app "/cmd/evt/pin" {:evt/id fourth-id :pinned? false})]
            (is (= 200 (:status unpinned)))
            (is (false? (get-in unpinned [:body :data :evt/pinned?]))))
          (is (empty? (:events (list-data app "pinned=true")))))))))

(deftest evt-gc-endpoint-is-fail-safe-test
  (with-store
    (fn [conn app]
      (seed! conn old-id :diag/expired old-at)
      (seed! conn ops-id :ops/audit old-at)
      (seed! conn first-id :sim/forever seeded-at)
      (testing "omitting the body means dry-run and no archived purge"
        (let [preview (call app :post "/sys/evt/gc" {})]
          (is (= 200 (:status preview)))
          (is (= :dry-run (get-in preview [:body :data :mode])))
          (is (zero? (get-in preview [:body :data :deleted])))
          (is (= [old-id] (get-in preview [:body :data :delete-ids])))
          (is (= 1 (get-in preview [:body :data :archive-required])))
          (is (some? (store/get-evt conn old-id)))
          (is (some? (store/get-evt conn ops-id)))))
      (testing "an explicit apply without purge deletes nonexpired and :none only"
        (let [applied (post app "/sys/evt/gc" {:dry-run? false})]
          (is (= 200 (:status applied)))
          (is (= :apply (get-in applied [:body :data :mode])))
          (is (= 1 (get-in applied [:body :data :deleted])))
          (is (nil? (store/get-evt conn old-id)))
          (is (some? (store/get-evt conn ops-id))))
        (let [purged (post app "/sys/evt/gc" {:dry-run? false
                                              :allow-purge-archived? true})]
          (is (= 1 (get-in purged [:body :data :deleted])))
          (is (nil? (store/get-evt conn ops-id)))
          (is (some? (store/get-evt conn first-id)))))
      (testing "explicit as-of controls the plan and false is not truthy"
        (is (= 200 (:status (post app "/sys/evt/gc"
                                  {:as-of "2026-12-24T00:00:00Z"}))))
        (is (= 400 (:status (post app "/sys/evt/gc"
                                  {:dry-run? "false"}))))
        (is (= 400 (:status (post app "/sys/evt/gc" []))))))))
