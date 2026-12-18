(ns qs.ui.workbench.revision-view
  "Read-only revision history section inside the existing Inspector."
  (:require [clojure.string :as str]
            [qs.ui.workbench.revision :as revision]))

(defn- short-date [value]
  (when (string? value)
    (subs value 0 (min 19 (count value)))))

(defn- commit-row [commit]
  [:li
   [:code (revision/short-rev (:rev commit))]
   [:span " " (:message commit)]
   [:div {:class "qs-wb-muted"}
    (str (get-in commit [:author :name] "")
         (when-let [when-text (short-date (:created-at commit))]
           (str " · " when-text)))]])

(defn- diff-block [{:keys [text truncated?]}]
  [:div
   [:pre {:class "qs-wb-revision-diff"} text]
   (when truncated? [:p {:class "qs-wb-muted"} "Diff shortened for display."])])

(defn render [state]
  (when (revision/context state)
    (let [{:keys [status log pending error diff diff-pending diff-error]} (:revision-inspector state)
          uncommitted (revision/uncommitted-count status)]
      [:section {:class "qs-wb-revision" :aria-label "Revision history"}
       [:h3 "Revision history"]
       [:p {:class "qs-wb-muted"} "Reads server-owned Git snapshots for this page. The editor draft is separate."]
       [:button {:type "button" :class "qs-wb-icon-button"
                 :disabled (boolean pending)
                 :on {:click [:wb/revision :load]}}
        (if status "Refresh" "Load history")]
       [:p {:role "status"}
        (cond
          pending "Loading revision history…"
          error (str error " No history loaded.")
          status (str "Head " (or (revision/short-rev (:head status)) "none")
                      " · " (:commits status 0) " commits"
                      " · uncommitted " uncommitted))]
       (when status
         [:p {:class "qs-wb-muted"}
          (str "Mode " (name (or (:mode status) :disabled))
               " · " (or (get-in status [:git :version]) "git status unknown"))])
       (when (seq (:commits log))
         [:div
          [:strong "Recent page commits"]
          [:ul (mapv commit-row (revision/visible-commits log 5))]])
       (when (and status (pos? uncommitted))
         [:div
          [:button {:type "button" :class "qs-wb-icon-button"
                    :disabled (boolean diff-pending)
                    :on {:click [:wb/revision :diff]}}
           (if diff-pending "Loading working diff…" "Show working diff")]
          (when diff-error [:p {:role "status"} diff-error])
          (when-let [formatted (revision/trim-diff diff)]
            (diff-block formatted))])])))
