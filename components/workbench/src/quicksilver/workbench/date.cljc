(ns quicksilver.workbench.date
  "Pure local-calendar arithmetic for Today date navigation.
  These helpers operate on YYYY-MM-DD labels and never consult a clock or time zone."
  (:require [clojure.string :as str]))

(defn- parse-int [value]
  #?(:clj (Integer/parseInt value)
     :cljs (js/parseInt value 10)))

(defn- leap-year? [year]
  (and (zero? (mod year 4))
       (or (not (zero? (mod year 100)))
           (zero? (mod year 400)))))

(defn- days-in-month [year month]
  (case month
    1 31
    2 (if (leap-year? year) 29 28)
    3 31
    4 30
    5 31
    6 30
    7 31
    8 31
    9 30
    10 31
    11 30
    12 31
    nil))

(defn parse-day
  "Return [year month day] for a valid four-digit Gregorian day, else nil."
  [day]
  (when (and (string? day)
             (re-matches #"\d{4}-\d{2}-\d{2}" day))
    (let [[year month date] (mapv parse-int (str/split day #"-"))
          limit (days-in-month year month)]
      (when (and limit (<= 1 date limit))
        [year month date]))))

(defn valid-day? [day]
  (boolean (parse-day day)))

(defn- pad2 [value]
  (if (< value 10) (str "0" value) (str value)))

(defn- pad4 [value]
  (let [text (str value)
        missing (- 4 (count text))]
    (str (str/join (repeat (max 0 missing) "0")) text)))

(defn format-day [[year month day]]
  (str (pad4 year) "-" (pad2 month) "-" (pad2 day)))

(defn add-days
  "Move a local calendar day by n days. Invalid input returns nil."
  [day n]
  (when (and (parse-day day) (integer? n))
    (loop [[year month date] (parse-day day)
           remaining n]
      (cond
        (zero? remaining) (format-day [year month date])

        (pos? remaining)
        (let [limit (days-in-month year month)]
          (if (< date limit)
            (recur [year month (inc date)] (dec remaining))
            (if (< month 12)
              (recur [year (inc month) 1] (dec remaining))
              (recur [(inc year) 1 1] (dec remaining)))))

        :else
        (if (> date 1)
          (recur [year month (dec date)] (inc remaining))
          (if (> month 1)
            (let [previous-month (dec month)]
              (recur [year previous-month (days-in-month year previous-month)]
                     (inc remaining)))
            (recur [(dec year) 12 31] (inc remaining))))))))

(defn day-of-week
  "Return Monday=0 through Sunday=6 for a valid local day."
  [day]
  (when-let [[year month date] (parse-day day)]
    (let [year (if (< month 3) (dec year) year)
          month (if (< month 3) (+ month 12) month)
          century (quot year 100)
          year-of-century (mod year 100)
          h (mod (+ date
                    (quot (* 13 (inc month)) 5)
                    year-of-century
                    (quot year-of-century 4)
                    (quot century 4)
                    (* 5 century))
                 7)]
      (mod (+ h 5) 7))))

(defn valid-local-time?
  "Return true for a 24-hour HH:mm local clock label."
  [value]
  (and (string? value)
       (boolean (re-matches #"(?:[01]\d|2[0-3]):[0-5]\d" value))))

(defn ordered-local-times?
  "Return true for two valid HH:mm labels whose first is earlier than the second."
  [start end]
  (and (valid-local-time? start)
       (valid-local-time? end)
       (neg? (compare start end))))

(defn week-dates
  "Return Monday through Sunday of the local week containing day."
  [day]
  (when-let [weekday (day-of-week day)]
    (let [start (add-days day (- weekday))]
      (mapv #(add-days start %) (range 7)))))
