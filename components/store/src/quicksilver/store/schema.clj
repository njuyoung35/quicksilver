(ns quicksilver.store.schema
  (:require [datalevin.core :as d]
            [malli.core :as m]
            [malli.error :as me]
            [quicksilver.entity.api :as entity]
            [quicksilver.evt.api :as evt]
            [quicksilver.log.api :as log]
            [quicksilver.proto.api :as proto]
            [quicksilver.ttt.api :as ttt])
  (:import [java.io File]
           [java.nio.file Path]))

(def datalevin-schema
  {:log/id {:db/valueType :db.type/uuid
            :db/unique :db.unique/identity}
   :log/at {:db/valueType :db.type/instant}
   :log/sys-at {:db/valueType :db.type/instant}
   :log/tz {:db/valueType :db.type/string}
   :log/day {:db/valueType :db.type/string}
   :log/kind {:db/valueType :db.type/keyword}
   :log/body {:db/valueType :db.type/string
              :db/fulltext true}
   :log/tags {:db/valueType :db.type/keyword
              :db/cardinality :db.cardinality/many}
   :log/mention-keys {:db/valueType :db.type/string
                      :db/cardinality :db.cardinality/many}
   :log/props {}
   :day/key {:db/valueType :db.type/string
             :db/unique :db.unique/identity}
   :day/focus {:db/valueType :db.type/string}
   :day/updated-at {:db/valueType :db.type/instant}
   :day/tz {:db/valueType :db.type/string}
   :day/props {}
   :anchor/id {:db/valueType :db.type/uuid
               :db/unique :db.unique/identity}
   :anchor/status {:db/valueType :db.type/keyword}
   :anchor/created-at {:db/valueType :db.type/instant}
   :anchor/updated-at {:db/valueType :db.type/instant}
   :anchor/merged-into {:db/valueType :db.type/uuid}
   ;; A scalar EDN set preserves the distinction between absent and empty tags.
   :anchor/tags {}
   :anchor/props {}
   :desig/id {:db/valueType :db.type/uuid
              :db/unique :db.unique/identity}
   :desig/target {:db/valueType :db.type/uuid}
   :desig/scheme {:db/valueType :db.type/keyword}
   :desig/value {:db/valueType :db.type/string
                 :db/fulltext true}
   :desig/norm {:db/valueType :db.type/string}
   :desig/primary? {:db/valueType :db.type/boolean}
   :desig/valid-from {:db/valueType :db.type/instant}
   :desig/retired-at {:db/valueType :db.type/instant}
   :desig/props {}
   :desig/unique-key {:db/valueType :db.type/string
                      :db/unique :db.unique/value}
   :ttt/state {:db/valueType :db.type/keyword}
   :ttt/rule {:db/valueType :db.type/keyword}
   :ttt/entered-at {:db/valueType :db.type/instant}
   :ttt/touched-at {:db/valueType :db.type/instant}
   :ttt/until {:db/valueType :db.type/instant}
   :ttt/due-at {:db/valueType :db.type/instant}
   :ttt/props {}
   :evt/id {:db/valueType :db.type/uuid
            :db/unique :db.unique/identity}
   :evt/at {:db/valueType :db.type/instant}
   :evt/sys-at {:db/valueType :db.type/instant}
   :evt/kind {:db/valueType :db.type/keyword}
   :evt/source {:db/valueType :db.type/string}
   :evt/summary {:db/valueType :db.type/string
                 :db/fulltext true}
   :evt/refs {:db/valueType :db.type/uuid
              :db/cardinality :db.cardinality/many}
   :evt/run {:db/valueType :db.type/uuid}
   :evt/pinned? {:db/valueType :db.type/boolean}
   :evt/props {}})

(def day-key proto/iso-day)

(def path-like
  [:or
   :string
   [:fn {:error/message "expected a string, java.io.File, or java.nio.file.Path"}
    (fn [value]
      (or (instance? File value)
          (instance? Path value)))]])

(def conn
  [:fn {:error/message "expected a Datalevin connection"} d/conn?])

(defn- conn-or-db? [value]
  (or (d/conn? value)
      (d/db? value)))

(def conn-or-db
  [:fn {:error/message "expected a Datalevin connection or database"} conn-or-db?])

