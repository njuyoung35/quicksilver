(ns quicksilver.store.entity-test
  (:require [clojure.test :refer [deftest is testing use-fixtures]]
            [datalevin.core :as d]
            [malli.instrument :as mi]
            [quicksilver.store.api :as store])
  (:import [java.nio.file FileVisitOption Files]
           [java.nio.file.attribute FileAttribute]
           [java.util.stream Stream]))

(use-fixtures :once
  (fn [run-tests]
    (let [options {:filters [(mi/-filter-ns 'quicksilver.store.api)
                             (mi/-filter-ns 'quicksilver.entity.api)]}]
      (try
        (mi/instrument! options)
        (run-tests)
        (finally (mi/unstrument! options))))))

(defn- with-db [f]
  (let [dir (Files/createTempDirectory "qs-entity-test-" (make-array FileAttribute 0))]
    (try
      (let [conn (store/open-conn dir)]
        (try (f conn) (finally (store/close-conn conn))))
      (finally
        (with-open [paths (Files/walk dir (make-array FileVisitOption 0))]
          (doseq [path (reverse (iterator-seq (Stream/.iterator paths)))]
            (Files/delete path)))))))

(def ^:private first-time #inst "2026-12-24T00:00:00Z")
(def ^:private second-time #inst "2026-12-24T01:00:00Z")
(def ^:private third-time #inst "2026-12-24T02:00:00Z")
(def ^:private anchor-a #uuid "019b0000-0000-7000-8000-000000000001")
(def ^:private anchor-b #uuid "019b0000-0000-7000-8000-000000000002")
(def ^:private anchor-c #uuid "019b0000-0000-7000-8000-000000000003")
(def ^:private missing-anchor #uuid "019b0000-0000-7000-8000-000000000004")

(defn- error-code [outcome]
  (get-in outcome [:error :code]))

(defn- name-input [scheme value]
  {:desig/scheme scheme :desig/value value})

(defn- create! [conn id desigs]
  (let [result (store/create-anchor! conn {:anchor/id id :desigs desigs} {:now first-time})]
    (is (:ok result) (pr-str result))
    (:data result)))

(defn- add! [conn target scheme value]
  (let [result (store/add-desig! conn (assoc (name-input scheme value) :desig/target target)
                                 {:now first-time})]
    (is (:ok result) (pr-str result))
    (:data result)))

(defn- stored-desig [conn target norm]
  (some #(when (= norm (:desig/norm %)) %) (:desigs (store/get-anchor-with-desigs conn target))))

(defn- index-key [conn id]
  (:desig/unique-key (d/pull (d/db conn) [:desig/unique-key] [:desig/id id])))

(deftest create-anchor-rolls-back-the-entire-initial-set
  (with-db
    (fn [conn]
      (create! conn anchor-a [(name-input :code "QS-1")])
      (doseq [[bad-entries expected] [[[(name-input :code "aidlab")] :qs/invalid-input]
                                      [[(name-input :code "qs-1")] :qs/conflict]
                                      [[(name-input :handle "@orphan")] :qs/conflict]
                                      [[(assoc (name-input :nick "elsewhere") :desig/target anchor-a)] :qs/invalid-input]]]
        (let [result (store/create-anchor! conn {:anchor/id anchor-b
                                                 :desigs (into [(name-input :handle "orphan")] bad-entries)})]
          (is (= expected (error-code result)))
          (is (nil? (store/get-anchor conn anchor-b)))
          (is (= [anchor-a] (mapv :anchor/id (store/list-anchors conn))))
          (is (= :not-found (:status (store/resolve-sign conn "@orphan"))))))
      (let [created (store/create-anchor! conn {:anchor/id anchor-b
                                                :anchor/tags #{}
                                                :desigs [(name-input :code "  ROBO-2027-a1  ")
                                                         (name-input :handle "@Orphan")]}
                                          {:now second-time})
            {saved :anchor :keys [desigs]} (store/get-anchor-with-desigs conn anchor-b)]
        (is (:ok created))
        (is (int? (get-in created [:meta :tx-id])))
        (is (= saved (:data created)))
        (is (= #{} (:anchor/tags saved)))
        (is (= 2 (count desigs)))
        (is (every? :desig/primary? desigs))
        (is (= "  ROBO-2027-a1  " (:desig/value (stored-desig conn anchor-b "ROBO-2027-A1"))))))))

(deftest scheme-uniqueness-and-index-lifetime
  (with-db
    (fn [conn]
      (create! conn anchor-a [])
      (create! conn anchor-b [])
      (let [code (add! conn anchor-a :code "QS-CORE")
            handle (add! conn anchor-a :handle "@Robot")
            uri (add! conn anchor-a :uri "HTTPS://EXAMPLE.COM/Path?Case=A")]
        (testing "the persistent guard rejects direct duplicates, not just API prechecks"
          (is (thrown? Exception
                       (d/transact! conn [{:db/id -1 :desig/unique-key "code:QS-CORE"}]))))
        (doseq [[desig retry reservation permanent?] [[code "qs-core" "code:QS-CORE" true]
                                                      [handle " robot " "handle:robot" false]
                                                      [uri "https://example.com/Path?Case=A" "uri:https://example.com/Path?Case=A" false]]]
          (let [{:desig/keys [id scheme]} desig
                input (assoc (name-input scheme retry) :desig/target anchor-b)]
            (is (= reservation (index-key conn id)))
            (is (= :qs/conflict (error-code (store/add-desig! conn input))))
            (is (= second-time (get-in (store/retire-desig! conn id {:now second-time}) [:data :desig/retired-at])))
            (is (= (when permanent? reservation) (index-key conn id)))
            (let [after (store/add-desig! conn input)]
              (if permanent?
                (is (= :qs/conflict (error-code after)))
                (do (is (:ok after))
                    (is (= reservation (index-key conn (get-in after [:data :desig/id]))))
                    (is (= anchor-b (get-in (store/resolve-sign conn retry) [:anchor :anchor/id]))))))))
        (testing "label and nick are nonunique, while scheme prefixes separate unique values"
          (doseq [scheme [:label :nick]
                  id [anchor-a anchor-b]]
            (is (nil? (index-key conn (:desig/id (add! conn id scheme " Shared   Name "))))))
          (is (= :ambiguous (:status (store/resolve-sign conn "shared name"))))
          (is (= "handle:qs-core" (index-key conn (:desig/id (add! conn anchor-b :handle "qs-core"))))))))))

(deftest primary-and-archive-transitions-preserve-active-designations
  (with-db
    (fn [conn]
      (create! conn anchor-a [(name-input :code "AL-0014")
                              (name-input :code "Q42")
                              (assoc (name-input :handle "@first") :desig/primary? false)
                              (name-input :handle "@second")
                              (name-input :nick "표기")])
      (create! conn anchor-b [])
      (let [code (stored-desig conn anchor-a "AL-0014")
            added (store/add-desig! conn {:desig/target anchor-a :desig/scheme :code
                                          :desig/value "P101" :desig/primary? true})]
        (is (:desig/primary? code))
        (is (false? (:desig/primary? (stored-desig conn anchor-a "Q42"))))
        (is (false? (:desig/primary? (stored-desig conn anchor-a "first"))))
        (is (false? (:desig/primary? (stored-desig conn anchor-a "second"))))
        (is (:desig/primary? (stored-desig conn anchor-a "표기")))
        (is (true? (get-in added [:data :desig/primary?])))
        (is (false? (:desig/primary? (stored-desig conn anchor-a "AL-0014"))))
        (is (true? (get-in (store/set-primary-desig! conn (:desig/id code)) [:data :desig/primary?])))
        (is (false? (:desig/primary? (stored-desig conn anchor-a "P101"))))
        (is (:ok (store/archive-anchor! conn anchor-a {:now second-time})))
        (is (= :archived (:anchor/status (store/get-anchor conn anchor-a))))
        (is (= :resolved (:status (store/resolve-sign conn "@first"))))
        (is (every? (comp nil? :desig/retired-at) (:desigs (store/get-anchor-with-desigs conn anchor-a))))
        (is (true? (:desig/primary? (stored-desig conn anchor-a "AL-0014"))))
        (is (= :qs/conflict (error-code (store/add-desig! conn {:desig/target anchor-b :desig/scheme :handle
                                                                :desig/value "@FIRST"}))))
        (is (= :qs/conflict (error-code (store/merge-anchor! conn anchor-a anchor-b))))
        (is (= :qs/conflict (error-code (store/merge-anchor! conn anchor-b anchor-a))))
        (is (= :active (get-in (store/unarchive-anchor! conn anchor-a) [:data :anchor/status])))
        (is (:ok (store/retire-desig! conn (:desig/id code))))
        (is (= :qs/conflict (error-code (store/set-primary-desig! conn (:desig/id code)))))))))

(deftest merges-preserve-ownership-and-redirect-across-hops
  (with-db
    (fn [conn]
      (create! conn anchor-a [(name-input :code "QS-1") (name-input :handle "@first")])
      (create! conn anchor-b [(name-input :code "QS-2") (name-input :uri "https://example.org/A")])
      (let [target {:anchor/id anchor-c :anchor/tags #{:target} :anchor/props {:kept "yes"}
                    :desigs [(name-input :code "QS-3")]}
            canonical (:data (store/create-anchor! conn target {:now first-time}))
            already-retired (add! conn anchor-a :nick "Old title")]
        (is (:ok (store/retire-desig! conn (:desig/id already-retired) {:now first-time})))
        (is (:ok (store/merge-anchor! conn anchor-a anchor-b {:now second-time})))
        (is (:ok (store/merge-anchor! conn anchor-b anchor-c {:now third-time})))
        (is (= canonical (store/get-anchor conn anchor-c)))
        (is (= :merged (:anchor/status (store/get-anchor conn anchor-a))))
        (is (= anchor-b (:anchor/merged-into (store/get-anchor conn anchor-a))))
        (doseq [[source target] [[anchor-a anchor-a] [anchor-a anchor-c] [anchor-c anchor-a]]]
          (is (= :qs/conflict (error-code (store/merge-anchor! conn source target)))))
        (is (= :qs/not-found (error-code (store/merge-anchor! conn anchor-c missing-anchor))))
        (is (= :qs/conflict (error-code (store/archive-anchor! conn anchor-a))))
        (is (= :qs/conflict (error-code (store/unarchive-anchor! conn anchor-b))))
        (is (= :qs/conflict (error-code (store/add-desig! conn (assoc (name-input :nick "Rejected") :desig/target anchor-a)))))
        (let [{:keys [desigs absorbed-desigs]} (store/get-anchor-with-desigs conn anchor-c)
              code-a (stored-desig conn anchor-a "QS-1")
              handle-a (stored-desig conn anchor-a "first")
              uri-b (stored-desig conn anchor-b "https://example.org/A")
              direct (store/resolve-sign conn (str anchor-a))
              via-code (store/resolve-sign conn "QS-1")]
          (is (= ["QS-3"] (mapv :desig/norm desigs)))
          (is (= 5 (count absorbed-desigs)))
          (is (every? (comp false? :desig/primary?) absorbed-desigs))
          (is (= {anchor-a 3 anchor-b 2} (frequencies (map :desig/target absorbed-desigs))))
          (is (= first-time (:desig/retired-at (stored-desig conn anchor-a "old title"))))
          (is (= second-time (:desig/retired-at code-a) (:desig/retired-at handle-a)))
          (is (= third-time (:desig/retired-at uri-b)))
          (is (= "code:QS-1" (index-key conn (:desig/id code-a))))
          (is (nil? (index-key conn (:desig/id handle-a))))
          (is (nil? (index-key conn (:desig/id uri-b))))
          (is (= [:redirected :redirected] (mapv :status [direct via-code])))
          (is (= [:merged-anchor :retired-desig] (mapv :via [direct via-code])))
          (is (= [anchor-a anchor-b anchor-c] (:redirect-chain direct) (:redirect-chain via-code)))
          (is (= canonical (:anchor direct) (:anchor via-code)))
          (is (= code-a (:matched-desig via-code)))
          (is (:desig/primary? (first desigs))))))))

(deftest persisted-corrupt-merge-chain-fails-closed
  (with-db
    (fn [conn]
      (create! conn anchor-a [])
      (create! conn anchor-b [])
      ;; Bypass the public restrictions to model old or damaged database state.
      (d/transact! conn [{:anchor/id anchor-a :anchor/status :merged :anchor/merged-into anchor-b}
                         {:anchor/id anchor-b :anchor/status :merged :anchor/merged-into anchor-a}])
      (is (= :qs/internal (error-code (store/resolve-sign conn anchor-a)))))))
