(ns quicksilver.log-js-test
  (:require [cljs.reader :as edn]
            [cljs.test :refer-macros [deftest is testing]]
            [malli.core :as m]
            [quicksilver.log.api :as log]))

(def ^:private valid-entry? (m/validator log/log-entry))
(def ^:private live-time #inst "2026-12-19T01:15:00Z")
(def ^:private next-day #inst "2026-12-20T01:15:00Z")

(defn- normalized [input options]
  (let [result (log/normalize-entry input options)]
    (is (= true (:ok result)))
    (is (valid-entry? (:data result)))
    (:data result)))

(deftest normalize-entry-and-retroactive-work-on-javascript-dates-test
  (let [entry (normalized {:log/body "Live note"} {:now live-time :zone-id "Asia/Seoul"})
        backdated (normalized {:log/at #inst "2024-05-01T07:05:00Z"
                               :log/sys-at #inst "2024-05-01T07:05:00Z"
                               :log/body "Backdated note"}
                              {:now live-time :zone-id "Asia/Seoul"})]
    (is (instance? js/Date (:log/at entry)))
    (is (instance? js/Date (:log/sys-at entry)))
    (is (= (inst-ms live-time) (inst-ms (:log/at entry)) (inst-ms (:log/sys-at entry))))
    (is (= "Asia/Seoul" (:log/tz entry)))
    (is (= "2026-12-19" (:log/day entry)))
    (is (not (log/retroactive? entry)))
    (is (log/retroactive? backdated))
    (is (not (log/validate-input {:log/body " \n\t"})))
    (is (true? (log/validate-input {:log/body "Live note"})))))

(deftest day-view-model-and-timeline-sorting-reuse-test
  (let [live (normalized {:log/body "Morning log" :log/tags #{:zeta :alpha}}
                         {:now live-time :zone-id "Asia/Seoul"})
        backdated (normalized {:log/at #inst "2026-12-19T00:00:00Z"
                               :log/body "Later-added note"}
                              {:now next-day :zone-id "Asia/Seoul"})
        berlin (normalized {:log/body "Away from home"
                            :log/at #inst "2026-12-19T21:00:00Z"
                            :log/tz "Europe/Berlin"}
                           {:now #inst "2026-12-19T21:00:00Z" :zone-id "Asia/Seoul"})
        checkpoint (normalized {:log/body "Checkpoint"
                                :log/kind :checkpoint
                                :log/at #inst "2026-12-19T03:00:00Z"}
                              {:now #inst "2026-12-19T03:00:00Z" :zone-id "Asia/Seoul"})
        view (log/day->view-model "2026-12-19" [checkpoint live backdated]
                                  {:zone-id "Asia/Seoul"})
        berlin-view (log/day->view-model "2026-12-19" [berlin] {:zone-id "Asia/Seoul"})]
    (is (= ["Later-added note" "Morning log"]
           (mapv :log/body (:entries view))))
    (is (= ["09:00" "10:15"] (mapv :local-time (:entries view))))
    (is (= [true false] (mapv :retroactive? (:entries view))))
    (is (= ["Checkpoint"] (mapv :log/body (:checkpoints view))))
    (is (= "22:00" (get-in berlin-view [:entries 0 :local-time])))
    (is (= true (get-in berlin-view [:entries 0 :different-zone?])))
    (is (= ["Later-added note" "Morning log"]
           (mapv :log/body (log/sort-timeline [live backdated]))))
    (testing "EDN round-trip preserves JavaScript UUID and instant values"
      (let [round-trip (edn/read-string (pr-str live))]
        (is (= (:log/id live) (:log/id round-trip)))
        (is (= (inst-ms (:log/at live)) (inst-ms (:log/at round-trip))))))))
