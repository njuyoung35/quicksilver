(ns quicksilver.store.api
  (:require [malli.core :as m]
            [quicksilver.store.db :as db]
            [quicksilver.store.entity :as entity]
            [quicksilver.store.evt :as evt-store]
            [quicksilver.store.evt-archive :as evt-archive]
            [quicksilver.store.export :as export]
            [quicksilver.store.nav :as nav]
            [quicksilver.store.schema :as schema]
            [quicksilver.store.ttt :as ttt]))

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

;; Raw input stays :any so normalization failures return the domain error envelope.
(m/=> create-anchor!
      [:function
       [:=> [:cat schema/conn :any] schema/anchor-result]
       [:=> [:cat schema/conn :any schema/entity-write-options] schema/anchor-result]])
(defn create-anchor!
  "Create an anchor and all optional :desigs atomically."
  ([conn input] (create-anchor! conn input {}))
  ([conn input options] (entity/create-anchor! conn input options)))

;; Raw input stays :any so normalization failures return the domain error envelope.
(m/=> add-desig!
      [:function
       [:=> [:cat schema/conn :any] schema/desig-result]
       [:=> [:cat schema/conn :any schema/entity-write-options] schema/desig-result]])
(defn add-desig!
  "Attach a designation to its :desig/target."
  ([conn input] (add-desig! conn input {}))
  ([conn input options] (entity/add-desig! conn input options)))

(m/=> retire-desig!
      [:function
       [:=> [:cat schema/conn :uuid] schema/desig-result]
       [:=> [:cat schema/conn :uuid schema/entity-write-options] schema/desig-result]])
(defn retire-desig!
  ([conn id] (retire-desig! conn id {}))
  ([conn id options] (entity/retire-desig! conn id options)))

(m/=> set-primary-desig! [:=> [:cat schema/conn :uuid] schema/desig-result])
(defn set-primary-desig! [conn id]
  (entity/set-primary-desig! conn id))

(m/=> archive-anchor!
      [:function
       [:=> [:cat schema/conn :uuid] schema/anchor-result]
       [:=> [:cat schema/conn :uuid schema/ttt-write-options] schema/anchor-result]])
(defn archive-anchor!
  ([conn id] (archive-anchor! conn id {}))
  ([conn id options] (entity/change-archive-status! conn id :archived options)))

(m/=> unarchive-anchor!
      [:function
       [:=> [:cat schema/conn :uuid] schema/anchor-result]
       [:=> [:cat schema/conn :uuid schema/ttt-write-options] schema/anchor-result]])
(defn unarchive-anchor!
  ([conn id] (unarchive-anchor! conn id {}))
  ([conn id options] (entity/change-archive-status! conn id :active options)))

(m/=> merge-anchor!
      [:function
       [:=> [:cat schema/conn :uuid :uuid] schema/anchor-result]
       [:=> [:cat schema/conn :uuid :uuid schema/entity-write-options] schema/anchor-result]])
(defn merge-anchor!
  "Merge active anchors by retiring the source's designations without changing their owner."
  ([conn source-id target-id] (merge-anchor! conn source-id target-id {}))
  ([conn source-id target-id options] (entity/merge-anchor! conn source-id target-id options)))

(m/=> get-anchor [:=> [:cat schema/conn-or-db :uuid] [:maybe schema/anchor]])
(defn get-anchor [conn-or-db id]
  (entity/get-anchor conn-or-db id))

(m/=> get-anchor-with-desigs [:=> [:cat schema/conn-or-db :uuid] [:maybe schema/anchor-with-desigs]])
(defn get-anchor-with-desigs
  "Read the named anchor's designations separately from those of its merged predecessors."
  [conn-or-db id]
  (entity/get-anchor-with-desigs conn-or-db id))

(m/=> list-anchors
      [:function
       [:=> [:cat schema/conn-or-db] [:vector schema/anchor]]
       [:=> [:cat schema/conn-or-db schema/list-anchors-options] [:vector schema/anchor]]])
(defn list-anchors
  ([conn-or-db] (entity/list-anchors conn-or-db))
  ([conn-or-db options] (entity/list-anchors conn-or-db options)))

(m/=> resolve-sign
      [:function
       [:=> [:cat schema/conn-or-db schema/sign] schema/resolve-result]
       [:=> [:cat schema/conn-or-db schema/sign schema/resolve-sign-options] schema/resolve-result]])
(defn resolve-sign
  ([conn-or-db sign] (entity/resolve-sign conn-or-db sign))
  ([conn-or-db sign options] (entity/resolve-sign conn-or-db sign options)))

(m/=> find-refs-for-anchor
      [:=> [:cat schema/conn-or-db schema/find-refs-options] schema/find-refs-result])
