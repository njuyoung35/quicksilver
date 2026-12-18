(ns qs.ui.workbench.file-view
  "Read-only File observation section of the existing Workbench Inspector."
  (:require [clojure.string :as str]
            [qs.ui.workbench.file-observation :as observation]))

(defn- preview-note [status format]
  (case status
    :available nil
    :too-large "Markdown exceeds the text preview size limit."
    :invalid-text "Markdown is not valid UTF-8; no text preview."
    :unsupported-format (if (contains? #{"application/octet-stream" "application/pdf"} format)
                          "Binary format; no Markdown text preview."
                          "Text preview is unsupported for this format.")
    nil))

(defn- summary [label {:keys [observed-at preview-status] :as observed}]
  (let [{:keys [format blob]} (:representation observed)]
    [:div {:class "qs-wb-file-observation-summary"}
     [:strong label]
     [:dl
      [:dt "Observed"] [:dd [:time {:datetime observed-at} observed-at]]
      [:dt "SHA-256"] [:dd [:code (observation/digest observed)]]
      [:dt "Size"] [:dd (str (:bytes blob) " bytes")]
      [:dt "Format hint"] [:dd format]]
     (when-let [note (preview-note preview-status format)]
       [:p {:class "qs-wb-muted"} note])]))

(defn- span-side [label {:keys [line-start line-count lines omitted? shortened?]}]
  [:div
   [:strong (str label
                 (case line-count
                   0 ": no lines in this span"
                   1 (str " line " line-start)
                   (str " lines " line-start "–" (+ line-start line-count -1))))]
   (when (pos? line-count) [:pre (str (str/join "\n" lines) "\n")])
   (when omitted? [:p {:class "qs-wb-muted"} "Additional lines omitted."])
   (when shortened? [:p {:class "qs-wb-muted"} "Long lines shortened."])])

(defn- verdict [{:keys [result]}]
  (case result
    :same-bytes "The observed bytes match the baseline."
    :same-line-content "Bytes differ from the baseline. Markdown line contents match when ignoring line endings and a leading BOM."
    :digest-only "Bytes differ from the baseline. A Markdown comparison needs a text preview from both observations."
    :changed-span "Bytes differ from the baseline."
    nil))

(defn render [state]
  (when (observation/context state)
    (let [{:keys [baseline latest comparison pending error]} (:file-inspector state)]
      [:section {:class "qs-wb-file-observation" :aria-label "File observation"}
       [:h3 "File observation"]
       [:p {:class "qs-wb-muted"} "Reads the file on disk, not the editor draft. This is not edit history."]
       [:button {:type "button" :class "qs-wb-icon-button"
                 :disabled (boolean (and pending (not baseline)))
                 :on {:click [:wb/file-observation (if baseline :check :capture)]}}
        (if baseline "Check again" "Capture baseline")]
       [:p {:role "status"}
        (cond
          pending (if baseline "Checking the file on disk…" "Capturing the file on disk…")
          error (str error " No comparison was made.")
          comparison (verdict comparison)
          baseline "Baseline captured. Check again to compare with a new observation.")]
       (when baseline (summary "Baseline" baseline))
       (when latest (summary "Latest observation" latest))
       (when (= :changed-span (:result comparison))
         [:div {:class "qs-wb-file-observation-span"}
          [:strong "Markdown changed span"]
          [:p {:class "qs-wb-muted"} "One range of lines covering the changes, not a full diff."]
          (span-side "Baseline" (:before comparison))
          (span-side "Latest" (:after comparison))])])))