(def write-options
  [:map
   [:now {:optional true} inst?]
   [:zone-id {:optional true} [:string {:min 1}]]])

(def day-view-options
  [:map
   [:zone-id {:optional true} [:string {:min 1}]]
   [:include-retroactive? {:optional true} :boolean]])

(def query-logs-options
  [:map
   [:axis {:optional true} [:enum :valid :recorded]]
   [:from {:optional true} inst?]
   [:to {:optional true} inst?]
   [:tags {:optional true} [:set :keyword]]
   [:text {:optional true} [:string {:min 1}]]
   [:prop-filter {:optional true} [:or [:map-of :keyword :any] fn?]]
   [:limit {:optional true} [:int {:min 1}]]])

(def list-anchors-options
  [:map {:closed true}
   [:status {:optional true} [:maybe [:enum :all :active :archived :merged]]]
   [:tag {:optional true} [:maybe :keyword]]
   [:limit {:optional true} [:maybe [:int {:min 1}]]]])

(def export-day-options
  [:map
   [:zone-id {:optional true} [:string {:min 1}]]])

(def day-input
  [:map
   [:day/key day-key]
   [:day/focus {:optional true} [:maybe :string]]
   [:day/tz {:optional true} [:maybe :string]]
   [:now {:optional true} [:maybe inst?]]])

(def day-entity
  [:map
   [:day/key day-key]
   [:day/focus {:optional true} :string]
   [:day/updated-at inst?]
   [:day/tz [:string {:min 1}]]
   [:day/props {:optional true} proto/props-schema]])

(def stored-log-entry log/log-entry)

(def error-envelope
  [:map
   [:ok [:= false]]
   [:error [:map
            [:code [:enum :qs/invalid-input :qs/unauthorized :qs/not-found :qs/conflict :qs/internal]]
            [:message :string]
            [:details :map]]]])

(def stats
  [:map
   [:logs nat-int?]
   [:days nat-int?]
   [:tx-id :int]])

(def append-result
  [:or
   [:map
    [:ok [:= true]]
    [:data [:map
            [:inserted nat-int?]
            [:skipped nat-int?]
            [:entries [:vector stored-log-entry]]]]
    [:meta [:map [:tx-id :int]]]]
   error-envelope])

(def set-day-focus-result
  [:or
   [:map
    [:ok [:= true]]
    [:data day-entity]
    [:meta [:map [:tx-id :int]]]]
   error-envelope])

(def day-view
  [:map
   [:day day-key]
   [:zone-id [:string {:min 1}]]
   [:focus [:maybe :string]]
   [:day-entity [:maybe day-entity]]
   [:entries [:vector stored-log-entry]]
   [:checkpoints [:vector stored-log-entry]]
   [:retroactive-recorded [:vector stored-log-entry]]])

(def prop-summary proto/prop-summary)

(def export-day-result
  [:map
   [:ok [:= true]]
   [:data [:map
           [:path :string]
           [:day day-key]]]
   [:meta [:map [:tx-id :int]]]])

(def export-edn-result
  [:map
   [:ok [:= true]]
   [:data [:map
           [:path :string]
           [:logs nat-int?]
           [:days nat-int?]]]
   [:meta [:map [:tx-id :int]]]])

(def import-edn-result
  [:or
   [:map
    [:ok [:= true]]
    [:data [:map
            [:logs [:map
                    [:inserted nat-int?]
                    [:skipped nat-int?]]]
            [:days [:map [:restored nat-int?]]]]]
    [:meta [:map [:tx-id :int]]]]
   error-envelope])

(def log-dump
  [:map
   [:version [:= 1]]
   [:exported-at inst?]
   [:logs [:vector stored-log-entry]]
   [:days [:vector day-entity]]
   [:anchors {:optional true} [:vector entity/anchor]]
   [:desigs {:optional true} [:vector entity/desig]]
   [:ttts {:optional true} [:vector ttt/ttt-fact]]])

(def entity-write-options
  [:map {:closed true}
   [:now {:optional true} proto/timestamp]])

(def anchor entity/anchor)
(def desig entity/desig)
(def anchor-result (proto/result-envelope anchor [:map [:tx-id :int]]))
(def desig-result (proto/result-envelope desig [:map [:tx-id :int]]))

(def anchor-with-desigs
  [:map
   [:anchor anchor]
   [:desigs [:vector desig]]
   [:absorbed-desigs [:vector desig]]])

