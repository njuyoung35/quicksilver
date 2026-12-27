(ns quicksilver.workbench.schema
  "Malli contracts for the pure product workbench state and action vocabulary."
  (:require [quicksilver.log.api :as log]
            [quicksilver.proto.api :as proto]
            [quicksilver.ui.api :as ui]))

(def workbench-mode [:enum :today :capture])
(def theme-mode ui/theme-mode)
(def viewport ui/viewport)

(def auth-role [:enum :read :append :admin])
(def health-status [:enum :unknown :ok :error])
(def auth-mode-status [:enum :unknown :enabled :disabled])

(def capture-error
  [:map {:closed true}
   [:kind [:enum :auth :validation :network :timeout :http :server :malformed]]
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

(def capture-state
  [:map {:closed true}
   [:capture/draft :string]
   [:capture/status [:enum :editing :preparing :sending :saved :error]]
   [:capture/pending [:maybe capture-payload]]
   [:capture/receipt [:maybe capture-receipt]]
   [:capture/error [:maybe capture-error]]])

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
   [:capture capture-state]])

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
   [:sidebar-open? {:optional true} :boolean]])

(defn action? [value]
  (and (vector? value) (keyword? (first value))))

(def action
  [:fn {:error/message "expected an action vector [:namespace/name & args]"} action?])
(def action-vector [:vector action])
(def hiccup ui/hiccup-node)
