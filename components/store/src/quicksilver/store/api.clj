(ns quicksilver.store.api
  (:require [malli.core :as m]
            [quicksilver.store.db :as db]
            [quicksilver.store.export :as export]
            [quicksilver.store.nav :as nav]
            [quicksilver.store.schema :as schema]))

(m/=> open-conn [:=> [:cat schema/path-like] schema/conn])
(defn open-conn [dir]
  (db/open-conn dir))

(m/=> close-conn [:=> [:cat schema/conn] :nil])
(defn close-conn [conn]
  (db/close-conn conn))

(m/=> tx-id [:=> [:cat schema/conn-or-db] :int])
(defn tx-id [conn-or-db]
  (db/tx-id conn-or-db))

(m/=> stats [:=> [:cat schema/conn-or-db] schema/stats])
(defn stats [conn-or-db]
  (db/stats conn-or-db))

;; Raw payloads stay :any so invalid input can return the domain error envelope.
(m/=> append-log!
      [:function
       [:=> [:cat schema/conn :any] schema/append-result]
       [:=> [:cat schema/conn :any schema/write-options] schema/append-result]])
(defn append-log!
  ([conn entry] (db/append-log! conn entry))
  ([conn entry options] (db/append-log! conn entry options)))

;; Raw payloads stay :any so invalid input can return the domain error envelope.
(m/=> append-logs!
      [:function
       [:=> [:cat schema/conn :any] schema/append-result]
       [:=> [:cat schema/conn :any schema/write-options] schema/append-result]])
(defn append-logs!
  ([conn entries] (db/append-logs! conn entries))
  ([conn entries options] (db/append-logs! conn entries options)))

;; Raw payload stays :any so invalid input can return the domain error envelope.
(m/=> set-day-focus! [:=> [:cat schema/conn :any] schema/set-day-focus-result])
(defn set-day-focus! [conn input]
  (db/set-day-focus! conn input))

(m/=> get-day-view
      [:function
       [:=> [:cat schema/conn-or-db schema/day-key] schema/day-view]
       [:=> [:cat schema/conn-or-db schema/day-key schema/day-view-options] schema/day-view]])
(defn get-day-view
  ([conn-or-db day] (db/get-day-view conn-or-db day))
  ([conn-or-db day options] (db/get-day-view conn-or-db day options)))

(m/=> query-logs
      [:function
       [:=> [:cat schema/conn-or-db] [:vector schema/stored-log-entry]]
       [:=> [:cat schema/conn-or-db schema/query-logs-options] [:vector schema/stored-log-entry]]])
(defn query-logs
  ([conn-or-db] (db/query-logs conn-or-db))
  ([conn-or-db options] (db/query-logs conn-or-db options)))

(m/=> inspect-props [:=> [:cat schema/conn-or-db] schema/prop-summary])
(defn inspect-props [conn-or-db]
  (db/inspect-props conn-or-db))

(m/=> navigable
      [:=> [:cat schema/conn-or-db
            [:or schema/stats schema/stored-log-entry schema/day-view schema/prop-summary]]
       [:or schema/stats schema/stored-log-entry schema/day-view schema/prop-summary]])
(defn navigable
  "Return a domain result with clojure.core.protocols/nav drilldown metadata."
  [conn-or-db value]
  (nav/navigable conn-or-db value))

(m/=> export-day->md!
      [:function
       [:=> [:cat schema/conn-or-db schema/day-key schema/path-like] schema/export-day-result]
       [:=> [:cat schema/conn-or-db schema/day-key schema/path-like schema/export-day-options]
        schema/export-day-result]])
(defn export-day->md!
  ([conn-or-db day out-path] (export/export-day->md! conn-or-db day out-path))
  ([conn-or-db day out-path options] (export/export-day->md! conn-or-db day out-path options)))

(m/=> export-all->edn! [:=> [:cat schema/conn-or-db schema/path-like] schema/export-edn-result])
(defn export-all->edn! [conn-or-db out-path]
  (export/export-all->edn! conn-or-db out-path))

(m/=> import-edn! [:=> [:cat schema/conn schema/path-like] schema/import-edn-result])
(defn import-edn! [conn in-path]
  (export/import-edn! conn in-path))
