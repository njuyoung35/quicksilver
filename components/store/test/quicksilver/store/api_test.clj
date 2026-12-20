(ns quicksilver.store.api-test
  (:require [clojure.datafy :as datafy]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [malli.core :as m]
            [malli.instrument :as mi]
            [matcher-combinators.test :refer [match?]]
            [quicksilver.log.api :as log]
            [quicksilver.store.api :as store])
  (:import [java.nio.file Files]
           [java.nio.file.attribute FileAttribute]))

(use-fixtures :once
  (fn [run-tests]
    (let [options {:filters [(mi/-filter-ns 'quicksilver.store.api)]}]
      (try
        (mi/instrument! options)
        (run-tests)
        (finally
          (mi/unstrument! options))))))

(def ^:private entry-valid? (m/validator log/log-entry))

(def ^:private uuid-1 #uuid "0193b6f0-0000-7000-8000-000000000001")
(def ^:private uuid-2 #uuid "0193b6f0-0000-7000-8000-000000000002")
(def ^:private uuid-3 #uuid "0193b6f0-0000-7000-8000-000000000003")
(def ^:private uuid-4 #uuid "0193b6f0-0000-7000-8000-000000000004")
(def ^:private uuid-5 #uuid "0193b6f0-0000-7000-8000-000000000005")

(def ^:private nav-key 'clojure.core.protocols/nav)

(defn- temp-dir []
  (Files/createTempDirectory "quicksilver-store-test" (into-array FileAttribute [])))

(defn- delete-tree! [dir]
  (doseq [file (reverse (file-seq (io/file (str dir))))]
    (io/delete-file file true)))

(defn- with-db [f]
  (let [dir (temp-dir)
        conn (store/open-conn (str dir))]
    (try
      (f conn dir)
      (finally
        (store/close-conn conn)
        (delete-tree! dir)))))

(defn- ids [entries]
  (mapv :log/id entries))

(defn- append-ok! [conn entry now]
  (let [result (store/append-log! conn entry {:now now})]
    (is (match? {:ok true :data {:inserted 1 :skipped 0}} result))
    (:data result)))

(deftest day-view-uses-recorded-zone-and-surfaces-retroactive-records
  (with-db
    (fn [conn _]
      (let [a {:log/id uuid-1
               :log/at #inst "2026-12-19T01:15:00Z"
               :log/tz "Asia/Seoul"
               :log/body "서울 아침 기록"
               :log/tags #{:journal :morning}
               :log/props {:mood "good" :rating 5}}
            b {:log/id uuid-2
               :log/at #inst "2026-12-19T05:00:00Z"
               :log/kind :checkpoint
               :log/body "점심 체크포인트"}
            c {:log/id uuid-3
               :log/at #inst "2026-12-19T21:00:00Z"
               :log/tz "Europe/Berlin"
               :log/body "베를린 저녁"}
            d {:log/id uuid-4
               :log/at #inst "2024-05-01T07:05:00Z"
               :log/body "소급 기록"}
            e {:log/id uuid-5
               :log/at #inst "2024-06-01T10:00:00Z"
               :log/body "자정 경계 소급"}]
        (append-ok! conn a #inst "2026-12-19T01:15:00Z")
        (append-ok! conn b #inst "2026-12-19T05:00:00Z")
        (append-ok! conn c #inst "2026-12-19T21:00:00Z")
        (append-ok! conn d #inst "2026-12-19T12:00:00Z")
        (append-ok! conn e #inst "2026-12-19T21:00:00Z")
        (testing "Seoul body default view"
          (let [view (store/get-day-view conn "2026-12-19" {:include-retroactive? true})
                stored (concat (:entries view) (:checkpoints view))]
            (is (= "Asia/Seoul" (:zone-id view)))
            (is (= [uuid-1 uuid-3] (ids (:entries view))))
            (is (= [uuid-2] (ids (:checkpoints view))))
            (is (= [uuid-4] (ids (:retroactive-recorded view))))
            (is (every? entry-valid? stored))
            (is (= #{:journal :morning} (:log/tags (first (:entries view)))))
            (is (= "서울 아침 기록" (:log/body (first (:entries view)))))
            (is (match? {:log/tz "Europe/Berlin" :log/body "베를린 저녁"}
                        (second (:entries view))))))
        (testing "recorded day differs by body time zone"
          (let [berlin (store/get-day-view conn "2026-12-19"
                                           {:zone-id "Europe/Berlin" :include-retroactive? true})
                seoul-next (store/get-day-view conn "2026-12-20" {:include-retroactive? true})]
            (is (= [uuid-4 uuid-5] (ids (:retroactive-recorded berlin))))
            (is (= [] (ids (:entries seoul-next))))
            (is (= [uuid-5 uuid-3] (ids (:retroactive-recorded seoul-next))))))
        (testing "retroactive list is empty unless requested"
          (is (= [] (:retroactive-recorded (store/get-day-view conn "2026-12-19")))))))))

(deftest append-skips-existing-and-duplicate-ids-in-a-batch
  (with-db
    (fn [conn _]
      (let [at #inst "2026-12-19T00:30:00Z"
            first-now #inst "2026-12-19T01:00:00Z"
            second-now #inst "2026-12-20T01:00:00Z"
            original {:log/id uuid-1 :log/at at :log/body "원본" :log/tz "Asia/Seoul"}]
        (is (match? {:ok true :data {:inserted 1 :skipped 0}} (store/append-log! conn original {:now first-now})))
        (is (match? {:ok true :data {:inserted 0 :skipped 1 :entries []}}
                    (store/append-log! conn (assoc original :log/body "변경 시도") {:now second-now})))
        (let [stored (store/query-logs conn)]
          (is (= 1 (count stored)))
          (is (= "원본" (:log/body (first stored))))
          (is (= first-now (:log/sys-at (first stored)))))
        (is (match? {:ok true :data {:inserted 1 :skipped 1}}
                    (store/append-logs! conn
                                        [{:log/id uuid-2 :log/at at :log/body "첫 번째" :log/tz "Asia/Seoul"}
                                         {:log/id uuid-2 :log/at at :log/body "두 번째" :log/tz "Asia/Seoul"}]
                                        {:now second-now})))
        (is (match? {:ok true :data {:inserted 1 :skipped 1}}
                    (store/append-logs! conn
                                        [{:log/id uuid-1 :log/at at :log/body "또 변경" :log/tz "Asia/Seoul"}
                                         {:log/id uuid-3 :log/at at :log/body "새 기록" :log/tz "Asia/Seoul"}]
                                        {:now second-now})))
        (let [stored (store/query-logs conn)]
          (is (= 3 (count stored)))
          (is (= "첫 번째" (:log/body (first (filter #(= uuid-2 (:log/id %)) stored)))))
          (is (= "원본" (:log/body (first (filter #(= uuid-1 (:log/id %)) stored)))))
          (is (= "새 기록" (:log/body (first (filter #(= uuid-3 (:log/id %)) stored))))))
        (is (match? {:logs 3 :days 0} (store/stats conn)))))))

(deftest day-focus-upsert-and-retract-keep-log-ledger-untouched
  (with-db
    (fn [conn _]
      (let [t1 #inst "2026-12-19T03:00:00Z"
            t2 #inst "2026-12-19T04:00:00Z"
            t3 #inst "2026-12-19T05:00:00Z"
            created (store/set-day-focus! conn {:day/key "2026-12-19"
                                                :day/focus "집중"
                                                :day/tz "Asia/Seoul"
                                                :now t1})]
        (is (match? {:ok true
                     :data {:day/key "2026-12-19" :day/focus "집중"
                            :day/tz "Asia/Seoul" :day/updated-at t1}}
                    created))
        (is (match? {:logs 0 :days 1} (store/stats conn)))
        (is (match? {:ok true
                     :data {:day/key "2026-12-19" :day/focus "수정"
                            :day/tz "Asia/Seoul" :day/updated-at t2}}
                    (store/set-day-focus! conn {:day/key "2026-12-19" :day/focus "수정" :now t2})))
        (is (= 1 (:days (store/stats conn))))
        (is (match? {:focus "수정"
                     :day-entity {:day/key "2026-12-19" :day/focus "수정"
                                  :day/tz "Asia/Seoul" :day/updated-at t2}}
                    (store/get-day-view conn "2026-12-19")))
        (let [retracted (store/set-day-focus! conn {:day/key "2026-12-19" :day/focus "   " :now t3})]
          (is (match? {:ok true
                       :data {:day/key "2026-12-19"
                              :day/tz "Asia/Seoul" :day/updated-at t3}}
                      retracted))
          (is (nil? (:day/focus (:data retracted)))))
        (let [view (store/get-day-view conn "2026-12-19")]
          (is (nil? (:focus view)))
          (is (not (contains? (:day-entity view) :day/focus))))
        (is (zero? (:logs (store/stats conn))))
        (is (= 1 (:days (store/stats conn))))
        (testing "nil also retracts focus"
          (store/set-day-focus! conn {:day/key "2026-12-19" :day/focus "다시 집중" :now t1})
          (is (match? {:ok true :data {:day/key "2026-12-19"}}
                      (store/set-day-focus! conn {:day/key "2026-12-19" :day/focus nil :now t2})))
          (is (nil? (:focus (store/get-day-view conn "2026-12-19")))))
        (testing "invalid day input is rejected"
          (is (match? {:ok false :error {:code :qs/invalid-input}}
                      (store/set-day-focus! conn {:day/key "not-a-day" :day/focus "x" :now t1})))
          (is (match? {:ok false :error {:code :qs/invalid-input}}
                      (store/set-day-focus! conn {:day/key "2026-12-19" :day/focus "x"
                                                  :day/tz "Invalid/Zone" :now t1}))))))))

(deftest query-logs-supports-axes-tags-text-props-and-limits
  (with-db
    (fn [conn _]
      (let [q1 {:log/id uuid-1
                :log/at #inst "2026-12-19T01:00:00Z"
                :log/tz "Asia/Seoul"
                :log/body "한글 검색 apple"
                :log/tags #{:work :important}
                :log/props {:project "qs" :priority 1}}
            q2 {:log/id uuid-2
                :log/at #inst "2026-12-21T01:00:00Z"
                :log/tz "Asia/Seoul"
                :log/body "apple pie recipe"
                :log/tags #{:personal :important}
                :log/props {:project "other" :priority 2}}
            q3 {:log/id uuid-3
                :log/at #inst "2026-12-22T01:00:00Z"
                :log/tz "Asia/Seoul"
                :log/body "한글 두 번째 기록"
                :log/tags #{:work}
                :log/props {:priority 3}}
            q4 {:log/id uuid-4
                :log/at #inst "2026-12-18T01:00:00Z"
                :log/tz "Asia/Seoul"
                :log/body "영문 only note"
                :log/tags #{:work :important :extra}
                :log/props {:project "qs" :priority 4}}]
        (append-ok! conn q1 #inst "2026-12-20T01:00:00Z")
        (append-ok! conn q2 #inst "2026-12-19T02:00:00Z")
        (append-ok! conn q3 #inst "2026-12-19T03:00:00Z")
        (append-ok! conn q4 #inst "2026-12-20T03:00:00Z")
        (testing "valid axis is the default and sorts by event time"
          (is (= [uuid-4 uuid-1 uuid-2 uuid-3] (ids (store/query-logs conn))))
          (is (= [uuid-4 uuid-1 uuid-2 uuid-3] (ids (store/query-logs conn {:axis :valid})))))
        (testing "recorded axis sorts by ingestion time"
          (is (= [uuid-2 uuid-3 uuid-1 uuid-4] (ids (store/query-logs conn {:axis :recorded})))))
        (testing "range filters"
          (is (= [uuid-1 uuid-2]
                 (ids (store/query-logs conn {:from #inst "2026-12-19T00:00:00Z"
                                              :to #inst "2026-12-21T01:00:00Z"}))))
          (is (= [uuid-2 uuid-3]
                 (ids (store/query-logs conn {:axis :recorded
                                              :from #inst "2026-12-19T00:00:00Z"
                                              :to #inst "2026-12-19T23:59:59Z"})))))
        (testing "tags require every specified tag"
          (is (= [uuid-4 uuid-1] (ids (store/query-logs conn {:tags #{:work :important}})))))
        (testing "full text search supports Korean and English words"
          (is (= [uuid-1 uuid-3] (ids (store/query-logs conn {:text "한글"}))))
          (is (= [uuid-1 uuid-2] (ids (store/query-logs conn {:text "apple"})))))
        (testing "map and predicate property filters"
          (is (= [uuid-4 uuid-1] (ids (store/query-logs conn {:prop-filter {:project "qs"}}))))
          (is (= [uuid-4 uuid-2 uuid-3]
                 (ids (store/query-logs conn {:prop-filter (fn [props] (> (:priority props 0) 1))})))))
        (testing "limit applies after sorting and filters compose"
          (is (= [uuid-4 uuid-1] (ids (store/query-logs conn {:limit 2}))))
          (is (= [uuid-1] (ids (store/query-logs conn {:tags #{:work}
                                                       :text "apple"
                                                       :prop-filter {:project "qs"}
                                                       :limit 5})))))
        (is (match? {:project {:count 3 :types {:string 3}}
                     :priority {:count 4 :types {:integer 4}}}
                    (store/inspect-props conn)))))))

(deftest datafy-nav-supports-domain-drilldowns
  (with-db
    (fn [conn _]
      (let [a {:log/id uuid-1
               :log/at #inst "2026-12-19T01:15:00Z"
               :log/tz "Asia/Seoul"
               :log/body "서울 아침 기록"
               :log/tags #{:journal :work}
               :log/props {:project "qs" :priority 1}}
            b {:log/id uuid-2
               :log/at #inst "2026-12-19T05:00:00Z"
               :log/tz "Asia/Seoul"
               :log/body "서울 점심 기록"
               :log/tags #{:work}
               :log/props {:project "other"}}
            c {:log/id uuid-3
               :log/at #inst "2026-12-20T01:00:00Z"
               :log/tz "Asia/Seoul"
               :log/body "다음 날 기록"
               :log/tags #{:journal}
               :log/props {:project "qs" :priority 2}}
            d {:log/id uuid-4
               :log/at #inst "2026-12-19T07:00:00Z"
               :log/tz "Asia/Seoul"
               :log/kind :checkpoint
               :log/body "점심 체크포인트"
               :log/tags #{:work}}
            e {:log/id uuid-5
               :log/at #inst "2024-05-01T07:05:00Z"
               :log/tz "Asia/Seoul"
               :log/body "소급 기록"
               :log/tags #{:import}
               :log/props {:project "qs"}}]
        (append-ok! conn a #inst "2026-12-20T01:00:00Z")
        (append-ok! conn b #inst "2026-12-20T01:01:00Z")
        (append-ok! conn c #inst "2026-12-20T01:02:00Z")
        (append-ok! conn d #inst "2026-12-20T01:03:00Z")
        (append-ok! conn e #inst "2026-12-19T12:00:00Z")
        (testing "navigable preserves equality, EDN and metadata"
          (let [stats (store/stats conn)
                wrapped (store/navigable conn stats)
                view (store/get-day-view conn "2026-12-19" {:include-retroactive? true})
                wrapped-view (store/navigable conn view)]
            (is (= stats wrapped))
            (is (= stats (edn/read-string (pr-str wrapped))))
            (is (= view wrapped-view))
            (is (= view (edn/read-string (pr-str wrapped-view))))
            (is (fn? (get (meta wrapped) nav-key)))
            (is (fn? (get (meta wrapped-view) nav-key)))))
        (testing "stats :logs drills into navigable log entries"
          (let [wrapped (store/navigable conn (store/stats conn))
                logs (datafy/nav wrapped :logs (:logs wrapped))]
            (is (= [uuid-5 uuid-1 uuid-2 uuid-4 uuid-3] (ids logs)))
            (is (every? entry-valid? logs))
            (is (every? #(fn? (get (meta %) nav-key)) logs))))
        (testing "stored log entry navigates to its day and tags"
          (let [wrapped (store/navigable conn (store/stats conn))
                entry (first (filter #(= uuid-1 (:log/id %))
                                     (datafy/nav wrapped :logs (:logs wrapped))))
                day-view (datafy/nav entry :log/day (:log/day entry))
                tags (datafy/nav entry :log/tags (:log/tags entry))]
            (is (match? {:day "2026-12-19"
                         :entries [{:log/id uuid-1} {:log/id uuid-2}]
                         :checkpoints [{:log/id uuid-4}]
                         :retroactive-recorded []}
                        day-view))
            (is (every? #(fn? (get (meta %) nav-key))
                        (concat (:entries day-view) (:checkpoints day-view))))
            (is (= [uuid-1 uuid-3] (ids (:journal tags))))
            (is (= [uuid-1 uuid-2 uuid-4] (ids (:work tags))))
            (is (every? #(fn? (get (meta %) nav-key)) (:journal tags)))))
        (testing "day view keeps entries, checkpoints and retroactive logs navigable"
          (let [wrapped (store/navigable conn
                                         (store/get-day-view conn "2026-12-19"
                                                             {:include-retroactive? true}))
                entries (datafy/nav wrapped :entries (:entries wrapped))
                retroactive (datafy/nav wrapped :retroactive-recorded
                                        (:retroactive-recorded wrapped))]
            (is (= [uuid-1 uuid-2] (ids entries)))
            (is (= [uuid-5] (ids retroactive)))
            (is (every? #(fn? (get (meta %) nav-key))
                        (concat entries (:checkpoints wrapped) retroactive)))))
        (testing "prop summary keys navigate to logs carrying the property"
          (let [wrapped (store/navigable conn (store/inspect-props conn))
                project-logs (datafy/nav wrapped :project (:project wrapped))
                priority-logs (datafy/nav wrapped :priority (:priority wrapped))]
            (is (= [uuid-5 uuid-1 uuid-2 uuid-3] (ids project-logs)))
            (is (= [uuid-1 uuid-3] (ids priority-logs)))
            (is (every? #(fn? (get (meta %) nav-key)) project-logs))))
        (testing "unrelated keys pass through"
          (let [wrapped (store/navigable conn (store/stats conn))]
            (is (= (:days wrapped) (datafy/nav wrapped :days (:days wrapped))))))))))

(deftest backup-and-restore-round-trips-losslessly-and-idempotently
  (with-db
    (fn [conn dir]
      (let [a {:log/id uuid-1
               :log/at #inst "2026-12-19T01:15:00Z"
               :log/tz "Asia/Seoul"
               :log/body "서울 아침 기록"
               :log/tags #{:journal :morning}
               :log/props {:mood "good" :rating 5}}
            b {:log/id uuid-2
               :log/at #inst "2026-12-19T05:00:00Z"
               :log/kind :checkpoint
               :log/body "점심 체크포인트"}
            c {:log/id uuid-3
               :log/at #inst "2026-12-19T21:00:00Z"
               :log/tz "Europe/Berlin"
               :log/body "베를린 저녁"}
            d {:log/id uuid-4
               :log/at #inst "2024-05-01T07:05:00Z"
               :log/body "소급 기록"}
            e {:log/id uuid-5
               :log/at #inst "2024-06-01T10:00:00Z"
               :log/body "자정 경계 소급"}
            edn-file (io/file (str dir) "backup.edn")
            md-file (io/file (str dir) "2026-12-19.md")
            changed-edn-file (io/file (str dir) "changed-backup.edn")]
        (append-ok! conn a #inst "2026-12-19T01:15:00Z")
        (append-ok! conn b #inst "2026-12-19T05:00:00Z")
        (append-ok! conn c #inst "2026-12-19T21:00:00Z")
        (append-ok! conn d #inst "2026-12-19T12:00:00Z")
        (append-ok! conn e #inst "2026-12-19T21:00:00Z")
        (store/set-day-focus! conn {:day/key "2026-12-19"
                                    :day/focus "오늘의 집중"
                                    :day/tz "Asia/Seoul"
                                    :now #inst "2026-12-19T23:00:00Z"})
        (is (match? {:ok true :data {:logs 5 :days 1}}
                    (store/export-all->edn! conn edn-file)))
        (is (match? {:ok true :data {:day "2026-12-19"}}
                    (store/export-day->md! conn "2026-12-19" md-file)))
        (is (= (str "# 2026-12-19\n"
                    "\n## Focus\n오늘의 집중\n"
                    "\n## Entries\n- 10:15 서울 아침 기록\n"
                    "- 22:00 베를린 저녁 (Europe/Berlin)\n"
                    "\n## Checkpoints\n- 14:00 점심 체크포인트\n")
               (slurp md-file :encoding "UTF-8")))
        (let [dump (edn/read-string (slurp edn-file :encoding "UTF-8"))
              stored-d (first (filter #(= uuid-4 (:log/id %)) (:logs dump)))]
          (is (match? {:version 1 :exported-at inst?} dump))
          (is (= 5 (count (:logs dump))))
          (is (= 1 (count (:days dump))))
          (is (= #inst "2026-12-19T12:00:00Z" (:log/sys-at stored-d)))
          (is (= "Asia/Seoul" (:log/tz stored-d)))
          (is (= "오늘의 집중" (:day/focus (first (:days dump))))))
        (with-db
          (fn [conn2 _]
            (is (match? {:ok true
                         :data {:logs {:inserted 5 :skipped 0}
                                :days {:restored 1}}}
                        (store/import-edn! conn2 edn-file)))
            (is (= (store/query-logs conn) (store/query-logs conn2)))
            (is (= (store/inspect-props conn) (store/inspect-props conn2)))
            (is (= (store/get-day-view conn "2026-12-19" {:include-retroactive? true})
                   (store/get-day-view conn2 "2026-12-19" {:include-retroactive? true})))
            (is (match? {:logs 5 :days 1} (store/stats conn2)))
            (let [restored-d (first (filter #(= uuid-4 (:log/id %)) (store/query-logs conn2)))
                  dump (edn/read-string (slurp edn-file :encoding "UTF-8"))
                  changed (update dump :logs
                                  (fn [logs]
                                    (mapv #(if (= uuid-1 (:log/id %))
                                             (assoc % :log/body "변경 시도")
                                             %)
                                          logs)))]
              (is (= #inst "2026-12-19T12:00:00Z" (:log/sys-at restored-d)))
              (is (= "2024-05-01" (:log/day restored-d)))
              (spit changed-edn-file (pr-str changed) :encoding "UTF-8")
              (is (match? {:ok true :data {:logs {:inserted 0 :skipped 5}}}
                          (store/import-edn! conn2 changed-edn-file)))
              (is (= (store/query-logs conn) (store/query-logs conn2)))
              (is (match? {:logs 5 :days 1} (store/stats conn2))))))))))

(deftest invalid-inputs-return-domain-envelopes
  (with-db
    (fn [conn dir]
      (is (match? {:ok false
                   :error {:code :qs/invalid-input
                           :details {:index 0}}}
                  (store/append-log! conn {:log/body "   "})))
      (is (match? {:ok false :error {:code :qs/invalid-input}}
                  (store/append-log! conn {:log/body "ok" :log/kind :focus})))
      (is (match? {:logs 0} (store/stats conn)))
      (let [invalid-dump (io/file (str dir) "invalid.edn")]
        (spit invalid-dump (pr-str {:version 2}) :encoding "UTF-8")
        (is (match? {:ok false :error {:code :qs/invalid-input}}
                    (store/import-edn! conn invalid-dump))
            "invalid dump is rejected without writing")))))

(deftest api-contracts-reject-invalid-arguments
  (testing "invalid connection values"
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"malli\.core/invalid-input"
                          (store/stats nil)))
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"malli\.core/invalid-input"
                          (store/query-logs {}))))
  (with-db
    (fn [conn _]
      (testing "invalid query-logs options"
        (is (thrown-with-msg? clojure.lang.ExceptionInfo #"malli\.core/invalid-input"
                              (store/query-logs conn {:axis :invalid-axis})))
        (is (thrown-with-msg? clojure.lang.ExceptionInfo #"malli\.core/invalid-input"
                              (store/query-logs conn {:limit "two"}))))
      (testing "invalid day"
        (is (thrown-with-msg? clojure.lang.ExceptionInfo #"malli\.core/invalid-input"
                              (store/get-day-view conn "2026/12/19")))))))
