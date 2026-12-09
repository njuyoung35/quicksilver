(ns qs.ui.workbench.task-view
  "Keyboard-native controls and a read-only v1 task/receipt projection."
  (:require [clojure.string :as str]
            [qs.ui.workbench.task-model :as model]))

(defn- controls [state]
  (let [{:keys [captures capture-key tasks task-key title busy truncated?]} (:task-inspector state)
        pending (get-in state [:task-pending (:space state)])
        capture (model/selected captures capture-key)
        task (model/selected tasks task-key)
        locked? (boolean (or busy pending))
        uncertain-task? (and task (= :task/complete (get-in pending [:op :op]))
                             (= (:ref task) (get-in pending [:op :ref])))]
    [:div {:class "qs-wb-task-controls"}
     [:button {:type "button" :disabled locked? :on {:click [:wb/task :refresh]}} "Refresh task records"]
     (when truncated?
       [:p {:class "qs-wb-task-note"} "Showing the first page (up to 100 records per kind). Use the CLI for longer lists."])
     [:form {:class "qs-wb-task-form" :on {:submit [:wb/task :derive]}}
      [:label {:for "qs-task-capture"} "Journal capture"]
      [:select {:id "qs-task-capture" :value (or capture-key "") :disabled (boolean busy)
                :on {:change [:wb/task :select-capture :event/target.value]}}
       [:option {:value "" :selected (nil? capture)} (if (seq captures) "Select a capture" "No journal captures")]
       (for [{:keys [body] :as row} captures
             :let [key (model/row-key row)
                   text (str/trim (str/replace body #"\s+" " "))]]
         [:option {:replicant/key key :value key :selected (= capture-key key)}
          (if (> (count text) 64) (str (subs text 0 64) "…") text)])]
      (when capture
        [:div {:class "qs-wb-task-details"}
         [:p {:class "qs-wb-task-source-body"} (:body capture)]
         [:dl [:dt "Source ref"] [:dd [:code (pr-str (:ref capture))]]
          [:dt "Revision"] [:dd [:code (:revision capture)]]]])
      [:label {:for "qs-task-title"} "Task title"]
      [:input {:id "qs-task-title" :type "text" :value (or title "") :disabled locked?
               :on {:input [:wb/task :title :event/target.value]}}]
      [:button {:type "submit" :disabled (or locked? (not (model/derive-op (:task-inspector state))))}
       "Derive task"]]
     [:div {:class "qs-wb-task-form"}
      [:label {:for "qs-task-record"} "Managed task"]
      [:select {:id "qs-task-record" :value (or task-key "") :disabled (boolean busy)
                :on {:change [:wb/task :select-task :event/target.value]}}
       [:option {:value "" :selected (nil? task)} (if (seq tasks) "Select a task" "No managed tasks")]
       (for [{:keys [status title] :as row} tasks
             :let [key (model/row-key row)
                   waiting? (= (:ref row) (get-in pending [:op :ref]))]]
         [:option {:replicant/key key :value key :selected (= task-key key)}
          (str title " — " (if waiting? "receipt unconfirmed" (name status)))])]
      (when task
        [:dl {:class "qs-wb-task-details"}
         [:dt "Task ref"] [:dd [:code (pr-str (:ref task))]]
         [:dt "Revision"] [:dd [:code (:revision task)]]
         [:dt "Status"] [:dd {:data-qs-task-status true} (if uncertain-task? "Receipt unconfirmed" (name (:status task)))]
         [:dt "Source ref"] [:dd [:code (pr-str (:source task))]]
         [:dt "Source rev"] [:dd [:code (:source-revision task)]]])
      [:button {:type "button" :disabled (or locked? (not (model/complete-op (:task-inspector state))))
                :on {:click [:wb/task :complete]}} "Mark task done"]]]))

(defn- result [state]
  (let [{:keys [notice receipt busy]} (:task-inspector state)
        {:keys [kind message]} notice
        pending (get-in state [:task-pending (:space state)])]
    [:div {:class "qs-wb-task-feedback"}
     (when (= :error kind) [:p {:class "qs-wb-task-error" :role "alert"} message])
     (when pending
       [:div {:class "qs-wb-task-pending"}
        (when (and (nil? busy) (not= :error kind))
          [:p {:role "alert"} "Commit outcome unknown. Do not replay the write. Check its receipt or contact the operator."
           (when (= :unknown kind) (str " " message))])
        [:dl [:dt "Transaction"] [:dd [:code (:transaction-id pending)]]]
        [:button {:type "button" :disabled (boolean busy) :on {:click [:wb/task :check-receipt]}} "Check receipt"]])
     [:div {:role "status" :aria-live "polite"}
      (when-let [progress (case busy
                           :query "Loading journal captures and tasks…"
                           :preview "Preparing task preview…"
                           :commit "Waiting for the durable task receipt…"
                           :receipt "Checking the existing transaction receipt…"
                           nil)]
        [:p progress])
      (when (= :success kind) [:p message])]
     (when receipt
       [:div {:class "qs-wb-task-receipt" :aria-label "Confirmed receipt" :role "group"}
        [:p "Confirmed receipt"]
        [:dl
         [:dt "Transaction"] [:dd [:code (:transaction-id receipt)]]
         [:dt "Preview"] [:dd [:code (str (:preview-id receipt))]]
         [:dt "Ref"] [:dd [:code (pr-str (get-in receipt [:item :ref]))]]
         [:dt "Revision"] [:dd [:code (get-in receipt [:item :revision])]]]])]))

(defn render [state]
  (let [open? (get-in state [:task-inspector :open?])]
    [:section {:class "qs-wb-task-inspector" :aria-label "Task Inspector"}
     [:button {:type "button" :aria-controls "qs-task-inspector-body" :aria-expanded (str (boolean open?))
               :disabled (nil? (:space state)) :on {:click [:wb/task :toggle]}} "Tasks and journal"]
     [:div {:id "qs-task-inspector-body" :hidden (not open?)}
      (when open? (controls state))
      (when open? (result state))]]))
