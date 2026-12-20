(ns quicksilver.log.api-test
  (:require #?(:clj [clojure.edn :as edn] :cljs [cljs.reader :as edn])
            [clojure.string :as str]
            #?(:clj [clojure.test :refer [deftest is testing use-fixtures]]
               :cljs [cljs.test :refer-macros [deftest is testing]])
            #?(:clj [clojure.test.check.clojure-test :refer [defspec]]
               :cljs [clojure.test.check.clojure-test :refer-macros [defspec]])
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [malli.core :as m]
            #?(:clj [malli.instrument :as mi])
            [matcher-combinators.test :refer [match?]]
            [quicksilver.log.api :as log]))

#?(:clj
   (use-fixtures :once
     (fn [run-tests]
       (let [options {:filters [(mi/-filter-ns 'quicksilver.log.api)]}]
         (try
           (mi/instrument! options)
           (run-tests)
           (finally
             (mi/unstrument! options)))))))

(def ^:private live-time #inst "2026-12-19T01:15:00Z")
(def ^:private next-day #inst "2026-12-20T01:15:00Z")
(def ^:private valid-entry? (m/validator log/log-entry))
(def ^:private valid-kind? (m/validator log/log-kind))

(defn- normalized [input options]
  (let [result (log/normalize-entry input options)]
    (is (match? {:ok true :data valid-entry?} result))
    (:data result)))

(deftest uuid-v7-bit-layout-and-time-order
  (let [generated (log/uuid-v7)
        earlier (str (log/uuid-v7 1099511627776))
        later (str (log/uuid-v7 1099511627777))]
    (is (uuid? generated))
    (is (= \7 (nth (str generated) 14)))
    (is (contains? #{\8 \9 \a \b} (nth (str generated) 19)))
    #?(:clj (do (is (= 7 (.version ^java.util.UUID generated)))
                (is (= 2 (.variant ^java.util.UUID generated)))))
    (is (= "01000000-0000" (subs earlier 0 13)))
    (is (= "01000000-0001" (subs later 0 13)))
    (is (neg? (compare earlier later)))))

(deftest uuid-v5-standard-and-import-identifiers
  (let [dns #uuid "6ba7b810-9dad-11d1-80b4-00c04fd430c8"
        identifier (log/migration-id :obsidian "2024-05-01:a1b2c3")]
    (testing "RFC 9562 Appendix A.4 and a UTF-8 name"
      (is (= #uuid "2ed6657d-e927-568b-95e1-2665a8aea6a2"
             (log/uuid-v5 dns "www.example.com")))
      (is (= #uuid "a7ca9288-b2e4-50e6-a48d-965379608cb0"
             (log/uuid-v5 dns "서울🌙"))))
    (is (uuid? log/migration-namespace-uuid))
    (is (= \5 (nth (str identifier) 14)))
    (is (contains? #{\8 \9 \a \b} (nth (str identifier) 19)))
    (is (= identifier (log/migration-id :obsidian "2024-05-01:a1b2c3")))
    (is (not= identifier (log/migration-id :journal "2024-05-01:a1b2c3")))
    (is (not= (log/migration-id "ab" "c") (log/migration-id "a" "bc")))))

(deftest real-time-record-defaults-and-normalized-schema
  (let [input {:log/body "Live note"}
        entry (normalized input {:now live-time})]
    (is (log/validate-input input))
    (is (nil? (log/explain-input input)))
    (is (valid-entry? entry))
    (is (valid-kind? :checkpoint))
    (is (= live-time (:log/at entry) (:log/sys-at entry)))
    (is (= "Asia/Seoul" (:log/tz entry)))
    (is (= "2026-12-19" (:log/day entry)))
    (is (= :entry (:log/kind entry)))
    (is (= \7 (nth (str (:log/id entry)) 14)))
    (is (not (log/retroactive? entry)))
    (doseq [field [:log/id :log/at :log/sys-at :log/tz :log/day :log/kind :log/body]]
      (is (not (valid-entry? (dissoc entry field))) (str field)))))

(deftest system-time-is-controlled-by-the-writer
  (let [backdated #inst "2024-05-01T07:05:00Z"
        input {:log/at backdated :log/sys-at backdated :log/body "Backdated note"}
        written (normalized input {:now live-time})
        restored (normalized input {:now live-time :preserve-sys-at? true})]
    (is (= backdated (:log/at written)))
    (is (= live-time (:log/sys-at written)))
    (is (= "2024-05-01" (:log/day written)))
    (is (log/retroactive? written))
    (is (= backdated (:log/sys-at restored)))
    (is (not (log/retroactive? restored)))
    (is (= "# 2024-05-01\n\n## Entries\n- 16:05 Backdated note (recorded 2026-12-19)\n"
           (log/format-day->md "2024-05-01" [written]))))
  #?(:clj
     (let [source-instant (java.time.Instant/parse "2026-12-19T01:15:00Z")
           entry (normalized {:log/at source-instant :log/body "Java instant"}
                             {:now source-instant})]
       (is (instance? java.util.Date (:log/at entry)))
       (is (instance? java.util.Date (:log/sys-at entry)))
       (is (= live-time (:log/at entry) (:log/sys-at entry))))))

(deftest day-precision-import-and-edn-round-trip
  (let [identifier (log/migration-id :obsidian "2024-05-01:a1b2c3")
        props {:valid/precision :day :import/source :obsidian
               :import/key "obsidian:2024-05-01:a1b2c3"}
        entry (normalized {:log/id identifier :log/at #inst "2024-04-30T15:00:00Z"
                           :log/body "Imported diary" :log/props props}
                          {:now live-time})
        day-view (log/day->view-model "2024-05-01" [entry])
        serialized (pr-str entry)]
    (is (= identifier (:log/id entry)))
    (is (= props (:log/props entry)))
    (is (= "2024-05-01" (:log/day entry)))
    (is (= :day (get-in day-view [:entries 0 :local-time])))
    (is (str/includes? serialized "#uuid"))
    (is (str/includes? serialized "#inst"))
    (is (= entry (edn/read-string serialized)))
    (is (= "# 2024-05-01\n\n## Entries\n- [day] Imported diary (recorded 2026-12-19)\n"
           (log/render-md day-view)))))

(deftest recorded-zone-controls-dates-and-local-clock
  (let [same-instant #inst "2026-12-19T21:00:00Z"
        input {:log/body "Away from home" :log/at same-instant}
        seoul (normalized input {:now same-instant :zone-id "Asia/Seoul"})
        berlin (normalized (assoc input :log/tz "Europe/Berlin")
                           {:now same-instant :zone-id "Asia/Seoul"})
        fallback (normalized input {:now same-instant :zone-id "Europe/Berlin"})
        view (log/day->view-model "2026-12-19" [seoul berlin] {:zone-id "Asia/Seoul"})]
    (is (log/valid-zone-id? "Asia/Seoul"))
    (is (log/valid-zone-id? "Europe/Berlin"))
    (is (= "2026-12-20" (log/instant->day same-instant "Asia/Seoul") (:log/day seoul)))
    (is (= "2026-12-19" (log/instant->day same-instant "Europe/Berlin")
           (:log/day berlin) (:log/day fallback)))
    (is (= "Europe/Berlin" (:log/tz berlin) (:log/tz fallback)))
    (is (match? {:day "2026-12-19"
                 :entries [{:log/id (:log/id berlin)
                            :log/tz "Europe/Berlin"
                            :local-time "22:00"
                            :different-zone? true
                            :retroactive? false}]
                 :checkpoints []}
                view))
    (is (= "# 2026-12-19\n\n## Entries\n- 22:00 Away from home (Europe/Berlin)\n"
           (log/render-md view)))
    (is (not (str/includes? (log/format-day->md "2026-12-19" [berlin] {:zone-id "Europe/Berlin"})
                            "(Europe/Berlin)")))))

(deftest retroactive-status-compares-both-days-in-the-recorded-zone
  (let [event-time #inst "2026-12-19T21:00:00Z"
        ingested-at #inst "2026-12-19T23:30:00Z"
        input {:log/body "Received later" :log/at event-time}
        berlin (normalized input {:now ingested-at :zone-id "Europe/Berlin"})
        seoul (normalized input {:now ingested-at :zone-id "Asia/Seoul"})]
    (is (log/retroactive? berlin))
    (is (not (log/retroactive? seoul)))
    (is (str/includes? (log/format-day->md "2026-12-19" [berlin])
                       "22:00 Received later (Europe/Berlin) (recorded 2026-12-20)"))))

(deftest input-errors-use-the-domain-envelope
  (is (false? (log/validate-input {:log/body " \n\t"})))
  (is (match? {:log/body ["must not be blank"]}
              (log/explain-input {:log/body " \n\t"})))
  (is (false? (log/validate-input nil)))
  (is (match? [string?] (log/explain-input nil)))
  (is (match? {:ok false :error {:code :qs/invalid-input :details {:validation [string?]}}}
              (log/normalize-entry nil)))
  (doseq [input [{:log/body " \n\t"}
                 {:log/body "Text" :log/kind :focus}
                 {:log/body "Text" :log/kind :close}
                 {:log/body "Text" :log/tz "Invalid/Zone"}
                 {:log/body "Text" :log/tz "+09:00"}
                 {:log/body "Text" :log/at live-time :log/day "2026-12-20"}]]
    (is (match? {:ok false :error {:code :qs/invalid-input :message string? :details map?}}
                (log/normalize-entry input {:now live-time}))
        (pr-str input)))
  (is (false? (log/valid-zone-id? nil)))
  (is (false? (log/valid-zone-id? "Invalid/Zone")))
  (is (false? (log/valid-zone-id? "+09:00")))
  (is (match? {:ok false :error {:details {:field :log/tz :value "Invalid/Zone"}}}
              (log/normalize-entry {:log/body "Text"} {:now live-time :zone-id "Invalid/Zone"})))
  (is (match? {:ok false :error {:details {:field :now}}}
              (log/normalize-entry {:log/body "Text"} {:now "not an instant"})))
  (is (match? {:ok false :error {:details {:field :log/day
                                           :expected "2026-12-19"
                                           :value "2026-12-20"}}}
              (log/normalize-entry {:log/body "Text" :log/at live-time :log/day "2026-12-20"}
                                   {:now live-time}))))

(deftest sorting-prioritizes-event-time-then-system-time-then-id
  (let [earlier-id #uuid "00000000-0000-7000-8000-000000000001"
        later-id #uuid "00000000-0000-7000-8000-000000000002"
        last-id #uuid "00000000-0000-7000-8000-000000000003"
        retro (normalized {:log/id last-id :log/at #inst "2024-05-01T07:05:00Z" :log/body "Retro"}
                          {:now next-day})
        first-write (normalized {:log/id later-id :log/at live-time :log/body "First write"}
                                {:now live-time})
        later-write (normalized {:log/id earlier-id :log/at live-time :log/body "Later write"}
                                {:now next-day})
        tie (normalized {:log/id #uuid "00000000-0000-7000-8000-000000000004"
                         :log/at live-time :log/body "Same-time tie"}
                        {:now live-time})]
    (is (pos? (compare (str last-id) (str earlier-id))))
    (is (= ["Retro" "First write" "Same-time tie" "Later write"]
           (mapv :log/body (log/sort-timeline [later-write tie first-write retro]))))))

(deftest prop-key-summary-counts-presence-and-types
  (is (= {:rating {:count 3 :types {:integer 1 :string 1 :nil 1}}
          :source {:count 2 :types {:keyword 2}}
          :flags {:count 1 :types {:set 1}}}
         (log/summarize-prop-keys [{:log/props {:rating 5 :source :journal}}
                                   {:log/props {:rating "high" :source :mobile}}
                                   {:log/props {:rating nil :flags #{:draft}}}
                                   {:log/body "No props"}]))))

(deftest renderer-consumes-a-structured-sorted-ir
  (let [entry (normalized {:log/body "Morning log" :log/tags #{:zeta :alpha}}
                          {:now live-time})
        note (normalized {:log/body "Later-added note" :log/at #inst "2026-12-19T00:00:00Z"}
                         {:now next-day})
        checkpoint (normalized {:log/body "Checkpoint" :log/kind :checkpoint}
                               {:now #inst "2026-12-19T03:00:00Z"})
        records [checkpoint entry note]
        view (log/day->view-model "2026-12-19" records)
        markdown (str "# 2026-12-19\n\n## Entries\n"
                      "- 09:00 Later-added note (recorded 2026-12-20)\n"
                      "- 10:15 Morning log\n\n## Checkpoints\n- 12:00 Checkpoint\n")]
    (is (match? {:day "2026-12-19"
                 :zone-id "Asia/Seoul"
                 :entries [{:log/body "Later-added note"
                            :local-time "09:00"
                            :retroactive? true
                            :recorded-day "2026-12-20"}
                           {:log/body "Morning log"
                            :log/tags [:alpha :zeta]
                            :local-time "10:15"
                            :retroactive? false
                            :recorded-day nil}]
                 :checkpoints [{:log/kind :checkpoint
                                :log/body "Checkpoint"
                                :local-time "12:00"}]}
                view))
    (is (= view (edn/read-string (pr-str view))))
    (is (= markdown (log/render-md view)
           (log/format-day->md "2026-12-19" records)))))

(defn- date-from-ms [epoch-ms]
  #?(:clj (java.util.Date. (long epoch-ms))
     :cljs (js/Date. epoch-ms)))

(def ^:private instant-gen
  ;; Sample a wide span of ordinary years (1900–2100), within the four-digit day domain.
  (gen/fmap date-from-ms (gen/choose -2208988800000 4102444800000)))

(def ^:private iana-zone-gen
  (gen/elements ["Asia/Seoul" "Asia/Kolkata" "Europe/Berlin" "America/New_York" "Pacific/Auckland"]))

(defspec sort-timeline-preserves-ordering-and-multiplicity 75
  (prop/for-all [base-time instant-gen
                 offsets (gen/vector (gen/choose -12 12) 0 24)]
                (let [records (mapv (fn [minutes]
                                      {:log/id #uuid "00000000-0000-7000-8000-000000000001"
                                       :log/at (date-from-ms (+ (inst-ms base-time) (* minutes 60000)))
                                       :log/sys-at live-time})
                                    offsets)
                      entries (cond-> records (seq records) (conj (first records)))
                      sorted (log/sort-timeline entries)
                      event-times (map (comp inst-ms :log/at) sorted)]
                  (and (every? (fn [[earlier later]] (<= earlier later)) (partition 2 1 event-times))
                       (= (frequencies entries) (frequencies sorted))))))

(defspec normalized-log-entry-survives-edn-round-trip 75
  (prop/for-all [entry-id gen/uuid
                 event-time instant-gen
                 writer-time instant-gen
                 zone-id iana-zone-gen
                 kind (gen/elements [:entry :checkpoint])
                 text gen/string-ascii
                 tags (gen/set gen/keyword {:max-elements 5})
                 values (gen/vector gen/small-integer 0 8)]
                (let [input {:log/id entry-id
                             :log/at event-time
                             :log/kind kind
                             :log/body (str "Note " text)
                             :log/tags tags
                             :log/props {:generated/readings {:values values}}}
                      {:keys [ok data]} (log/normalize-entry input {:now writer-time :zone-id zone-id})]
                  (and ok (valid-entry? data) (= data (edn/read-string (pr-str data)))))))

(defspec migration-id-and-zoned-day-invariants 75
  (prop/for-all [source (gen/one-of [gen/keyword gen/keyword-ns gen/string-ascii])
                 source-key gen/string
                 instant instant-gen
                 zone-id iana-zone-gen]
                (let [identifier (log/migration-id source source-key)]
                  (and (uuid? identifier)
                       (= \5 (nth (str identifier) 14))
                       (= identifier (log/migration-id source source-key))
                       (log/valid-zone-id? zone-id)
                       (some? (re-matches #"^\d{4}-\d{2}-\d{2}$" (log/instant->day instant zone-id)))))))
