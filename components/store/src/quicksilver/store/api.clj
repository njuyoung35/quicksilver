(ns quicksilver.store.api
  (:require [malli.core :as m]
            [quicksilver.store.db :as db]
            [quicksilver.store.export :as export]))

(m/=> open-conn [:=> [:cat :any] :any])
(defn open-conn [dir]
  (db/open-conn dir))

(m/=> close-conn [:=> [:cat :any] :nil])
(defn close-conn [conn]
  (db/close-conn conn))

(m/=> tx-id [:=> [:cat :any] [:maybe :int]])
(defn tx-id [conn-or-db]
  (db/tx-id conn-or-db))

(m/=> stats
      [:=> [:cat :any]
       [:map [:logs :int] [:days :int] [:tx-id [:maybe :int]]]])
(defn stats [conn-or-db]
  (db/stats conn-or-db))

(m/=> append-log!
      [:function
       [:=> [:cat :any :any] :map]
       [:=> [:cat :any :any :any] :map]])
(defn append-log!
  ([conn entry] (db/append-log! conn entry))
  ([conn entry options] (db/append-log! conn entry options)))

(m/=> append-logs!
      [:function
       [:=> [:cat :any :any] :map]
       [:=> [:cat :any :any :any] :map]])
(defn append-logs!
  ([conn entries] (db/append-logs! conn entries))
  ([conn entries options] (db/append-logs! conn entries options)))

(m/=> set-day-focus! [:=> [:cat :any :any] :map])
(defn set-day-focus! [conn input]
  (db/set-day-focus! conn input))

(m/=> get-day-view
      [:function
       [:=> [:cat :any :string] :map]
       [:=> [:cat :any :string :any] :map]])
(defn get-day-view
  ([conn-or-db day] (db/get-day-view conn-or-db day))
  ([conn-or-db day options] (db/get-day-view conn-or-db day options)))

(m/=> query-logs
      [:function
       [:=> [:cat :any] [:vector :map]]
       [:=> [:cat :any :any] [:vector :map]]])
(defn query-logs
  ([conn-or-db] (db/query-logs conn-or-db))
  ([conn-or-db options] (db/query-logs conn-or-db options)))

(m/=> inspect-props [:=> [:cat :any] :map])
(defn inspect-props [conn-or-db]
  (db/inspect-props conn-or-db))

(m/=> export-day->md!
      [:function
       [:=> [:cat :any :string :any] :map]
       [:=> [:cat :any :string :any :any] :map]])
(defn export-day->md!
  ([conn-or-db day out-path] (export/export-day->md! conn-or-db day out-path))
  ([conn-or-db day out-path options] (export/export-day->md! conn-or-db day out-path options)))

(m/=> export-all->edn! [:=> [:cat :any :any] :map])
(defn export-all->edn! [conn-or-db out-path]
  (export/export-all->edn! conn-or-db out-path))

(m/=> import-edn! [:=> [:cat :any :any] :map])
(defn import-edn! [conn in-path]
  (export/import-edn! conn in-path))
