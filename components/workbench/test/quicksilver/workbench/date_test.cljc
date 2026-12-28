(ns quicksilver.workbench.date-test
  (:require [clojure.test :refer [deftest is testing]]
            [quicksilver.workbench.date :as date]))

(deftest local-calendar-navigation-test
  (is (date/valid-day? "2026-12-27"))
  (is (date/valid-day? "2024-02-29"))
  (is (not (date/valid-day? "2026-02-29")))
  (is (not (date/valid-day? "2026-12-32")))
  (is (nil? (date/add-days "not-a-day" 1)))
  (is (= "2024-02-29" (date/add-days "2024-02-28" 1)))
  (is (= "2024-03-01" (date/add-days "2024-02-29" 1)))
  (is (= "2023-12-31" (date/add-days "2024-01-01" -1)))
  (is (= "2026-12-28" (date/add-days "2026-12-27" 1)))
  (is (= "2026-12-26" (date/add-days "2026-12-27" -1)))
  (testing "local clock labels for candidate windows"
    (is (date/valid-local-time? "00:00"))
    (is (date/valid-local-time? "23:59"))
    (is (not (date/valid-local-time? "24:00")))
    (is (not (date/valid-local-time? "9:00")))
    (is (date/ordered-local-times? "19:00" "21:00"))
    (is (not (date/ordered-local-times? "21:00" "19:00")))
    (is (not (date/ordered-local-times? "19:00" "19:00"))))
  (testing "week and weekday boundaries"
    (is (= 6 (date/day-of-week "2026-12-27")))
    (is (zero? (date/day-of-week "2026-12-21")))
    (is (= ["2026-12-21" "2026-12-22" "2026-12-23" "2026-12-24"
            "2026-12-25" "2026-12-26" "2026-12-27"]
           (date/week-dates "2026-12-27")))
    (is (= ["2024-02-26" "2024-02-27" "2024-02-28" "2024-02-29"
            "2024-03-01" "2024-03-02" "2024-03-03"]
           (date/week-dates "2024-02-29")))))
