(ns qs.revision.message
  "Commit message and operation-id helpers. Pure."
  (:require [clojure.string :as str]))

(def max-message-length 2000)
(def operation-trailer "QS-Operation-Id")

(defn valid-message? [value]
  (and (string? value)
       (not (str/blank? value))
       (<= (count value) max-message-length)
       (not (str/includes? value "\u0000"))))

(defn with-operation-id [message operation-id]
  (str message "\n\n" operation-trailer ": " operation-id))

(defn operation-id-of [message]
  (when (string? message)
    (when-let [[_ id] (re-find (re-pattern (str operation-trailer ": ([0-9a-fA-F-]{36})"))
                               message)]
      (str/lower-case id))))

(defn- count-part [n singular past]
  (when (pos? n)
    (str past " " n " " singular (when (> n 1) "s"))))

(defn summary
  "A short, deterministic message from a vector of change maps."
  [changes]
  (let [counts (frequencies (map :status changes))
        added (:added counts 0)
        modified (:modified counts 0)
        deleted (:deleted counts 0)
        renamed (:renamed counts 0)
        parts (remove nil? [(count-part added "page" "Create")
                            (count-part modified "page" "Update")
                            (count-part deleted "page" "Delete")
                            (count-part renamed "page" "Rename")])]
    (if (seq parts)
      (str/join ", " parts)
      "Snapshot")))
