(ns quicksilver.workbench.state
  "Pure initial state and state helpers. No clock, random, DOM, or network access.")

(defn- sidebar-default [viewport]
  (= :desktop viewport))

(defn initial-state
  "Create the initial product workbench state from non-secret host options.
  The web host supplies the local date, IANA zones, viewport, origin URL, and
  online flag; presence of credentials is confirmed by a later host effect."
  ([] (initial-state {}))
  ([{:keys [mode theme zone display-zone today viewport url online? sidebar-open?]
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
                :capture/error nil}})))

(defn capture-busy? [state]
  (contains? #{:preparing :sending} (get-in state [:capture :capture/status])))

(defn capture-draft [state]
  (or (get-in state [:capture :capture/draft]) ""))

(defn capture-pending [state]
  (get-in state [:capture :capture/pending]))

