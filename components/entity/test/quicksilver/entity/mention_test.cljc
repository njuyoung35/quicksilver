(ns quicksilver.entity.mention-test
  (:require [clojure.string :as str]
            #?(:clj [clojure.test :refer [deftest is testing]]
               :cljs [cljs.test :refer-macros [deftest is testing]])
            [quicksilver.entity.api :as entity]
            [quicksilver.entity.mention :as mention]))

(deftest extracts-handles-and-original-uppercase-codes
  (testing "acceptance codes and multiple mentions"
    (is (= #{"code:AL-0014" "code:QS-1" "code:ROBO-2027-A1"
             "code:Q42" "code:P101" "code:QS-CORE"}
           (mention/extract-mentions "AL-0014 QS-1 ROBO-2027-A1 Q42 P101 QS-CORE")))
    (is (= #{"handle:aidlab" "handle:alice-2" "handle:bob.test"
             "code:AL-0014" "code:QS-1"}
           (mention/extract-mentions "@aidlab, @alice-2 and @bob.test: AL-0014 QS-1")))
    (is (= #{"handle:aidlab"} (mention/extract-mentions "@AidLab @aidlab")))
    (is (= #{} (mention/extract-mentions "")))))

(deftest handles-respect-boundaries-and-normalize
  (testing "korean suffixes and trailing punctuation"
    (is (= #{"handle:aidlab"} (mention/extract-mentions "@aidlab에서")))
    (is (= #{"handle:aidlab"} (mention/extract-mentions "@aidlab과 점검")))
    (is (= #{"handle:aidlab"} (mention/extract-mentions "(@aidlab)")))
    (is (= #{"handle:aidlab"} (mention/extract-mentions "Check @AidLab.- next"))))
  (testing "email and invalid left boundaries"
    (is (= #{} (mention/extract-mentions "user@example.com")))
    (is (= #{"handle:aidlab"} (mention/extract-mentions "user@example.com @aidlab")))
    (doseq [text ["@-invalid" "@ two" "word@handle" "user.name+tag@example.com"]]
      (is (= #{} (mention/extract-mentions text)) text))))

(deftest original-uppercase-codes-respect-boundaries-and-reject-noise
  (testing "korean suffixes, punctuation, and boundaries"
    (is (= #{"code:AL-0014" "code:QS-1"} (mention/extract-mentions "AL-0014의 QS-1은")))
    (is (= #{"code:AL-0014" "code:QS-1"} (mention/extract-mentions "AL-0014,QS-1")))
    (is (= #{"code:AL-0014"} (mention/extract-mentions "AL-0014.")))
    (is (= #{} (mention/extract-mentions "xAL-0014 AL-0014x path/AL-0014"))))
  (testing "lowercase prose, short tokens, and separator-less tokens"
    (is (= #{} (mention/extract-mentions "utf-8 sha-256 v1 e2e")))
    (is (= #{} (mention/extract-mentions "A ABC"))))
  (testing "code normalization length and UUID rejection"
    (let [long-code (str "A1" (str/join (repeat 62 "X")))
          too-long (str long-code "X")]
      (is (= #{(str "code:" long-code)} (mention/extract-mentions long-code)))
      (is (= #{} (mention/extract-mentions too-long))))
    (is (= #{} (mention/extract-mentions "00000000-0000-7000-8000-000000000001")))
    (is (= #{} (mention/extract-mentions "ABCDEF00-0000-7000-8000-00000000000A")))))

(deftest urls-are-masked-before-scanning
  (is (= #{"code:AL-0014"}
         (mention/extract-mentions "https://example.com/TX-99 AL-0014")))
  (is (= #{}
         (mention/extract-mentions "https://example.com/TX-99/@aidlab")))
  (is (= #{"handle:aidlab"}
         (mention/extract-mentions "https://example.com/TX-99/@ignored @aidlab")))
  (is (= #{"code:AL-0014"}
         (mention/extract-mentions "ssh://user@aidlab.example/QS-1 AL-0014"))))

(deftest public-api-delegates-to-pure-extractor
  (let [body "오늘 @AidLab에서 AL-0014와 Q42 점검. utf-8, user@test.com 및 https://ex.com/TX-99 제외."
        expected #{"handle:aidlab" "code:AL-0014" "code:Q42"}]
    (is (= expected (mention/extract-mentions body)))
    (is (= expected (entity/extract-mentions body)))))
