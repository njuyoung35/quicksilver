(ns quicksilver.workbench.state
  "Pure initial state and state helpers. No clock, random, DOM, or network access.")

(def ^:private default-plan-id #uuid "00000000-0000-7000-8000-000000000101")
(def ^:private default-plan-revision-id #uuid "00000000-0000-7000-8000-000000000102")
(def ^:private default-main-task-id #uuid "00000000-0000-7000-8000-000000000103")
(def ^:private default-precheck-task-id #uuid "00000000-0000-7000-8000-000000000104")

(defn- sidebar-default [viewport]
  (= :desktop viewport))

(defn initial-state
  "Create the initial product workbench state from non-secret host options.
  The web host supplies the local date, IANA zones, viewport, origin URL, and
  online flag; presence of credentials is confirmed by a later host effect."
  ([] (initial-state {}))
  ([{:keys [mode theme zone display-zone today viewport url online? sidebar-open?
            plan-id plan-revision-id main-task-id precheck-task-id]
     :or {mode :today
          theme :dark
          zone "UTC"
          viewport :desktop
          url ""
          online? true}}]
   (let [display-zone (or display-zone zone)
         sidebar-open? (if (some? sidebar-open?)
                         sidebar-open?
                         (sidebar-default viewport))]
     {:workbench/version 1
      :mode mode
      :theme theme
      :session {:session/zone zone
                :session/display-zone display-zone
                :session/today (or today "1970-01-01")}
      :today {:today/day (or today "1970-01-01")
              :today/zone display-zone
              :today/include-retroactive? false
              :today/status :idle
              :today/request-id nil
              :today/sequence 0
              :today/data nil
              :today/error nil}
      :connection {:connection/url url
                   :connection/health :unknown
                   :connection/auth-mode :unknown
                   :connection/read-role nil
                   :connection/append-role nil
                   :connection/read-configured? false
                   :connection/append-configured? false
                   :connection/session-remembered? nil
                   :connection/open? false
                   :connection/busy? false
                   :connection/error nil}
      :ui {:ui/viewport viewport
           :ui/sidebar-open? sidebar-open?
           :ui/online? online?
           :ui/notice nil}
      :capture {:capture/draft ""
                :capture/status :editing
                :capture/pending nil
                :capture/receipt nil
                :capture/error nil
                :capture/spent-min ""
                :capture/outcome nil
                :capture/resume ""
                :capture/context nil}
      :knowledge {:knowledge/status :idle
                  :knowledge/version nil
                  :knowledge/rule nil
                  :knowledge/error nil}
      :outbox {:outbox/status :loading
               :outbox/items []
               :outbox/error nil
               :outbox/receipt nil}
      :observations {:observations/status :idle
                     :observations/request-id nil
                     :observations/sequence 0
                     :observations/data []
                     :observations/error nil}
      :calendar {:calendar/view :day
                 :calendar/day (or today "1970-01-01")
                 :calendar/zone display-zone
                 :calendar/status :idle
                 :calendar/request-id nil
                 :calendar/sequence 0
                 :calendar/data nil
                 :calendar/week []
                 :calendar/error nil
                 :calendar/selected-id nil
                 :calendar/selected-key nil
                 :calendar/return nil}
      :effort {:effort/anchors-status :idle
               :effort/anchors-request-id nil
               :effort/sequence 0
               :effort/anchors []
               :effort/anchors-error nil
               :effort/query ""
               :effort/query-status :idle
               :effort/query-request-id nil
               :effort/query-result nil
               :effort/query-error nil
               :effort/candidates []
               :effort/selected-id nil
               :effort/detail-status :idle
               :effort/detail-request-id nil
               :effort/detail nil
               :effort/detail-error nil
               :effort/refs-status :idle
               :effort/refs-request-id nil
               :effort/refs nil
               :effort/refs-error nil}
      :horizon {:horizon/lens :work
                :horizon/status :idle
                :horizon/request-id nil
                :horizon/sequence 0
                :horizon/data nil
                :horizon/error nil
                :horizon/queue-status :idle
                :horizon/queue nil
                :horizon/queue-error nil}
      :candidate {:candidate/demo? false
                  :candidate/name ""
                  :candidate/estimate-min nil
                  :candidate/continuous? true
                  :candidate/window-start nil
                  :candidate/window-end nil
                  :candidate/prep-start nil
                  :candidate/prep-end nil
                  :candidate/appointment1-start nil
                  :candidate/appointment1-end nil
                  :candidate/appointment2-start nil
                  :candidate/appointment2-end nil
                  :candidate/finish-start nil
                  :candidate/finish-end nil
                  :candidate/prerequisites :unknown
                  :candidate/equipment :unknown
                  :candidate/call-cancelled? false
                  :candidate/selected nil
                  :candidate/deferred? false
                  :candidate/show-evidence? false
                  :candidate/window-status :idle
                  :candidate/request-id nil
                  :candidate/sequence 0
                  :candidate/resolved nil
                  :candidate/error nil
                  :candidate/observation-ids []
                  :candidate/plan-id (or plan-id default-plan-id)
                  :candidate/plan-revision-id (or plan-revision-id default-plan-revision-id)
                  :candidate/main-task-id (or main-task-id default-main-task-id)
                  :candidate/precheck-task-id (or precheck-task-id default-precheck-task-id)}})))

(defn capture-busy? [state]
  (contains? #{:preparing :queuing :sending} (get-in state [:capture :capture/status])))

(defn capture-draft [state]
  (or (get-in state [:capture :capture/draft]) ""))

(defn capture-pending [state]
  (get-in state [:capture :capture/pending]))

