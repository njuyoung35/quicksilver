(ns quicksilver.log.id
  "Compatibility facade for the extracted quicksilver.id.api component."
  (:require [quicksilver.id.api :as id]))

(def migration-namespace-uuid id/migration-namespace-uuid)

(defn uuid-v7
  ([] (id/uuid-v7))
  ([timestamp-ms]
   (id/uuid-v7 timestamp-ms)))

(defn uuid-v5 [namespace-uuid text]
  (id/uuid-v5 namespace-uuid text))

(defn migration-id [source source-key]
  (id/migration-id source source-key))
