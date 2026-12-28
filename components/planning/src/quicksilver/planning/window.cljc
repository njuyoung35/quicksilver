(ns quicksilver.planning.window
  (:require [quicksilver.planning.schema :as schema]
            [quicksilver.proto.api :as proto]))

(defn- invalid-input [message value value-schema]
  (proto/err :qs/invalid-input message
             {:validation (schema/explain value-schema value)}))

(defn- instant-ms [instant]
  (inst-ms instant))

(defn- interval-minutes [[start end]]
  (quot (- (instant-ms end) (instant-ms start)) 60000))

(defn- clip [bounds interval]
  (let [[bound-start bound-end] bounds
        [start end] interval
        clipped-start (if (< (instant-ms start) (instant-ms bound-start))
                        bound-start
                        start)
        clipped-end (if (< (instant-ms bound-end) (instant-ms end))
                      bound-end
                      end)]
    (when (< (instant-ms clipped-start) (instant-ms clipped-end))
      [clipped-start clipped-end])))

(defn- sort-intervals [intervals]
  (vec (sort-by (fn [[start end]]
                  [(instant-ms start) (instant-ms end)])
                intervals)))

(defn- merge-intervals [intervals]
  (reduce (fn [merged [start end]]
            (if-let [[last-start last-end] (peek merged)]
              (if (<= (instant-ms start) (instant-ms last-end))
                (conj (pop merged)
                      [last-start
                       (if (< (instant-ms last-end) (instant-ms end))
                         end
                         last-end)])
                (conj merged [start end]))
              (conj merged [start end])))
          []
          intervals))

(defn- total-minutes [intervals]
  (reduce (fn [total interval]
            (+ total (interval-minutes interval)))
          0
          intervals))

(defn- subtract [bounds merged]
  (let [[bound-start bound-end] bounds]
    (loop [cursor bound-start
           remaining merged
           available []]
      (if-let [[start end] (first remaining)]
        (let [available (if (< (instant-ms cursor) (instant-ms start))
                          (conj available [cursor start])
                          available)
              next-cursor (if (< (instant-ms cursor) (instant-ms end))
                            end
                            cursor)]
          (recur next-cursor (rest remaining) available))
        (if (< (instant-ms cursor) (instant-ms bound-end))
          (conj available [cursor bound-end])
          available)))))

(defn- overlap-evidence [intervals]
  (let [interval-count (count intervals)]
    (vec
     (for [i (range interval-count)
           j (range (inc i) interval-count)
           :let [[a-start a-end] (nth intervals i)
                 [b-start b-end] (nth intervals j)
                 start (if (< (instant-ms a-start) (instant-ms b-start))
                         b-start
                         a-start)
                 end (if (< (instant-ms a-end) (instant-ms b-end))
                       a-end
                       b-end)]
           :when (< (instant-ms start) (instant-ms end))]
       {:window/a (nth intervals i)
        :window/b (nth intervals j)
        :window/intersection [start end]
        :window/minutes (interval-minutes [start end])}))))

(defn- longest-interval [intervals]
  (reduce (fn [best interval]
            (let [minutes (interval-minutes interval)]
              (if (or (nil? best) (> minutes (:window/minutes best)))
                {:window/interval interval
                 :window/minutes minutes}
                best)))
          nil
          intervals))

(defn- summarize-valid [bounds occupied]
  (let [clipped (->> occupied
                     (keep (fn [interval] (clip bounds interval)))
                     sort-intervals)
        merged (merge-intervals clipped)
        available (subtract bounds merged)
        occupied-raw-minutes (total-minutes clipped)
        occupied-minutes (total-minutes merged)]
    {:window/bounds bounds
     :window/available available
     :window/total-minutes (total-minutes available)
     :window/longest (longest-interval available)
     :window/occupied-raw-minutes occupied-raw-minutes
     :window/occupied-minutes occupied-minutes
     :window/occupied-overlap-minutes (- occupied-raw-minutes occupied-minutes)
     :window/overlaps (overlap-evidence clipped)}))

(defn available-windows
  "Return the ordered, half-open available intervals inside bounds after clipping,
   sorting, and unioning occupied intervals. Malformed or reversed intervals return
   the shared error envelope."
  [bounds occupied]
  (let [args [bounds occupied]
        error (schema/explain schema/window-input args)]
    (if error
      (invalid-input "Invalid window input" args schema/window-input)
      (:window/available (summarize-valid bounds occupied)))))

(defn summarize-windows
  "Return the window summary: available intervals, whole-minute totals, the longest
   contiguous interval (earliest on a tie), and occupancy overlap evidence."
  [bounds occupied]
  (let [args [bounds occupied]
        error (schema/explain schema/window-input args)]
    (if error
      (invalid-input "Invalid window input" args schema/window-input)
      (summarize-valid bounds occupied))))

(defn fit-window
  "Check whether one contiguous available interval can hold required-minutes. A fit
   uses the earliest fitting interval, not the sum of separate gaps."
  [bounds occupied required-minutes]
  (let [args [bounds occupied required-minutes]
        error (schema/explain schema/window-fit-input args)]
    (if error
      (invalid-input "Invalid window input" args schema/window-fit-input)
      (let [summary (summarize-valid bounds occupied)
            fit (some (fn [interval]
                        (when (>= (interval-minutes interval) required-minutes)
                          interval))
                      (:window/available summary))]
        {:window/state (if fit :fits :too-short)
         :window/required-minutes required-minutes
         :window/interval fit
         :window/summary summary}))))
