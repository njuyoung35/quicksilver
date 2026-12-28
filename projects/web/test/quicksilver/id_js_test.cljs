(ns quicksilver.id-js-test
  (:require [cljs.test :refer-macros [deftest is testing]]
            [quicksilver.id.api :as id]))

(deftest uuid-v7-and-v5-run-on-javascript-runtime-test
  (testing "UUIDv7 uses JavaScript crypto and timestamp bytes"
    (let [generated (id/uuid-v7)
          earlier (str (id/uuid-v7 1099511627776))
          later (str (id/uuid-v7 1099511627777))]
      (is (uuid? generated))
      (is (= \7 (nth (str generated) 14)))
      (is (contains? #{\8 \9 \a \b} (nth (str generated) 19)))
      (is (= "01000000-0000" (subs earlier 0 13)))
      (is (= "01000000-0001" (subs later 0 13)))
      (is (neg? (compare earlier later)))))
  (testing "UUIDv5 hashes UTF-8 names identically to the JVM"
    (let [dns #uuid "6ba7b810-9dad-11d1-80b4-00c04fd430c8"]
      (is (= #uuid "2ed6657d-e927-568b-95e1-2665a8aea6a2"
             (id/uuid-v5 dns "www.example.com")))
      (is (= #uuid "a7ca9288-b2e4-50e6-a48d-965379608cb0"
             (id/uuid-v5 dns "서울🌙"))))))
