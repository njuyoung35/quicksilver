(ns quicksilver.cli.pipe-test
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [quicksilver.cli.format :as fmt]
            [quicksilver.cli.pipe :as pipe]))

(def ^:private entry-a
  {:log/id #uuid "019b9d3f-5b4c-7c43-9a29-3c5a1e0e2f11"
   :log/at #inst "2026-12-21T00:30:00Z"
   :log/sys-at #inst "2026-12-21T00:30:00Z"
   :log/tz "Asia/Seoul"
   :log/day "2026-12-21"
   :log/kind :entry
   :log/body "한글 부분일치 파이프 테스트"
   :log/tags #{:qs :m2}})

(def ^:private entry-b
  {:log/id #uuid "019b9d40-5b4c-7c43-9a29-3c5a1e0e2f12"
   :log/at #inst "2026-12-21T01:00:00Z"
   :log/sys-at #inst "2026-12-21T01:00:00Z"
   :log/tz "Asia/Seoul"
   :log/day "2026-12-21"
   :log/kind :checkpoint
   :log/body "두 번째 기록"
   :log/tags #{}})

(deftest command-args-test
  (testing "rg argv keeps TSV rows parseable"
    (is (= ["rg" "--no-line-number" "--no-heading" "--color=never"
            "--ignore-case" "--fixed-strings" "--" "부분"]
           (pipe/rg-command {:pattern "부분"
                             :ignore-case true
                             :fixed-strings true}))))
  (testing "fzf argv preserves the hidden id column"
    (is (= ["fzf" "--delimiter=\t" "--with-nth=1..5"
            "--multi" "--query" "체크"]
           (pipe/fzf-command {:multi true :query "체크"})))))

(deftest tsv-rehydration-test
  (let [tsv (fmt/format-tsv [entry-a entry-b])]
    (is (= [entry-a entry-b]
           (pipe/rehydrate [entry-a entry-b] tsv)))
    (testing "single and multiple results re-render in every format"
      (let [single (pipe/rehydrate [entry-a entry-b]
                                   (fmt/format-tsv [entry-b]))
            pair (pipe/rehydrate [entry-a entry-b] tsv)]
        (is (= [entry-b] single))
        (is (str/includes? (fmt/format-pretty single)
                           "[2026-12-21 10:00] [checkpoint] 두 번째 기록"))
        (is (= single (edn/read-string (fmt/format-edn single))))
        (is (= (fmt/format-tsv [entry-b]) (fmt/format-tsv single)))
        (is (= [entry-a entry-b]
               (edn/read-string (fmt/format-edn pair))))))))

(deftest refs-tsv-rehydration-test
  (testing "reference tsv output keeps the exact logs columns for pipe consumers"
    (let [refs {:resolution {:status :redirected
                             :anchor {:anchor/id
                                      #uuid "019c0260-0000-7000-8000-000000000001"}
                             :via :merged-anchor}
                :logs [entry-b entry-a]
                :count 2}
          tsv (fmt/format-tsv refs)]
      (is (= (fmt/format-tsv [entry-b entry-a]) tsv))
      (is (= 6 (count (str/split (first (str/split-lines tsv)) #"\t"))))
      (is (= [entry-b entry-a] (pipe/rehydrate [entry-a entry-b] tsv))))))

(deftest grep-outcomes-test
  (let [tsv (fmt/format-tsv [entry-a entry-b])]
    (testing "rg match rehydrates in row order"
      (let [stdin-tsv (fmt/format-tsv [entry-b entry-a])
            call (atom nil)
            result (pipe/grep-entries
                    {:entries [entry-a entry-b]
                     :tsv stdin-tsv
                     :pattern "부분"
                     :ignore-case true
                     :runner (fn [argv stdin]
                               (reset! call {:argv argv :stdin stdin})
                               {:exit 0 :out (fmt/format-tsv [entry-b]) :err ""})})]
        (is (= :matched (:status result)))
        (is (= [entry-b] (:entries result)))
        (is (= stdin-tsv (:stdin @call)))
        (is (some #{"--ignore-case"} (:argv @call)))))
    (testing "rg exit 1 is a successful empty result"
      (is (= {:status :no-match :entries []}
             (pipe/grep-entries {:entries [entry-a]
                                 :tsv tsv
                                 :pattern "없는 패턴"
                                 :runner (fn [_ _] {:exit 1 :out "" :err ""})}))))
    (testing "rg missing and rg errors are distinct"
      (is (= :missing
             (:status (pipe/grep-entries
                       {:entries [entry-a]
                        :tsv tsv
                        :pattern "x"
                        :runner (fn [_ _] {:exit 127
                                           :out ""
                                           :err "not found"
                                           :spawn-error? true})}))))
      (is (= :error
             (:status (pipe/grep-entries
                       {:entries [entry-a]
                        :tsv tsv
                        :pattern "x"
                        :runner (fn [_ _] {:exit 2 :out "" :err "bad regex"})})))))))

(deftest browse-outcomes-test
  (let [tsv (fmt/format-tsv [entry-a entry-b])]
    (testing "fzf selection rehydrates"
      (let [call (atom nil)
            result (pipe/browse-entries
                    {:entries [entry-a entry-b]
                     :tsv tsv
                     :multi true
                     :query "부분"
                     :runner (fn [argv stdin]
                               (reset! call {:argv argv :stdin stdin})
                               {:exit 0
                                :out (fmt/format-tsv [entry-a entry-b])
                                :err ""})})]
        (is (= :selected (:status result)))
        (is (= [entry-a entry-b] (:entries result)))
        (is (= tsv (:stdin @call)))
        (is (some #{"--multi"} (:argv @call)))
        (is (some #{"--query"} (:argv @call)))))
    (testing "empty TSV never launches fzf"
      (let [called (atom false)]
        (is (= :no-match
               (:status (pipe/browse-entries
                         {:entries []
                          :tsv ""
                          :runner (fn [_ _]
                                    (reset! called true)
                                    {:exit 0 :out "" :err ""})}))))
        (is (false? @called))))
    (testing "fzf cancel and no-match exits are quiet successes"
      (is (= :cancelled
             (:status (pipe/browse-entries
                       {:entries [entry-a]
                        :tsv tsv
                        :runner (fn [_ _] {:exit 130 :out "" :err ""})}))))
      (is (= :cancelled
             (:status (pipe/browse-entries
                       {:entries [entry-a]
                        :tsv tsv
                        :runner (fn [_ _] {:exit 0 :out "" :err ""})}))))
      (is (= :cancelled
             (:status (pipe/browse-entries
                       {:entries [entry-a]
                        :tsv tsv
                        :runner (fn [_ _] {:exit 1 :out "" :err ""})})))))
    (testing "missing fzf is reported separately"
      (is (= :missing
             (:status (pipe/browse-entries
                       {:entries [entry-a]
                        :tsv tsv
                        :runner (fn [_ _] {:exit 127
                                           :out ""
                                           :err "not found"
                                           :spawn-error? true})})))))))