(defn find-refs-for-anchor
  "Return canonical and absorbed anchor mentions matched by derived log keys."
  [conn-or-db options]
  (entity/find-refs-for-anchor conn-or-db options))

(m/=> rebuild-mentions! [:=> [:cat schema/conn-or-db] schema/rebuild-mentions-result])
(defn rebuild-mentions! [conn-or-db]
  (db/rebuild-mentions! conn-or-db))

(m/=> get-ttt [:=> [:cat schema/conn-or-db :uuid] [:maybe schema/ttt-record]])
(defn get-ttt
  "Return the attached TTT record, including its derived deadline if scheduled."
  [conn-or-db target]
  (ttt/get-ttt conn-or-db target))

;; The planner checks raw command payloads so they can return domain errors.
(m/=> set-ttt!
      [:function
       [:=> [:cat schema/conn :uuid :any] schema/ttt-write-result]
       [:=> [:cat schema/conn :uuid :any schema/ttt-write-options] schema/ttt-write-result]])
(defn set-ttt!
  "Initialize or replace an anchor's TTT fact; sealed facts require an explicit transition."
  ([conn target input] (set-ttt! conn target input {}))
  ([conn target input options] (ttt/set-ttt! conn target input options)))

;; Keep the transition payload raw to return :qs/invalid-input on an invalid command.
(m/=> transition-ttt!
      [:function
       [:=> [:cat schema/conn :uuid :any] schema/ttt-write-result]
       [:=> [:cat schema/conn :uuid :any schema/ttt-write-options] schema/ttt-write-result]])
(defn transition-ttt!
  ([conn target input] (transition-ttt! conn target input {}))
  ([conn target input options] (ttt/transition-ttt! conn target input options)))

(m/=> touch-ttt!
      [:function
       [:=> [:cat schema/conn :uuid] schema/ttt-write-result]
       [:=> [:cat schema/conn :uuid schema/ttt-write-options] schema/ttt-write-result]])
(defn touch-ttt!
  ([conn target] (touch-ttt! conn target {}))
  ([conn target options] (ttt/touch-ttt! conn target options)))

(m/=> query-ttt-queue
      [:function
       [:=> [:cat schema/conn-or-db] [:vector schema/ttt-record]]
       [:=> [:cat schema/conn-or-db schema/ttt-queue-options] [:vector schema/ttt-record]]])
(defn query-ttt-queue
  "Read the global deadline queue, optionally bounded by inclusive :as-of and :limit."
  ([conn-or-db] (query-ttt-queue conn-or-db {}))
  ([conn-or-db options] (ttt/query-ttt-queue conn-or-db options)))

(m/=> run-ttt-tick! [:=> [:cat schema/conn schema/ttt-tick-options] schema/ttt-tick-report])
(defn run-ttt-tick!
  "Evaluate one hop per due schedule. Only :dry-run? false commits the plan."
  [conn options]
  (ttt/run-ttt-tick! conn options))

(m/=> recompute-due-at! [:=> [:cat schema/conn schema/ttt-rules-options] schema/due-recompute-report])
(defn recompute-due-at!
  "Refresh only differing derived deadlines under the supplied or built-in rules."
  [conn options]
  (ttt/recompute-due-at! conn options))

(m/=> collect-entity-facts
      [:=> [:cat schema/conn-or-db schema/collect-entity-facts-options] [:vector schema/entity-facts]])
(defn collect-entity-facts
  "Read inert EDN facts for an upper-layer projection, not the projection itself."
  [conn-or-db options]
  (ttt/collect-entity-facts conn-or-db options))

(m/=> append-evt!
      [:function
       [:=> [:cat schema/conn :any] schema/evt-append-result]
       [:=> [:cat schema/conn :any schema/evt-write-options] schema/evt-append-result]])
(defn append-evt!
  "Append one nonhuman event; repeated ids are idempotently skipped."
  ([conn input] (append-evt! conn input {}))
  ([conn input options] (evt-store/append-evt! conn input options)))

(m/=> append-evts!
      [:function
       [:=> [:cat schema/conn :any] schema/evt-append-result]
       [:=> [:cat schema/conn :any schema/evt-write-options] schema/evt-append-result]])
(defn append-evts!
  "Normalize and append a batch of event inputs or verified event records."
  ([conn inputs] (append-evts! conn inputs {}))
  ([conn inputs options] (evt-store/append-evts! conn inputs options)))

(m/=> get-evt [:=> [:cat schema/conn-or-db :uuid] [:maybe schema/evt]])
(defn get-evt [conn-or-db id]
  (evt-store/get-evt conn-or-db id))

(m/=> query-evts
      [:function
       [:=> [:cat schema/conn-or-db] [:vector schema/evt]]
       [:=> [:cat schema/conn-or-db schema/evt-query-options] [:vector schema/evt]]])
