(ns quicksilver.workbench.schema
  "Malli contracts for the pure product workbench state and action vocabulary."
  (:require [quicksilver.log.api :as log]
            [quicksilver.planning.api :as planning]
            [quicksilver.proto.api :as proto]
            [quicksilver.ui.api :as ui]))

(def workbench-mode [:enum :today :capture :resume])
(def local-hm [:re #"\d{2}:\d{2}"])
(def candidate-action-kind [:enum :main :precheck])
(def theme-mode ui/theme-mode)
(def viewport ui/viewport)

(def auth-role [:enum :read :append :admin])
(def health-status [:enum :unknown :ok :error])
(def auth-mode-status [:enum :unknown :enabled :disabled])

(def capture-error
  [:map {:closed true}
   [:kind [:enum :auth :validation :network :timeout :http :server :malformed :storage]]
   [:message proto/non-blank-string]
   [:status {:optional true} [:maybe :int]]
   [:code {:optional true} [:maybe :keyword]]])

(def capture-payload log/log-entry-input)

(def day-view
  [:map {:closed true}
   [:day proto/iso-day]
   [:zone-id proto/iana-tz]
   [:focus [:maybe :string]]
   [:entries [:vector log/log-entry]]
   [:checkpoints [:vector log/log-entry]]
   [:retroactive-recorded [:vector log/log-entry]]])

(def today-error capture-error)

(def capture-receipt
  [:map {:closed true}
   [:log/id :uuid]
   [:inserted nat-int?]
   [:skipped nat-int?]])

(def session-state
  [:map {:closed true}
   [:session/zone proto/iana-tz]
   [:session/display-zone proto/iana-tz]
   [:session/today proto/iso-day]])

(def connection-state
  [:map {:closed true}
   [:connection/url :string]
   [:connection/health health-status]
   [:connection/auth-mode auth-mode-status]
   [:connection/read-role [:maybe auth-role]]
   [:connection/append-role [:maybe auth-role]]
   [:connection/read-configured? :boolean]
   [:connection/append-configured? :boolean]
   [:connection/open? :boolean]
   [:connection/busy? :boolean]
   [:connection/error [:maybe proto/non-blank-string]]])

(def ui-state
  [:map {:closed true}
   [:ui/viewport viewport]
   [:ui/sidebar-open? :boolean]
   [:ui/online? :boolean]
   [:ui/notice [:maybe proto/non-blank-string]]])

(def capture-context
  [:map {:closed true}
   [:capture/action-kind candidate-action-kind]
   [:capture/action-title proto/non-blank-string]])

(def capture-state
  [:map {:closed true}
   [:capture/draft :string]
   [:capture/status [:enum :editing :preparing :queuing :queued :sending :saved :error]]
   [:capture/pending [:maybe capture-payload]]
   [:capture/receipt [:maybe capture-receipt]]
   [:capture/error [:maybe capture-error]]
   [:capture/spent-min :string]
   [:capture/outcome [:maybe [:enum :completed :incomplete :not-started]]]
   [:capture/resume :string]
   [:capture/context [:maybe capture-context]]])

(def outbox-item
  [:map {:closed true}
   [:outbox/id :uuid]
   [:outbox/server proto/non-blank-string]
   [:outbox/body proto/non-blank-string]
   [:outbox/status [:enum :queued :sending :retryable :auth :invalid]]
   [:outbox/attempts nat-int?]
   [:outbox/error [:maybe capture-error]]
   [:outbox/created-at proto/timestamp]
   [:outbox/updated-at proto/timestamp]
   [:outbox/next-attempt-at [:maybe proto/timestamp]]
   [:outbox/day proto/iso-day]])

(def outbox-receipt
  [:map {:closed true}
   [:outbox/id :uuid]
   [:outbox/inserted nat-int?]
   [:outbox/skipped nat-int?]
   [:outbox/day proto/iso-day]
   [:outbox/confirmed-at proto/timestamp]])

(def outbox-state
  [:map {:closed true}
   [:outbox/status [:enum :loading :ready :error]]
   [:outbox/items [:vector outbox-item]]
   [:outbox/error [:maybe proto/non-blank-string]]
   [:outbox/receipt [:maybe outbox-receipt]]])

(def knowledge-state
  [:map {:closed true}
   [:knowledge/status [:enum :idle :loading :loaded :error]]
   [:knowledge/version [:maybe [:int {:min 1}]]]
   [:knowledge/rule [:maybe planning/rule]]
   [:knowledge/error [:maybe proto/non-blank-string]]])

(def observations-state
  [:map {:closed true}
   [:observations/status [:enum :idle :loading :loaded :error]]
   [:observations/request-id [:maybe nat-int?]]
   [:observations/sequence nat-int?]
   [:observations/data [:vector log/log-entry]]
   [:observations/error [:maybe capture-error]]])

(def candidate-window
  [:map {:closed true}
   [:candidate/bounds planning/interval]
   [:candidate/occupied [:vector planning/interval]]])

(def candidate-state
  [:map {:closed true}
   [:candidate/demo? :boolean]
   [:candidate/name :string]
   [:candidate/estimate-min [:maybe [:int {:min 1}]]]
   [:candidate/continuous? :boolean]
   [:candidate/window-start [:maybe local-hm]]
   [:candidate/window-end [:maybe local-hm]]
   [:candidate/prep-start [:maybe local-hm]]
   [:candidate/prep-end [:maybe local-hm]]
   [:candidate/appointment1-start [:maybe local-hm]]
   [:candidate/appointment1-end [:maybe local-hm]]
   [:candidate/appointment2-start [:maybe local-hm]]
   [:candidate/appointment2-end [:maybe local-hm]]
   [:candidate/finish-start [:maybe local-hm]]
   [:candidate/finish-end [:maybe local-hm]]
   [:candidate/prerequisites [:enum :unknown :met :unmet]]
   [:candidate/equipment [:enum :unknown :ready :unavailable]]
   [:candidate/call-cancelled? :boolean]
   [:candidate/selected [:maybe candidate-action-kind]]
   [:candidate/deferred? :boolean]
   [:candidate/show-evidence? :boolean]
   [:candidate/window-status [:enum :idle :resolving :resolved :unresolved :error]]
   [:candidate/request-id [:maybe nat-int?]]
   [:candidate/sequence nat-int?]
   [:candidate/resolved [:maybe candidate-window]]
   [:candidate/error [:maybe capture-error]]
   [:candidate/observation-ids [:vector :uuid]]
   [:candidate/plan-id :uuid]
   [:candidate/plan-revision-id :uuid]
   [:candidate/main-task-id :uuid]
   [:candidate/precheck-task-id :uuid]])

(def today-state
  [:map {:closed true}
   [:today/day proto/iso-day]
   [:today/zone proto/iana-tz]
   [:today/include-retroactive? :boolean]
   [:today/status [:enum :idle :loading :loaded :error]]
   [:today/request-id [:maybe nat-int?]]
   [:today/sequence nat-int?]
   [:today/data [:maybe day-view]]
   [:today/error [:maybe today-error]]])

(def workbench-state
  [:map {:closed true}
   [:workbench/version [:= 1]]
   [:mode workbench-mode]
   [:theme theme-mode]
   [:session session-state]
   [:connection connection-state]
   [:ui ui-state]
   [:today today-state]
   [:capture capture-state]
   [:knowledge knowledge-state]
   [:outbox outbox-state]
   [:observations observations-state]
   [:candidate candidate-state]])

(def initial-opts
  [:map {:closed true}
   [:mode {:optional true} workbench-mode]
   [:theme {:optional true} theme-mode]
   [:zone {:optional true} proto/iana-tz]
   [:display-zone {:optional true} proto/iana-tz]
   [:today {:optional true} proto/iso-day]
   [:viewport {:optional true} viewport]
   [:url {:optional true} :string]
   [:online? {:optional true} :boolean]
   [:sidebar-open? {:optional true} :boolean]
   [:plan-id {:optional true} :uuid]
   [:plan-revision-id {:optional true} :uuid]
   [:main-task-id {:optional true} :uuid]
   [:precheck-task-id {:optional true} :uuid]])

(defn action? [value]
  (and (vector? value) (keyword? (first value))))

(def action
  [:fn {:error/message "expected an action vector [:namespace/name & args]"} action?])
(def action-vector [:vector action])
(def hiccup ui/hiccup-node)