(def sign [:or :uuid :string])
(def resolve-sign-options
  [:map {:closed true}
   [:scheme {:optional true} [:maybe entity/desig-scheme]]])
(def resolve-result [:or entity/resolve-result proto/error-envelope])

(def find-refs-options
  [:map {:closed true}
   [:sign {:optional true} [:maybe sign]]
   [:id {:optional true} [:maybe :uuid]]
   [:scheme {:optional true} [:maybe entity/desig-scheme]]
   [:day {:optional true} [:maybe day-key]]
   [:limit {:optional true} [:maybe [:int {:min 1}]]]
   [:include-absorbed? {:optional true} [:maybe :boolean]]])

(def find-refs-data
  [:map
   [:resolution entity/resolve-result]
   [:keys [:vector :string]]
   [:logs [:vector stored-log-entry]]
   [:count nat-int?]])

(def find-refs-result
  [:or find-refs-data proto/error-envelope])

(def rebuild-mentions-result
  [:map
   [:scanned nat-int?]
   [:updated nat-int?]])

(def ttt-write-options
  [:map {:closed true}
   [:now {:optional true} proto/timestamp]
   [:rules {:optional true} ttt/ttt-rule-set]])

(def ttt-rules-options
  [:map {:closed true}
   [:rules {:optional true} ttt/ttt-rule-set]])

(def ttt-record ttt/ttt-record)
(def ttt-write-result (proto/result-envelope ttt-record [:map [:tx-id :int]]))

(def ttt-queue-options
  [:map {:closed true}
   [:as-of {:optional true} proto/timestamp]
   [:limit {:optional true} pos-int?]])

(def ttt-tick-options
  [:map {:closed true}
   [:now {:optional true} proto/timestamp]
   [:rules {:optional true} ttt/ttt-rule-set]
   [:dry-run? {:optional true} :boolean]
   [:limit {:optional true} pos-int?]])

(def ttt-tick-report
  [:map {:closed true}
   [:mode [:enum :dry-run :apply]]
   [:now proto/timestamp]
   [:checked nat-int?]
   [:transitioned nat-int?]
   [:extended nat-int?]
   [:items [:vector ttt/janitor-item]]
   [:evt-id {:optional true} :uuid]])

(def due-recompute-report
  [:map {:closed true}
   [:scanned nat-int?]
   [:updated nat-int?]])

(def collect-entity-facts-options
  [:map {:closed true}
   [:now {:optional true} proto/timestamp]
   [:include-archived? {:optional true} :boolean]])

;; This value boundary deliberately does not import any Horizon contract.
(def entity-facts
  [:map {:closed true}
   [:entity/id :uuid]
   [:ttt/state ttt/ttt-state]
   [:ttt/entered-at proto/timestamp]
   [:ttt/touched-at proto/timestamp]
   [:ttt/rule {:optional true} :keyword]
   [:ttt/until {:optional true} proto/timestamp]
   [:ttt/due-at {:optional true} proto/timestamp]
   [:facts/tags proto/tags]
   [:facts/last-mention-at {:optional true} proto/timestamp]
   [:facts/mention-count-30d nat-int?]
   [:facts/display-sign proto/non-blank-string]])

(def evt evt/evt)
(def evt-write-options
  [:map {:closed true}
   [:now {:optional true} proto/timestamp]
   [:new-id {:optional true} [:or :uuid fn?]]])

(def evt-append-data
  [:map
   [:inserted nat-int?]
   [:skipped nat-int?]
   [:events [:vector evt]]])

(def evt-append-result
  (proto/result-envelope evt-append-data [:map [:tx-id :int]]))

(def evt-pinned-result
  (proto/result-envelope evt [:map [:tx-id :int]]))

(def evt-query-options
  [:map {:closed true}
   [:kind {:optional true} evt/evt-kind]
   [:kind-ns {:optional true} [:or :keyword proto/non-blank-string]]
   [:source {:optional true} proto/non-blank-string]
   [:ref {:optional true} :uuid]
   [:run {:optional true} :uuid]
   [:pinned? {:optional true} :boolean]
   [:from {:optional true} proto/timestamp]
   [:to {:optional true} proto/timestamp]
   [:limit {:optional true} pos-int?]])

