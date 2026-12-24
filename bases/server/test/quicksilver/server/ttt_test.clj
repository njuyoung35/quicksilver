(ns quicksilver.server.ttt-test
  (:require [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [malli.instrument :as mi]
            [matcher-combinators.test :refer [match?]]
            [muuntaja.core :as muuntaja]
            [quicksilver.server.routes :as routes]
            [quicksilver.store.api :as store])
  (:import [java.nio.file Files]
           [java.nio.file.attribute FileAttribute]))

(use-fixtures :once
  (fn [run-tests]
    (let [options {:filters [(mi/-filter-ns 'quicksilver.server.routes)
                             (mi/-filter-ns 'quicksilver.store.api)
                             (mi/-filter-ns 'quicksilver.ttt.api)
                             (mi/-filter-ns 'quicksilver.horizon.api)]}]
      (try
        (mi/instrument! options)
        (run-tests)
        (finally
          (mi/unstrument! options))))))

(defn- with-store [f]
  (let [dir (Files/createTempDirectory "quicksilver-ttt-route-test" (into-array FileAttribute []))]
    (try
      (let [conn (store/open-conn dir)]
        (try
          (f conn (routes/handler conn))
          (finally
            (store/close-conn conn))))
      (finally
        (doseq [file (reverse (file-seq (io/file (str dir))))]
          (io/delete-file file true))))))

(def ^:private seeded-at #inst "2020-01-01T00:00:00Z")
(def ^:private due-first #inst "2020-01-05T00:00:00Z")
(def ^:private due-second #inst "2020-01-07T00:00:00Z")

(defn- seed-anchor! [conn sign]
  (let [result (store/create-anchor! conn {:desigs [{:desig/scheme :handle :desig/value sign}]}
                                     {:now seeded-at})]
    (is (:ok result))
    (get-in result [:data :anchor/id])))

(defn- seed-ttt! [conn target input]
  (let [result (store/set-ttt! conn target (merge {:rule :rule/effort} input) {:now seeded-at})]
    (is (:ok result))
    (:data result)))

(defn- call [app method uri request]
  (let [response (app (assoc request :request-method method :uri uri))]
    (update response :body #(muuntaja/decode "application/edn" %))))

(defn- horizon-data [app query]
  (let [response (call app :get "/q/horizon" {:query-string query})]
    (is (= 200 (:status response)) query)
    (get-in response [:body :data])))

(deftest horizon-projects-real-facts-test
  (with-store
    (fn [conn app]
      (let [active (seed-anchor! conn "@current")
            snoozed (seed-anchor! conn "@later")
            sealed (seed-anchor! conn "@pinned")
            archived (seed-anchor! conn "@past")
            as-of "as-of=2020-01-03T09:30:00%2B09:30"]
        (seed-ttt! conn active {:state :active})
        (seed-ttt! conn snoozed {:state :snoozed :until due-first})
        (seed-ttt! conn sealed {:state :sealed})
        (is (:ok (store/archive-anchor! conn archived {:now seeded-at})))
        (testing "defaults project work and count hidden and archived facts"
          (let [work (horizon-data app as-of)]
            (is (= #{:lens :as-of :summary :items} (set (keys work))))
            (is (= #{:lens/id :lens/desc} (set (keys (:lens work)))))
            (is (match? {:as-of #inst "2020-01-03T00:00:00Z"
                         :lens {:lens/id :lens/work :lens/desc string?}
                         :summary {:lens-id :lens/work :total 4 :visible 2 :focus-wip 1}
                         :items [{:entity/id active :tier :focus :facts/display-sign "@current"}
                                 {:entity/id snoozed :tier :horizon :facts/display-sign "@later"}]}
                        work))
            (is (= work (horizon-data app (str as-of "&include-hidden=false"))))
            (let [all-tiers (horizon-data app (str as-of "&include-hidden=true"))]
              (is (= (:summary work) (:summary all-tiers)))
              (is (= [active snoozed sealed archived] (mapv :entity/id (:items all-tiers)))))))
        (testing "include-archived false changes the collected facts, not just visibility"
          (let [all (horizon-data app (str as-of "&lens=all&include-archived=false"))]
            (is (= :lens/all (get-in all [:lens :lens/id])))
            (is (= 3 (get-in all [:summary :total])))
            (is (= [active snoozed sealed] (mapv :entity/id (:items all))))))
        (testing "review uses the same as-of for the store and projection"
          (let [review (horizon-data app (str as-of "&lens=review"))
                item (some #(when (= snoozed (:entity/id %)) %) (:items review))]
            (is (= :lens/review (get-in review [:lens :lens/id])))
            (is (match? {:tier :focus :due-in-days 2.0 :flags #{:expiring-soon}} item))))))))

(deftest due-queue-and-tick-test
  (with-store
    (fn [conn app]
      (let [first-id (seed-anchor! conn "@due-first")
            second-id (seed-anchor! conn "@due-second")
            first-record (seed-ttt! conn first-id {:state :snoozed :until due-first})
            second-record (seed-ttt! conn second-id {:state :snoozed :until due-second})
            as-of #inst "2020-01-07T00:00:00Z"
            queue (fn [query] (call app :get "/q/ttt/queue" {:query-string query}))
            tick (fn [input] (call app :post "/sys/ttt/tick" {:body-params input}))]
        (testing "queue is inclusive, ordered, and count follows the applied limit"
          (doseq [[query expected-at items]
                  [["as-of=2020-01-05T00:00:00Z" due-first [first-record]]
                   ["as-of=2020-01-07T00:00:00Z" as-of [first-record second-record]]
                   ["as-of=2020-01-07T00:00:00Z&limit=1" as-of [first-record]]]]
            (let [response (queue query)]
              (is (= 200 (:status response)))
              (is (= {:as-of expected-at :items items :count (count items)}
                     (get-in response [:body :data]))))))
        (let [before (store/tx-id conn)
              preview (tick {:as-of as-of :limit 1})
              expected {:now as-of :checked 1 :transitioned 1 :extended 0
                        :items [{:action :transition :from :snoozed :to :active :reason :until-reached
                                 :next-record {:ttt/target first-id :ttt/state :active}}]}]
          (is (= 200 (:status preview)))
          (is (match? (assoc expected :mode :dry-run) (get-in preview [:body :data])))
          (is (= before (store/tx-id conn)))
          (is (= first-record (store/get-ttt conn first-id)))
          (let [applied (tick {:dry-run? false :as-of "2020-01-06T19:00:00-05:00" :limit 1})]
            (is (= 200 (:status applied)))
            (is (match? (assoc expected :mode :apply) (get-in applied [:body :data])))
            (is (> (store/tx-id conn) before))
            (is (= :active (:ttt/state (store/get-ttt conn first-id))))
            (is (= second-record (store/get-ttt conn second-id)))))))))

(deftest recompute-retracts-obsolete-deadline-test
  (with-store
    (fn [conn app]
      (let [target (seed-anchor! conn "@obsolete-rule")
            rule :rule/obsolete
            seeded (store/set-ttt! conn target {:state :active :rule rule}
                                   {:now seeded-at :rules {rule {:active {:on-idle-days 1 :to :archived}}}})]
        (is (inst? (get-in seeded [:data :ttt/due-at])))
        (let [response (call app :post "/sys/ttt/recompute" {})]
          (is (= 200 (:status response)))
          (is (= {:scanned 1 :updated 1} (get-in response [:body :data])))
          (is (not (contains? (store/get-ttt conn target) :ttt/due-at))))))))

(deftest horizon-query-validation-and-boolean-false-test
  (with-store
    (fn [conn app]
      (let [visible (seed-anchor! conn "@visible")
            archived (seed-anchor! conn "@archived")]
        (is (:ok (store/archive-anchor! conn archived {:now seeded-at})))
        (doseq [query ["lens=unknown"
                       "lens=work&include-hidden=0"
                       "include-hidden=true&include-archived=maybe"
                       "as-of=2020-01-03"
                       "as-of=2020-01-03T00:00:00"]]
          (let [response (call app :get "/q/horizon" {:query-string query})]
            (is (= 400 (:status response)) query)
            (is (= :qs/invalid-input (get-in response [:body :error :code])))))
        (let [false-hidden (horizon-data app "include-hidden=false")
              true-hidden (horizon-data app "include-hidden=true")]
          (is (= 2 (get-in false-hidden [:summary :total])))
          (is (= [visible] (mapv :entity/id (:items false-hidden))))
          (is (= [visible archived] (mapv :entity/id (:items true-hidden)))))))))

(deftest ttt-detail-errors-and-tick-defaults-test
  (with-store
    (fn [conn app]
      (let [target (seed-anchor! conn "@detail")]
        (is (= 400 (:status (call app :get "/q/ttt/not-a-uuid" {}))))
        (is (= 404 (:status (call app :get (str "/q/ttt/" (random-uuid)) {}))))
        (let [tick (fn [request]
                     (call app :post "/sys/ttt/tick" request))]
          (is (= 200 (:status (tick {}))))
          (is (= :dry-run (get-in (tick {}) [:body :data :mode])))
          (is (= 200 (:status (tick {:body-params {:dry-run? false}}))))
          (is (= 400 (:status (tick {:body-params {:dry-run? "false"}}))))
          (is (= 400 (:status (tick {:body-params {:dry-run? true
                                                   :as-of "2020-01-03"}}))))
          (let [before (store/tx-id conn)
                invalid-set (call app :post "/cmd/ttt/set"
                                  {:body-params {:ttt/target target
                                                 :ttt/state :snoozed}})]
            (is (= 400 (:status invalid-set)))
            (is (= before (store/tx-id conn)))))))))
