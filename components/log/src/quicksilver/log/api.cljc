(ns quicksilver.log.api
  (:require [quicksilver.log.core :as core]
            [quicksilver.log.format :as fmt]
            [quicksilver.log.id :as id]
            [quicksilver.log.schema :as schema]))

(def LogKind schema/LogKind)
(def LogEntryInput schema/LogEntryInput)
(def LogEntry schema/LogEntry)
(def migration-namespace-uuid id/migration-namespace-uuid)

(defn validate-input [input]
  (schema/validate-input input))

(defn explain-input [input]
  (schema/explain-input input))

(defn uuid-v7
  ([] (id/uuid-v7))
  ([timestamp-ms] (id/uuid-v7 timestamp-ms)))

(defn uuid-v5 [namespace-uuid name-string]
  (id/uuid-v5 namespace-uuid name-string))

(defn migration-id [source source-key]
  (id/migration-id source source-key))

(defn valid-zone-id? [zone-id]
  (core/valid-zone-id? zone-id))

(defn instant->day [instant zone-id]
  (core/instant->day instant zone-id))

(defn normalize-entry
  "Normalize a log. :now and :zone-id can be injected; only backup restore opts into :preserve-sys-at?."
  ([entry] (core/normalize-entry entry))
  ([entry options] (core/normalize-entry entry options)))

(defn sort-timeline [entries]
  (core/sort-timeline entries))

(defn summarize-prop-keys
  "Return {:count n :types {type n}} for each observed property key."
  [entries]
  (core/summarize-prop-keys entries))

(defn retroactive? [entry]
  (fmt/retroactive? entry))

(defn day->view-model
  "Build EDN for a body-local day. The view's :zone-id only affects zone annotations."
  ([day entries] (fmt/day->view-model day entries))
  ([day entries options] (fmt/day->view-model day entries options)))

(defn render-md [view-model]
  (fmt/render-md view-model))

(defn format-day->md
  ([day entries] (fmt/format-day->md day entries))
  ([day entries options] (fmt/format-day->md day entries options)))
