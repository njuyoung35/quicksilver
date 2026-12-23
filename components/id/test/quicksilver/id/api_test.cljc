(ns quicksilver.id.api-test
  (:require [clojure.test :refer [deftest is testing]]
            [quicksilver.id.api :as id]))

(deftest uuid-v7-layout-and-time-order
  (let [generated (id/uuid-v7)
        earlier (str (id/uuid-v7 1099511627776))
        later (str (id/uuid-v7 1099511627777))]
    (is (uuid? generated))
    (is (= \7 (nth (str generated) 14)))
    (is (contains? #{\8 \9 \a \b} (nth (str generated) 19)))
    #?(:clj (do
              (is (= 7 (.version ^java.util.UUID generated)))
              (is (= 2 (.variant ^java.util.UUID generated)))))
    (is (= "01000000-0000" (subs earlier 0 13)))
    (is (= "01000000-0001" (subs later 0 13)))
    (is (neg? (compare earlier later)))))

(deftest uuid-v5-rfc-vectors-and-migration-identifiers
  (let [dns #uuid "6ba7b810-9dad-11d1-80b4-00c04fd430c8"
        identifier (id/migration-id :obsidian "2024-05-01:a1b2c3")]
    (testing "RFC 9562 Appendix A.4 and a UTF-8 name"
      (is (= #uuid "2ed6657d-e927-568b-95e1-2665a8aea6a2"
             (id/uuid-v5 dns "www.example.com")))
      (is (= #uuid "a7ca9288-b2e4-50e6-a48d-965379608cb0"
             (id/uuid-v5 dns "서울🌙"))))
    (is (uuid? id/migration-namespace-uuid))
    (is (= \5 (nth (str identifier) 14)))
    (is (contains? #{\8 \9 \a \b} (nth (str identifier) 19)))
    (is (= identifier (id/migration-id :obsidian "2024-05-01:a1b2c3")))
    (is (not= identifier (id/migration-id :journal "2024-05-01:a1b2c3")))
    (is (not= (id/migration-id "ab" "c") (id/migration-id "a" "bc")))))