(def evt-gc-options
  [:map {:closed true}
   [:now {:optional true} proto/timestamp]
   [:policy {:optional true} evt/evt-policy-table]
   [:dry-run? {:optional true} :boolean]
   [:allow-purge-archived? {:optional true} :boolean]])

(def evt-gc-report
  [:map {:closed true}
   [:mode [:enum :dry-run :apply]]
   [:now proto/timestamp]
   [:scanned nat-int?]
   [:keep-count nat-int?]
   [:protected-by-pin nat-int?]
   [:protected-by-ref nat-int?]
   [:archive-required nat-int?]
   [:delete-ids [:vector :uuid]]
   [:deleted nat-int?]
   [:items [:vector evt/evt-gc-item]]])

(def evt-archive-filter
  [:map {:closed true}
   [:kinds {:optional true} [:vector evt/evt-kind]]
   [:kind-ns {:optional true} :keyword]
   [:from {:optional true} proto/timestamp]
   [:to {:optional true} proto/timestamp]])

(def evt-archive
  [:map {:closed true}
   [:version [:= 1]]
   [:format [:= :quicksilver/evt-archive]]
   [:exported-at proto/timestamp]
   [:filter evt-archive-filter]
   [:count nat-int?]
   [:events [:vector evt]]])

(def evt-archive-export-options
  [:map {:closed true}
   [:now {:optional true} proto/timestamp]
   [:kinds {:optional true} [:seqable evt/evt-kind]]
   [:kind-ns {:optional true} [:or :keyword proto/non-blank-string]]
   [:from {:optional true} proto/timestamp]
   [:to {:optional true} proto/timestamp]
   [:force? {:optional true} :boolean]])

(def evt-archive-verify-options
  [:map {:closed true}
   [:require-checksum? {:optional true} :boolean]])

(def evt-archive-export-result
  (proto/result-envelope
   [:map {:closed true}
    [:path :string]
    [:count nat-int?]
    [:sha256 [:re #"^[0-9a-f]{64}$"]]]
   [:map [:tx-id :int]]))

(def evt-archive-verify-result
  (proto/result-envelope
   [:map {:closed true}
    [:archive evt-archive]
    [:sha256 [:re #"^[0-9a-f]{64}$"]]]))

(def evt-archive-import-result
  (proto/result-envelope
   [:map {:closed true}
    [:inserted nat-int?]
    [:skipped nat-int?]
    [:count nat-int?]
    [:sha256 [:re #"^[0-9a-f]{64}$"]]]
   [:map [:tx-id :int]]))

(def export-snapshot-result
  [:map
   [:ok [:= true]]
   [:data log-dump]
   [:meta [:map [:tx-id :int]]]])

(def backup-options
  [:map
   [:require-checksum? {:optional true} :boolean]
   [:rules {:optional true} ttt/ttt-rule-set]])

(def backup-result
  [:or
   [:map
    [:ok [:= true]]
    [:data [:map
            [:logs nat-int?]
            [:days nat-int?]
            [:sha256 [:re #"^[0-9a-f]{64}$"]]]]
    [:meta [:map [:tx-id :int]]]]
   error-envelope])

(def ^:private day-input-validator (m/validator day-input))
(def ^:private day-input-explainer (m/explainer day-input))
(def ^:private query-options-validator (m/validator query-logs-options))
(def ^:private query-options-explainer (m/explainer query-logs-options))
(def ^:private log-dump-validator (m/validator log-dump))
(def ^:private log-dump-explainer (m/explainer log-dump))
(def ^:private evt-archive-validator (m/validator evt-archive))
(def ^:private evt-archive-explainer (m/explainer evt-archive))

(defn valid-day-input? [input]
  (day-input-validator input))

(defn explain-day-input [input]
  (some-> (day-input-explainer input) me/humanize))

(defn valid-query-options? [options]
  (query-options-validator options))

(defn explain-query-options [options]
  (some-> (query-options-explainer options) me/humanize))

(defn valid-log-dump? [dump]
  (log-dump-validator dump))

(defn explain-log-dump [dump]
  (some-> (log-dump-explainer dump) me/humanize))

(defn valid-evt-archive? [archive]
  (evt-archive-validator archive))

(defn explain-evt-archive [archive]
  (some-> (evt-archive-explainer archive) me/humanize))
