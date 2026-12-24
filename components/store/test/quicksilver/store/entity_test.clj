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
(def ^:private fourth-time #inst "2026-12-25T03:00:00Z")
(def ^:private fifth-time #inst "2026-12-25T04:00:00Z")
(def ^:private before-first-time #inst "2026-12-23T23:00:00Z")
(def ^:private next-day-time #inst "2026-12-25T01:00:00Z")
(def ^:private anchor-a #uuid "019b0000-0000-7000-8000-000000000001")
(def ^:private anchor-b #uuid "019b0000-0000-7000-8000-000000000002")
(def ^:private anchor-c #uuid "019b0000-0000-7000-8000-000000000003")
(def ^:private missing-anchor #uuid "019b0000-0000-7000-8000-000000000004")
(def ^:private log-1 #uuid "019b0000-0000-7000-8000-000000000101")
(def ^:private log-2 #uuid "019b0000-0000-7000-8000-000000000102")
(def ^:private log-3 #uuid "019b0000-0000-7000-8000-000000000103")
(def ^:private log-4 #uuid "019b0000-0000-7000-8000-000000000104")

(defn- error-code [outcome]
  (get-in outcome [:error :code]))

(defn- append! [conn id at body]
  (let [result (store/append-log! conn {:log/id id :log/at at :log/body body} {:now at})]
    (is (:ok result) (pr-str result))
    result))

(defn- ref-log-ids [result]
  (mapv :log/id (:logs result)))

(defn- stored-mention-keys [conn id]
  (set (:log/mention-keys (d/pull (d/db conn) [:log/mention-keys] [:log/id id]))))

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

(deftest refs-backtrack-capture-first-mentions
  (with-db
    (fn [conn]
      (let [appended (append! conn log-1 first-time
                              "오늘 @AidLab에서 AL-0014와 Q42 점검. utf-8, user@test.com 및 https://ex.com/TX-99 제외.")]
        (is (every? #(not (contains? % :log/mention-keys))
                    (get-in appended [:data :entries])))
        (is (= #{"handle:aidlab" "code:AL-0014" "code:Q42"}
               (stored-mention-keys conn log-1)))
        (create! conn anchor-a [(name-input :handle "@aidlab")
                                (name-input :code "AL-0014")])
        (let [by-handle (store/find-refs-for-anchor conn {:sign "@aidlab"})
              by-code (store/find-refs-for-anchor conn {:sign "AL-0014"})
              by-id (store/find-refs-for-anchor conn {:id anchor-a})]
          (doseq [refs [by-handle by-code by-id]]
            (is (= [log-1] (ref-log-ids refs)))
            (is (= 1 (:count refs)))
            (is (every? #(not (contains? % :log/mention-keys)) (:logs refs))))
          (is (= :resolved (get-in by-handle [:resolution :status])))
          (is (= ["code:AL-0014" "handle:aidlab"] (:keys by-handle)))
          (is (= [] (:logs (store/find-refs-for-anchor conn {:sign "@aidlab" :day "2026-12-23"}))))
          (is (= [log-1] (ref-log-ids
                          (store/find-refs-for-anchor conn {:sign "@aidlab"
                                                            :day "2026-12-24"})))))))))

(deftest refs-follow-merged-absorbed-history
  (with-db
    (fn [conn]
      (create! conn anchor-a [(name-input :code "QS-1") (name-input :handle "@first")])
      (create! conn anchor-b [(name-input :code "QS-2") (name-input :handle "@second")])
      (create! conn anchor-c [(name-input :code "QS-3")])
      (append! conn log-1 second-time "@first와 QS-1")
      (append! conn log-2 next-day-time "@second와 QS-2")
      (is (:ok (store/merge-anchor! conn anchor-a anchor-b {:now fourth-time})))
      (is (:ok (store/merge-anchor! conn anchor-b anchor-c {:now fifth-time})))
      (let [refs (store/find-refs-for-anchor conn {:sign "QS-1"})
            limited (store/find-refs-for-anchor conn {:sign "QS-1" :limit 1})
            day-refs (store/find-refs-for-anchor conn {:sign "QS-1" :day "2026-12-25"})
            canonical-only (store/find-refs-for-anchor conn {:sign "QS-1"
                                                             :include-absorbed? false})]
        (is (= [log-1 log-2] (ref-log-ids refs)))
        (is (= :redirected (get-in refs [:resolution :status])))
        (is (= [anchor-a anchor-b anchor-c]
               (get-in refs [:resolution :redirect-chain])))
        (is (= ["code:QS-1" "code:QS-2" "code:QS-3" "handle:first" "handle:second"]
               (:keys refs)))
        (is (= [log-1] (ref-log-ids limited)))
        (is (= 1 (:count limited)))
        (is (= [log-2] (ref-log-ids day-refs)))
        (is (= [] (:logs canonical-only)))
        (is (= ["code:QS-3"] (:keys canonical-only)))))))

(deftest refs-filter-handle-mentions-by-owner-intervals
  (with-db
    (fn [conn]
      (create! conn anchor-a [(name-input :handle "@shared") (name-input :code "QS-A")])
      (create! conn anchor-b [(name-input :code "QS-B")])
      (append! conn log-1 before-first-time "@shared before creation")
      (append! conn log-2 second-time "@shared during A")
      (is (:ok (store/retire-desig! conn
                                    (:desig/id (stored-desig conn anchor-a "shared"))
                                    {:now third-time})))
      (append! conn log-3 third-time "@shared at retirement")
      (is (:ok (store/add-desig! conn (assoc (name-input :handle "@shared")
                                             :desig/target anchor-b)
                                 {:now fourth-time})))
      (append! conn log-4 fifth-time "@shared during B")
      (let [a-refs (store/find-refs-for-anchor conn {:id anchor-a})
            b-refs (store/find-refs-for-anchor conn {:sign "@shared"})
            code-refs (store/find-refs-for-anchor conn {:sign "QS-A"})
            facts (store/collect-entity-facts conn {:now fifth-time})]
        (is (= [log-1 log-2] (ref-log-ids a-refs)))
        (is (= [log-1 log-2] (ref-log-ids code-refs)))
        (is (= [log-4] (ref-log-ids b-refs)))
        (is (= :resolved (get-in a-refs [:resolution :status])))
        (is (= :resolved (get-in b-refs [:resolution :status])))
        (is (= [second-time fifth-time] (mapv :facts/last-mention-at facts)))
        (is (= [2 1] (mapv :facts/mention-count-30d facts)))
        (is (not-any? #(= log-3 %)
                      (concat (ref-log-ids a-refs) (ref-log-ids b-refs))))))))

(deftest resolve-sign-scheme-option-and-ref-resolution-errors
  (with-db
    (fn [conn]
      (create! conn anchor-a [(name-input :code "AL-0014")])
      (create! conn anchor-b [(name-input :label "AL-0014")])
      (is (= anchor-a (get-in (store/resolve-sign conn "AL-0014")
                              [:anchor :anchor/id])))
      (is (= anchor-b (get-in (store/resolve-sign conn "AL-0014" {:scheme :label})
                              [:anchor :anchor/id])))
      (is (= :not-found (:status (store/resolve-sign conn "AL-0014" {:scheme :nick}))))
      (is (= :qs/not-found (error-code (store/find-refs-for-anchor conn {:sign "@missing"}))))
      (is (= :qs/not-found (error-code (store/find-refs-for-anchor conn {:id missing-anchor}))))
      (create! conn anchor-c [(name-input :label "Shared")])
      (add! conn anchor-a :label "Shared")
      (let [ambiguous (store/find-refs-for-anchor conn {:sign "Shared"})
            candidates (get-in ambiguous [:error :details :candidates])]
        (is (= :qs/conflict (error-code ambiguous)))
        (is (= 2 (count candidates)))
        (is (every? #(contains? % :desig/id) candidates))
        (is (every? #(= "shared" (:desig/norm %)) candidates))))))

(deftest rebuild-mentions-diffs-only-changed-logs
  (with-db
    (fn [conn]
      (append! conn log-1 second-time "오늘 @aidlab AL-0014")
      (append! conn log-2 second-time "Q42")
      (append! conn log-3 second-time "평범한 문장")
      (append! conn log-4 second-time "QS-4 정상")
      (is (= #{"handle:aidlab" "code:AL-0014"} (stored-mention-keys conn log-1)))
      (is (= #{"code:Q42"} (stored-mention-keys conn log-2)))
      (is (= #{} (stored-mention-keys conn log-3)))
      (is (= #{"code:QS-4"} (stored-mention-keys conn log-4)))
      (d/transact! conn [[:db/retract [:log/id log-1] :log/mention-keys "handle:aidlab"]
                         [:db/retract [:log/id log-2] :log/mention-keys "code:Q42"]
                         [:db/add [:log/id log-3] :log/mention-keys "code:STALE"]])
      (is (= {:scanned 4 :updated 3} (store/rebuild-mentions! conn)))
      (is (= #{"handle:aidlab" "code:AL-0014"} (stored-mention-keys conn log-1)))
      (is (= #{"code:Q42"} (stored-mention-keys conn log-2)))
      (is (= #{} (stored-mention-keys conn log-3)))
      (is (= #{"code:QS-4"} (stored-mention-keys conn log-4)))
      (is (= {:scanned 4 :updated 0} (store/rebuild-mentions! conn)))
      (is (= {:scanned 4 :updated 0} (store/rebuild-mentions! (d/db conn)))))))

(deftest anchor-archive-unarchive-and-merge-synchronize-the-ttt-row
  (with-db
    (fn [conn]
      (create! conn anchor-a [(name-input :handle "@source")])
      (create! conn anchor-b [(name-input :handle "@target")])
      (let [snooze {:state :snoozed :rule :rule/effort :until next-day-time :props {:keep true}}
            stored-attrs (fn [id] (d/pull (d/db conn) [:ttt/state :ttt/due-at :ttt/until] [:anchor/id id]))
            raw-queue (fn [] (d/index-range (d/db conn) :ttt/due-at nil nil))]
        (is (:ok (store/set-ttt! conn anchor-a snooze {:now first-time})))
        (is (= {:ttt/state :snoozed :ttt/due-at next-day-time :ttt/until next-day-time}
               (stored-attrs anchor-a)))
        (is (= 1 (count (raw-queue))))
        (is (:ok (store/archive-anchor! conn anchor-a {:now second-time})))
        (is (= :archived (:anchor/status (store/get-anchor conn anchor-a))))
        (is (= {:ttt/state :archived} (stored-attrs anchor-a)))
        (is (empty? (raw-queue)))
        (is (= {:ttt/target anchor-a :ttt/state :archived :ttt/rule :rule/effort
                :ttt/entered-at second-time :ttt/touched-at second-time :ttt/props {:keep true}}
               (store/get-ttt conn anchor-a)))
        (is (= :resolved (:status (store/resolve-sign conn "@source"))))
        (is (:ok (store/unarchive-anchor! conn anchor-a {:now third-time})))
        (let [{:ttt/keys [state entered-at touched-at due-at]} (store/get-ttt conn anchor-a)]
          (is (= :active state (:anchor/status (store/get-anchor conn anchor-a))))
          (is (= third-time entered-at touched-at))
          (is (= #inst "2027-03-24T02:00:00Z" due-at))
          (is (= 1 (count (raw-queue)))))
        (is (:ok (store/set-ttt! conn anchor-a (assoc snooze :until fourth-time) {:now third-time})))
        (let [target-result (store/set-ttt! conn anchor-b (assoc snooze :until fifth-time) {:now second-time})]
          (is (:ok target-result))
          (is (= 2 (count (raw-queue))))
          (is (:ok (store/merge-anchor! conn anchor-a anchor-b {:now fourth-time})))
          (is (= :merged (:anchor/status (store/get-anchor conn anchor-a))))
          (is (= {:ttt/state :archived} (stored-attrs anchor-a)))
          (is (= (:data target-result) (store/get-ttt conn anchor-b)))
          (is (= [anchor-b] (mapv :ttt/target (store/query-ttt-queue conn))))
          (is (= 1 (count (raw-queue))))
          (let [before (store/tx-id conn)]
            (is (= :qs/conflict (error-code (store/set-ttt! conn anchor-a snooze))))
            (is (= :qs/conflict (error-code (store/transition-ttt! conn anchor-a {:to :active}))))
            (is (= :qs/conflict (error-code (store/touch-ttt! conn anchor-a))))
            (is (= before (store/tx-id conn)))))))))