(defn query-evts
  ([conn-or-db] (evt-store/query-evts conn-or-db))
  ([conn-or-db options] (evt-store/query-evts conn-or-db options)))

(m/=> set-evt-pinned! [:=> [:cat schema/conn :uuid :boolean] schema/evt-pinned-result])
(defn set-evt-pinned! [conn id pinned?]
  (evt-store/set-evt-pinned! conn id pinned?))

(m/=> run-evt-gc!
      [:function
       [:=> [:cat schema/conn] schema/evt-gc-report]
       [:=> [:cat schema/conn schema/evt-gc-options] schema/evt-gc-report]])
(defn run-evt-gc!
  "Preview or apply event expiration after pin and Primary-reference protection."
  ([conn] (run-evt-gc! conn {}))
  ([conn options] (evt-store/run-evt-gc! conn options)))

(m/=> export-evt-archive!
      [:function
       [:=> [:cat schema/conn-or-db schema/path-like] schema/evt-archive-export-result]
       [:=> [:cat schema/conn-or-db schema/path-like schema/evt-archive-export-options]
        schema/evt-archive-export-result]])
(defn export-evt-archive!
  ([conn-or-db out-path] (export-evt-archive! conn-or-db out-path {}))
  ([conn-or-db out-path options]
   (evt-archive/export-evt-archive! conn-or-db out-path options)))

(m/=> verify-evt-archive!
      [:function
       [:=> [:cat schema/path-like] schema/evt-archive-verify-result]
       [:=> [:cat schema/path-like schema/evt-archive-verify-options]
        schema/evt-archive-verify-result]])
(defn verify-evt-archive!
  ([archive-path] (verify-evt-archive! archive-path {}))
  ([archive-path options]
   (evt-archive/verify-evt-archive! archive-path options)))

(m/=> import-evt-archive!
      [:function
       [:=> [:cat schema/conn schema/path-like] schema/evt-archive-import-result]
       [:=> [:cat schema/conn schema/path-like schema/evt-archive-verify-options]
        schema/evt-archive-import-result]])
(defn import-evt-archive!
  ([conn archive-path] (import-evt-archive! conn archive-path {}))
  ([conn archive-path options]
   (evt-archive/import-evt-archive! conn archive-path options)))

(def snapshot-schema schema/log-dump)

(m/=> export-snapshot [:=> [:cat schema/conn-or-db] schema/log-dump])
(defn export-snapshot
  "Return a bare v1 Primary snapshot in one consistent read view."
  [conn-or-db]
  (export/export-snapshot conn-or-db))

(m/=> export-snapshot-result [:=> [:cat schema/conn-or-db] schema/export-snapshot-result])
(defn export-snapshot-result
  "Return a v1 snapshot and its transaction ID from the same read view."
  [conn-or-db]
  (export/export-snapshot-result conn-or-db))

(m/=> export-all->edn! [:=> [:cat schema/conn-or-db schema/path-like] schema/export-edn-result])
(defn export-all->edn! [conn-or-db out-path]
  (export/export-all->edn! conn-or-db out-path))

(m/=> import-edn!
      [:function
       [:=> [:cat schema/conn schema/path-like] schema/import-edn-result]
       [:=> [:cat schema/conn schema/path-like schema/ttt-rules-options] schema/import-edn-result]])
(defn import-edn!
  ([conn in-path] (import-edn! conn in-path {}))
  ([conn in-path options] (export/import-edn! conn in-path options)))

(m/=> restore-edn-to-empty-dir!
      [:function
       [:=> [:cat schema/path-like schema/path-like] schema/backup-result]
       [:=> [:cat schema/path-like schema/path-like schema/backup-options] schema/backup-result]])
(defn restore-edn-to-empty-dir!
  "Verify an EDN backup and atomically publish it to a new or empty DB directory."
  ([in-path target-dir] (export/restore-edn-to-empty-dir! in-path target-dir {}))
  ([in-path target-dir options] (export/restore-edn-to-empty-dir! in-path target-dir options)))

(m/=> snapshots-equivalent? [:=> [:cat schema/log-dump schema/log-dump] :boolean])
(defn snapshots-equivalent?
  "Ignore :exported-at; compare everything else, treating absent v1 entity vectors as empty."
  [left right]
  (export/snapshots-equivalent? left right))

(m/=> drill-backup-edn!
      [:function
       [:=> [:cat schema/path-like] schema/backup-result]
       [:=> [:cat schema/path-like schema/backup-options] schema/backup-result]])
(defn drill-backup-edn!
  "Restore a backup into a temporary DB and compare its re-export with the input."
  ([in-path] (export/drill-backup-edn! in-path {}))
  ([in-path options] (export/drill-backup-edn! in-path options)))
