(ns quicksilver.server.schema
  (:require [clojure.string :as str]
            [integrant.core :as ig]
            [malli.core :as m]
            [malli.error :as me]
            [quicksilver.entity.api :as entity]
            [quicksilver.horizon.api :as horizon]
            [quicksilver.log.api :as log]
            [quicksilver.proto.api :as proto]
            [quicksilver.store.api :as store]
            [quicksilver.ttt.api :as ttt])
  (:import [java.time LocalDate]
           [java.time.format DateTimeParseException]
           [org.httpkit.server HttpServer]))

(def day-key
  [:and
   [:re #"^\d{4}-\d{2}-\d{2}$"]
   [:fn {:error/message "expected a valid calendar date"}
    (fn [value]
      (and (string? value)
           (try
             (LocalDate/parse value)
             true
             (catch DateTimeParseException _ false))))]])

(def zone-id
  [:fn {:error/message "expected a valid IANA time zone id"} log/valid-zone-id?])

(defn- store-connection? [value]
  (and (instance? clojure.lang.IDeref value)
       (some? @value)))

(def store-connection
  [:fn {:error/message "expected an open Datalevin connection"} store-connection?])

(def auth-role
  "Roles understood by the bearer token gateway."
  [:enum :read :append :admin])

(def auth-mode
  [:enum :enabled :disabled])

(def auth-nonblank-string
  [:and
   :string
   [:fn {:error/message "expected a non-blank string"}
    (fn [value]
      (and (string? value) (not (str/blank? value))))]])

(def auth-token-entry
  [:and
   [:map {:closed true}
    [:token/id auth-nonblank-string]
    [:token/role auth-role]
    [:token/secret {:optional true} auth-nonblank-string]
    [:token/sha256 {:optional true} [:re #"\A[0-9a-f]{64}\z"]]]
   [:fn {:error/message "exactly one of :token/secret or :token/sha256 is required"}
    (fn [entry]
      (not= (contains? entry :token/secret)
            (contains? entry :token/sha256)))]])

(def ^:private unique-token-ids
  [:fn {:error/message "token ids must be unique"}
   (fn [entries]
     (and (vector? entries)
          (= (count entries) (count (distinct (map :token/id entries))))))])

(def auth-token-config
  [:and [:vector {:min 1} auth-token-entry] unique-token-ids])

(def ^:private sha256-digest?
  [:fn {:error/message "expected a 32-byte SHA-256 digest"}
   (fn [value]
     (and (bytes? value)
          (= 32 (alength ^bytes value))))])

(def auth-runtime-entry
  [:map {:closed true}
   [:token/id auth-nonblank-string]
   [:token/role auth-role]
   [:token/digest sha256-digest?]])

(def auth-runtime
  [:and
   [:map {:closed true}
    [:auth/mode auth-mode]
    [:auth/entries [:and [:vector auth-runtime-entry] unique-token-ids]]]
   [:fn {:error/message "auth entries must match the auth mode"}
    (fn [runtime]
      (if (= :enabled (:auth/mode runtime))
        (boolean (seq (:auth/entries runtime)))
        (empty? (:auth/entries runtime))))]])

(def auth-source-config
  [:or
   [:map {:closed true} [:tokens auth-token-config]]
   [:map {:closed true} [:tokens-file auth-nonblank-string]]
   [:map {:closed true} [:tokens-edn :string]]])

(def auth-input
  [:or
   auth-runtime
   auth-token-config
   auth-source-config])

(def ring-handler-fn
  [:fn {:error/message "expected a Ring handler function"} fn?])

(def http-server
  [:fn {:error/message "expected a running http-kit server"}
   (fn [value] (instance? HttpServer value))])

(def http-component
  [:map
   [:server http-server]
   [:host [:string {:min 1}]]
   [:port [:int {:min 0 :max 65535}]]])

(def system-handle
  [:map
   [:qs.server/store store-connection]
   [:qs.server/handler ring-handler-fn]
   [:qs.server/http http-component]])

(def server-config
  [:map
   [:db-path [:string {:min 1}]]
   [:host [:string {:min 1}]]
   [:port [:int {:min 0 :max 65535}]]
   [:auth {:optional true} [:maybe auth-input]]])

(def config-overrides
  [:map
   [:db-path {:optional true} [:string {:min 1}]]
   [:host {:optional true} [:string {:min 1}]]
   [:port {:optional true} [:int {:min 0 :max 65535}]]
   [:auth {:optional true} [:maybe auth-input]]])

(def integrant-ref
  [:fn {:error/message "expected an Integrant reference"} ig/ref?])

(def integrant-config
  [:map
   [:qs.server/store [:map
                      [:db-path [:string {:min 1}]]]]
   [:qs.server/handler [:map
                        [:conn integrant-ref]
                        [:auth [:maybe auth-runtime]]]]
   [:qs.server/http [:map
                     [:handler integrant-ref]
                     [:host [:string {:min 1}]]
                     [:port [:int {:min 0 :max 65535}]]]]])

(def error-envelope
  [:map
   [:ok [:= false]]
   [:error [:map
            [:code [:enum :qs/invalid-input :qs/unauthorized :qs/not-found :qs/conflict
                    :qs/internal-error]]
            [:message :string]
            [:details :map]]]])

(defn- success-envelope [data-schema]
  [:map
   [:ok [:= true]]
   [:data data-schema]
   [:meta [:map [:tx-id :int]]]])

(def health-data
  [:map
   [:status [:= :ok]]
   [:auth/mode auth-mode]])

(def whoami-data
  [:map
   [:auth/mode auth-mode]
   [:token/id [:maybe auth-nonblank-string]]
   [:token/role [:maybe auth-role]]])

(def stats-data
  [:map
   [:logs nat-int?]
   [:days nat-int?]])

(def day-entity
  [:map
   [:day/key day-key]
   [:day/focus {:optional true} :string]
   [:day/updated-at inst?]
   [:day/tz [:string {:min 1}]]])

(def stored-log-entry log/log-entry)

(def day-view
  [:map
   [:day day-key]
   [:zone-id zone-id]
   [:focus [:maybe :string]]
   [:day-entity [:maybe day-entity]]
   [:entries [:vector stored-log-entry]]
   [:checkpoints [:vector stored-log-entry]]
   [:retroactive-recorded [:vector stored-log-entry]]])

(def prop-summary
  [:map-of :keyword
   [:map
    [:count pos-int?]
    [:types [:map-of :keyword pos-int?]]]])

(def append-data
  [:map
   [:inserted nat-int?]
   [:skipped nat-int?]
   [:entries [:vector stored-log-entry]]])

(def anchor-with-desigs
  [:map
   [:anchor entity/anchor]
   [:desigs [:vector entity/desig]]
   [:absorbed-desigs [:vector entity/desig]]])

(def refs-data
  [:map
   [:resolution entity/resolve-result]
   [:keys [:vector :string]]
   [:logs [:vector stored-log-entry]]
   [:count nat-int?]])

(def rebuild-mentions-data
  [:map
   [:scanned nat-int?]
   [:updated nat-int?]])

(def horizon-data
  [:map {:closed true}
   [:lens [:map {:closed true}
           [:lens/id [:enum :lens/work :lens/review :lens/all]]
           [:lens/desc proto/non-blank-string]]]
   [:as-of inst?]
   [:summary horizon/horizon-summary]
   [:items [:vector horizon/projected-entity]]])

(def ttt-queue-data
  [:map {:closed true}
   [:as-of inst?]
   [:items [:vector ttt/ttt-record]]
   [:count nat-int?]])

(def ttt-tick-report
  [:map {:closed true}
   [:mode [:enum :dry-run :apply]]
   [:now inst?]
   [:checked nat-int?]
   [:transitioned nat-int?]
   [:extended nat-int?]
   [:items [:vector ttt/janitor-item]]
   [:evt-id {:optional true} :uuid]])

(def evt-kind
  [:fn {:error/message "must be a namespace-qualified keyword"}
   (fn [value]
     (and (keyword? value)
          (some? (namespace value))))])

(def evt
  [:map {:closed true}
   [:evt/id :uuid]
   [:evt/at proto/timestamp]
   [:evt/sys-at proto/timestamp]
   [:evt/kind evt-kind]
   [:evt/source proto/non-blank-string]
   [:evt/summary proto/non-blank-string]
   [:evt/refs {:optional true} [:set :uuid]]
   [:evt/run {:optional true} :uuid]
   [:evt/pinned? {:optional true} :boolean]
   [:evt/props {:optional true} proto/props-schema]])

(def evt-list-data
  [:map {:closed true}
   [:events [:vector evt]]
   [:count nat-int?]])

(def evt-append-data
  [:map {:closed true}
   [:inserted nat-int?]
   [:skipped nat-int?]
   [:events [:vector evt]]])

(def evt-gc-item
  [:map {:closed true}
   [:evt-id :uuid]
   [:kind evt-kind]
   [:disposition [:enum :keep :protected-pin :protected-ref :archive-required :delete]]
   [:expires-at [:maybe proto/timestamp]]])

(def evt-gc-data
  [:map {:closed true}
   [:mode [:enum :dry-run :apply]]
   [:now inst?]
   [:scanned nat-int?]
   [:keep-count nat-int?]
   [:protected-by-pin nat-int?]
   [:protected-by-ref nat-int?]
   [:archive-required nat-int?]
   [:delete-ids [:vector :uuid]]
   [:deleted nat-int?]
   [:items [:vector evt-gc-item]]])

(def ttt-recompute-data rebuild-mentions-data)

(def response-envelope
  [:or
   (success-envelope health-data)
   (success-envelope whoami-data)
   (success-envelope stats-data)
   (success-envelope store/snapshot-schema)
   (success-envelope day-view)
   (success-envelope [:vector stored-log-entry])
   (success-envelope prop-summary)
   (success-envelope append-data)
   (success-envelope day-entity)
   (success-envelope entity/anchor)
   (success-envelope entity/desig)
   (success-envelope anchor-with-desigs)
   (success-envelope [:vector entity/anchor])
   (success-envelope entity/resolve-result)
   (success-envelope refs-data)
   ;; Recompute and rebuild-mentions have the same report shape.
   (success-envelope ttt-recompute-data)
   (success-envelope horizon-data)
   (success-envelope ttt-queue-data)
   (success-envelope ttt/ttt-record)
   (success-envelope ttt-tick-report)
   (success-envelope evt-list-data)
   (success-envelope evt-append-data)
   (success-envelope evt)
   (success-envelope evt-gc-data)
   error-envelope])

(def log-entry-body log/log-entry-input)

(def log-entries-body [:vector log-entry-body])

(def day-focus-input
  [:map
   [:day/key day-key]
   [:day/focus {:optional true} [:maybe :string]]
   [:day/tz {:optional true} [:maybe zone-id]]
   [:now {:optional true} [:maybe inst?]]])

(def initial-desig-input
  [:and
   [:map {:closed true}
    [:desig/id {:optional true} entity/anchor-id]
    [:desig/target {:optional true} entity/anchor-id]
    [:desig/scheme entity/desig-scheme]
    [:desig/value proto/non-blank-string]
    [:desig/primary? {:optional true :default false} :boolean]
    [:desig/props {:optional true} proto/props-schema]]
   [:fn {:error/message "invalid designation value for its scheme"
         :error/path [:desig/value]}
    (fn [desig]
      (some? (entity/normalize-sign (:desig/scheme desig) (:desig/value desig))))]])

(def anchor-create-body
  [:map {:closed true}
   [:anchor/id {:optional true} entity/anchor-id]
   [:anchor/tags {:optional true} proto/tags]
   [:anchor/props {:optional true} proto/props-schema]
   [:desigs {:optional true} [:vector initial-desig-input]]])

(def anchor-ref-body
  [:map {:closed true}
   [:anchor/id :uuid]])

(def merge-body
  [:map {:closed true}
   [:source-id :uuid]
   [:target-id :uuid]])

(def desig-create-body entity/desig-input)

(def desig-ref-body
  [:map {:closed true}
   [:desig/id :uuid]])

(def resolve-query
  [:map
   [:sign auth-nonblank-string]
   [:scheme {:optional true} entity/desig-scheme]])

(def list-anchors-query
  [:map
   [:status {:optional true} [:enum :active :archived :merged :all]]
   [:tag {:optional true} :keyword]
   [:limit {:optional true} [:int {:min 1}]]])

(def refs-query
  [:and
   [:map
    [:sign {:optional true} auth-nonblank-string]
    [:id {:optional true} :uuid]
    [:scheme {:optional true} entity/desig-scheme]
    [:day {:optional true} day-key]
    [:limit {:optional true} [:int {:min 1}]]
    [:include-absorbed? {:optional true} :boolean]]
   [:fn {:error/message "exactly one of sign or id is required"}
    (fn [query]
      (not= (contains? query :sign) (contains? query :id)))]])

(def day-view-query
  [:map
   [:zone-id {:optional true} zone-id]
   [:include-retroactive? {:optional true} :boolean]])

(def query-logs-query
  [:map
   [:axis {:optional true} [:enum :valid :recorded]]
   [:from {:optional true} inst?]
   [:to {:optional true} inst?]
   [:tags {:optional true} [:set :keyword]]
   [:text {:optional true} [:string {:min 1}]]
   [:limit {:optional true} [:int {:min 1}]]])

(def horizon-query
  [:map {:closed true}
   [:lens [:enum "work" "review" "all"]]
   [:include-hidden? :boolean]
   [:include-archived? :boolean]
   [:as-of inst?]])

(def ttt-queue-query
  [:map {:closed true}
   [:as-of inst?]
   [:limit {:optional true} pos-int?]])

(def ttt-set-body
  [:map {:closed true}
   [:ttt/target :uuid]
   [:ttt/state ttt/ttt-state]
   [:ttt/rule {:optional true} :keyword]
   [:ttt/until {:optional true} proto/timestamp]
   [:ttt/props {:optional true} proto/props-schema]])

(def ttt-transition-body
  (conj ttt/transition-input [:ttt/target :uuid]))

(def ttt-touch-body
  [:map {:closed true}
   [:ttt/target :uuid]])

(def ttt-tick-body
  [:map {:closed true}
   [:dry-run? {:optional true} :boolean]
   [:as-of {:optional true} proto/timestamp]
   [:limit {:optional true} pos-int?]])

(def evt-query
  [:map {:closed true}
   [:kind {:optional true} evt-kind]
   [:kind-ns {:optional true} [:or :keyword proto/non-blank-string]]
   [:source {:optional true} proto/non-blank-string]
   [:ref {:optional true} :uuid]
   [:run {:optional true} :uuid]
   [:pinned? {:optional true} :boolean]
   [:from {:optional true} inst?]
   [:to {:optional true} inst?]
   [:limit {:optional true} pos-int?]])

(def evt-input-body
  [:map {:closed true}
   [:evt/id {:optional true} :uuid]
   [:evt/dedupe-key {:optional true} proto/non-blank-string]
   [:evt/at {:optional true} proto/timestamp]
   [:evt/kind evt-kind]
   [:evt/source proto/non-blank-string]
   [:evt/summary proto/non-blank-string]
   [:evt/refs {:optional true} [:set :uuid]]
   [:evt/run {:optional true} :uuid]
   [:evt/pinned? {:optional true} :boolean]
   [:evt/props {:optional true} proto/props-schema]])

(def evt-append-body evt-input-body)

(def evt-append-batch-body [:vector evt-append-body])

(def evt-pin-body
  [:map {:closed true}
   [:evt/id :uuid]
   [:pinned? :boolean]])

(def evt-gc-body
  [:map {:closed true}
   [:dry-run? {:optional true} :boolean]
   [:allow-purge-archived? {:optional true} :boolean]
   [:as-of {:optional true} proto/timestamp]])

(defn- input-errors [input-schema]
  (let [explain (m/explainer input-schema)]
    (fn [input]
      (some-> (explain input) me/humanize))))

(def horizon-query-errors (input-errors horizon-query))
(def ttt-queue-query-errors (input-errors ttt-queue-query))
(def ttt-set-body-errors (input-errors ttt-set-body))
(def ttt-transition-body-errors (input-errors ttt-transition-body))
(def ttt-touch-body-errors (input-errors ttt-touch-body))
(def ttt-tick-body-errors (input-errors ttt-tick-body))
(def evt-query-errors (input-errors evt-query))
(def evt-append-body-errors (input-errors evt-input-body))
(def evt-append-batch-errors (input-errors evt-append-batch-body))
(def evt-pin-errors (input-errors evt-pin-body))
(def evt-gc-errors (input-errors evt-gc-body))

(def ^:private day-key-validator (m/validator day-key))
(def ^:private day-key-explainer (m/explainer day-key))
(def ^:private day-view-query-validator (m/validator day-view-query))
(def ^:private day-view-query-explainer (m/explainer day-view-query))
(def ^:private query-logs-query-validator (m/validator query-logs-query))
(def ^:private query-logs-query-explainer (m/explainer query-logs-query))
(def ^:private log-entry-body-validator (m/validator log-entry-body))
(def ^:private log-entry-body-explainer (m/explainer log-entry-body))
(def ^:private log-entries-body-validator (m/validator log-entries-body))
(def ^:private log-entries-body-explainer (m/explainer log-entries-body))
(def ^:private day-focus-input-validator (m/validator day-focus-input))
(def ^:private day-focus-input-explainer (m/explainer day-focus-input))
(def ^:private anchor-create-body-validator (m/validator anchor-create-body))
(def ^:private anchor-create-body-explainer (m/explainer anchor-create-body))
(def ^:private anchor-ref-body-validator (m/validator anchor-ref-body))
(def ^:private anchor-ref-body-explainer (m/explainer anchor-ref-body))
(def ^:private merge-body-validator (m/validator merge-body))
(def ^:private merge-body-explainer (m/explainer merge-body))
(def ^:private desig-create-body-validator (m/validator desig-create-body))
(def ^:private desig-create-body-explainer (m/explainer desig-create-body))
(def ^:private desig-ref-body-validator (m/validator desig-ref-body))
(def ^:private desig-ref-body-explainer (m/explainer desig-ref-body))
(def ^:private resolve-query-validator (m/validator resolve-query))
(def ^:private resolve-query-explainer (m/explainer resolve-query))
(def ^:private list-anchors-query-validator (m/validator list-anchors-query))
(def ^:private list-anchors-query-explainer (m/explainer list-anchors-query))
(def ^:private refs-query-validator (m/validator refs-query))
(def ^:private refs-query-explainer (m/explainer refs-query))
(def ^:private response-envelope-validator (m/validator response-envelope))
(def ^:private response-envelope-explainer (m/explainer response-envelope))
(def ^:private server-config-validator (m/validator server-config))
(def ^:private server-config-explainer (m/explainer server-config))
(def ^:private config-overrides-validator (m/validator config-overrides))
(def ^:private config-overrides-explainer (m/explainer config-overrides))
(def ^:private auth-token-config-validator (m/validator auth-token-config))
(def ^:private auth-token-config-explainer (m/explainer auth-token-config))
(def ^:private auth-runtime-validator (m/validator auth-runtime))
(def ^:private auth-runtime-explainer (m/explainer auth-runtime))

(defn valid-day-key? [value]
  (day-key-validator value))

(defn explain-day-key [value]
  (some-> (day-key-explainer value) me/humanize))

(defn valid-day-view-query? [value]
  (day-view-query-validator value))

(defn explain-day-view-query [value]
  (some-> (day-view-query-explainer value) me/humanize))

(defn valid-query-logs-query? [value]
  (query-logs-query-validator value))

(defn explain-query-logs-query [value]
  (some-> (query-logs-query-explainer value) me/humanize))

(defn valid-log-entry-body? [value]
  (log-entry-body-validator value))

(defn explain-log-entry-body [value]
  (some-> (log-entry-body-explainer value) me/humanize))

(defn valid-log-entries-body? [value]
  (log-entries-body-validator value))

(defn explain-log-entries-body [value]
  (some-> (log-entries-body-explainer value) me/humanize))

(defn valid-day-focus-input? [value]
  (day-focus-input-validator value))

(defn explain-day-focus-input [value]
  (some-> (day-focus-input-explainer value) me/humanize))

(defn valid-anchor-create-body? [value]
  (anchor-create-body-validator value))

(defn explain-anchor-create-body [value]
  (some-> (anchor-create-body-explainer value) me/humanize))

(defn valid-anchor-ref-body? [value]
  (anchor-ref-body-validator value))

(defn explain-anchor-ref-body [value]
  (some-> (anchor-ref-body-explainer value) me/humanize))

(defn valid-merge-body? [value]
  (merge-body-validator value))

(defn explain-merge-body [value]
  (some-> (merge-body-explainer value) me/humanize))

(defn valid-desig-create-body? [value]
  (desig-create-body-validator value))

(defn explain-desig-create-body [value]
  (some-> (desig-create-body-explainer value) me/humanize))

(defn valid-desig-ref-body? [value]
  (desig-ref-body-validator value))

(defn explain-desig-ref-body [value]
  (some-> (desig-ref-body-explainer value) me/humanize))

(defn valid-resolve-query? [value]
  (resolve-query-validator value))

(defn explain-resolve-query [value]
  (some-> (resolve-query-explainer value) me/humanize))

(defn valid-list-anchors-query? [value]
  (list-anchors-query-validator value))

(defn explain-list-anchors-query [value]
  (some-> (list-anchors-query-explainer value) me/humanize))

(defn valid-refs-query? [value]
  (refs-query-validator value))

(defn explain-refs-query [value]
  (some-> (refs-query-explainer value) me/humanize))

(defn valid-response-envelope? [value]
  (response-envelope-validator value))

(defn explain-response-envelope [value]
  (some-> (response-envelope-explainer value) me/humanize))

(defn valid-server-config? [value]
  (server-config-validator value))

(defn explain-server-config [value]
  (some-> (server-config-explainer value) me/humanize))

(defn valid-config-overrides? [value]
  (config-overrides-validator value))

(defn explain-config-overrides [value]
  (some-> (config-overrides-explainer value) me/humanize))

(defn valid-auth-token-config? [value]
  (auth-token-config-validator value))

(defn explain-auth-token-config [value]
  (some-> (auth-token-config-explainer value) me/humanize))

(defn valid-auth-runtime? [value]
  (auth-runtime-validator value))

(defn explain-auth-runtime [value]
  (some-> (auth-runtime-explainer value) me/humanize))
