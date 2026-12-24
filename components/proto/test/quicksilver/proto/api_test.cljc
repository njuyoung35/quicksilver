(ns quicksilver.proto.api-test
  (:require #?(:clj [clojure.test :refer [deftest is testing use-fixtures]]
               :cljs [cljs.test :refer-macros [deftest is testing]])
            [malli.core :as m]
            [malli.error :as me]
            #?(:clj [malli.instrument :as mi])
            [quicksilver.proto.api :as proto]))

#?(:clj
   (use-fixtures :once
     (fn [run-tests]
       (let [options {:filters [(mi/-filter-ns 'quicksilver.proto.api)]}]
         (try
           (mi/instrument! options)
           (run-tests)
           (finally
             (mi/unstrument! options)))))))

(def ^:private sample-time #inst "2024-05-01T15:00:00.123Z")

(deftest shared-malli-elements
  (let [valid-text? (m/validator proto/non-blank-string)
        explain-text (m/explainer proto/non-blank-string)
        valid-day? (m/validator proto/iso-day)
        valid-tags? (m/validator proto/tags)]
    (is (valid-text? " note "))
    (is (not (valid-text? :note)))
    (is (= ["must not be blank"] (me/humanize (explain-text " \n\t"))))
    (is (valid-day? "2024-02-29"))
    (is (not (valid-day? "2024-02-9")))
    (is (not (valid-day? "+10000-01-01")))
    (is (valid-tags? #{}))
    (is (valid-tags? #{:a :tag/b}))
    (is (not (valid-tags? #{:a "b"})))
    (is (not (valid-tags? [:a])))))

(deftest iana-time-zones-and-local-projection
  (let [valid-zone? (m/validator proto/iana-tz)]
    (doseq [zone ["UTC" "Asia/Seoul" "America/New_York" "Europe/Berlin"]]
      (is (true? (proto/iana-tz? zone)))
      (is (valid-zone? zone)))
    (doseq [zone [nil 9 :Asia/Seoul "" " Asia/Seoul" "Nowhere/City" "+09:00"]]
      (is (false? (proto/iana-tz? zone)))
      (is (not (valid-zone? zone)))))
  (testing "One instant crosses a day boundary and the clock uses 00 at midnight"
    (is (= "2024-05-02" (proto/zoned-day sample-time "Asia/Seoul")))
    (is (= "00:00" (proto/local-hm sample-time "Asia/Seoul")))
    (is (= "2024-05-01" (proto/zoned-day sample-time "America/New_York")))
    (is (= "11:00" (proto/local-hm sample-time "America/New_York"))))
  (testing "A DST jump and a fractional offset are handled by the named zone"
    (is (= "01:59" (proto/local-hm #inst "2024-03-31T00:59:00Z" "Europe/Berlin")))
    (is (= "03:00" (proto/local-hm #inst "2024-03-31T01:00:00Z" "Europe/Berlin")))
    (is (= "20:45" (proto/local-hm sample-time "Asia/Kathmandu")))))

(deftest instant-validation-and-date-conversion
  (let [valid-timestamp? (m/validator proto/timestamp)
        explain-timestamp (m/explainer proto/timestamp)]
    (is (valid-timestamp? sample-time))
    (is (true? (proto/valid-instant? sample-time)))
    (is (= (inst-ms sample-time) (inst-ms (proto/->date sample-time))))
    (is (= ["must be a valid instant"] (me/humanize (explain-timestamp "2024-05-01"))))
    (doseq [value [nil 0 "2024-05-01" #?(:clj java.time.Instant/MAX :cljs (js/Date. js/NaN))]]
      (is (false? (proto/valid-instant? value)))
      (is (not (valid-timestamp? value))))
    #?(:clj
       (let [instant (java.time.Instant/parse "2024-05-01T15:00:00.123456789Z")
             converted (proto/->date instant)]
         (is (valid-timestamp? instant))
         (is (instance? java.util.Date converted))
         (is (= sample-time converted))))))

(deftest success-and-error-envelopes
  (let [data-schema [:map [:name proto/non-blank-string]]
        valid-result? (m/validator (proto/result-envelope data-schema))
        valid-code? (m/validator proto/error-code)
        valid-error-body? (m/validator proto/error-body)
        valid-error? (m/validator proto/error-envelope)
        data {:name "Anchor"}
        meta-data {:tx-id 92}]
    (is (= {:ok true :data data} (proto/ok data)))
    (is (= {:ok true :data data :meta meta-data} (proto/ok data meta-data)))
    (is (valid-result? (proto/ok data)))
    (is (valid-result? (proto/ok data meta-data)))
    (is (= {:ok false :error {:code :qs/not-found :message "Missing" :details {}}}
           (proto/err :qs/not-found "Missing")))
    (is (= {:ok false :error {:code :qs/conflict :message "In use" :details {:key "code:A1"}}}
           (proto/err :qs/conflict "In use" {:key "code:A1"})))
    (doseq [code [:qs/invalid-input :qs/not-found :qs/conflict :qs/internal]]
      (let [result (proto/err code "Failure")]
        (is (valid-code? code))
        (is (valid-error-body? (:error result)))
        (is (valid-error? result))
        (is (valid-result? result))))
    (doseq [code [:qs/unauthorized :qs/internal-error :unknown "qs/conflict"]]
      (is (not (valid-code? code)))
      (is (not (valid-error-body? {:code code :message "Failure" :details {}}))))
    (doseq [invalid [{:ok true}
                     (proto/ok {:name " "})
                     (proto/ok data {})
                     (proto/ok data {:tx-id "92"})
                     {:ok true :data data :error (:error (proto/err :qs/internal "Failure"))}
                     {:ok false :error {:code :qs/conflict :message "Missing details"}}
                     {:ok false :error {:code :qs/conflict :message "Bad details" :details {"key" 1}}}]]
      (is (not (valid-result? invalid)) (pr-str invalid)))))

(deftest success-envelopes-can-require-custom-metadata
  (let [valid-result? (m/validator (proto/result-envelope [:maybe :string] [:map [:revision :int]]))]
    (is (valid-result? (proto/ok nil {:revision 2})))
    (is (not (valid-result? (proto/ok nil))))
    (is (not (valid-result? (proto/ok nil {:tx-id 2}))))
    (is (not (valid-result? (proto/ok nil {:revision "2"}))))
    (is (valid-result? (proto/err :qs/internal "Failure")))))

(deftest props-normalization-preserves-values-and-humanizes-errors
  (let [valid-props? (m/validator proto/props-schema)
        explain-props (m/explainer proto/props-schema)
        props {:qualified/key {"nested non-keyword key" [nil false 1 :raw 'symbol]}
               :opaque (constantly :data)}]
    (is (= (proto/ok {}) (proto/normalize-props nil)))
    (is (= (proto/ok {}) (proto/normalize-props {})))
    (is (valid-props? props))
    (is (identical? props (:data (proto/normalize-props props))))
    (doseq [input [{"unqualified string" 1} {:valid 1 4 nil} [[:valid 1]] false]]
      (let [result (proto/normalize-props input)
            expected (me/humanize (explain-props input))]
        (is (not (valid-props? input)))
        (is (some? expected))
        (is (= {:ok false
                :error {:code :qs/invalid-input :message "Invalid props" :details {:validation expected}}}
               result))))))

(deftest prop-summary-counts-occurrences-by-legacy-type
  (let [values {:nil nil :boolean false :string "value" :keyword :value :symbol 'value
                :uuid #uuid "00000000-0000-7000-8000-000000000001" :instant sample-time
                :integer 1 :number 1.25 :map {} :vector [] :set #{} :sequential '(1) :other identity}
        maps (map (fn [value] {:mixed value}) (vals values))
        props (concat maps [nil {} {:mixed 2 :other/key nil} {:other/key "value"}])]
    (is (= {} (proto/summarize-props [])))
    (is (= {} (proto/summarize-props [nil {}])))
    (is (= {:mixed {:count (inc (count values))
                    :types (assoc (zipmap (keys values) (repeat 1)) :integer 2)}
            :other/key {:count 2 :types {:nil 1 :string 1}}}
           (proto/summarize-props props)))))
