(ns qs.ui.workbench.task-model
  "Pure Task Inspector projection and v1 operation/receipt checks."
  (:require [clojure.string :as str]))

(defn valid-ref? [ref]
  (and (vector? ref) (= 2 (count ref)) (every? #(and (string? %) (not (str/blank? %))) ref)))

(defn- revision? [revision]
  (and (string? revision) (not (str/blank? revision))))

(defn capture-row [{:keys [record]}]
  (let [{:keys [type fields ref revision]} record
        body (:pim/body fields)
        tags (:pim/tags fields)]
    (when (and (= :pim/capture type) (valid-ref? ref) (revision? revision)
               (string? body) (set? tags) (contains? tags "role/journal"))
      {:ref ref :revision revision :body body})))

(defn task-row [{:keys [record meta]}]
  (let [{:keys [type fields ref revision]} record
        {:keys [source source-revision]} (:qs/task meta)
        title (:pim/title fields)
        status (:pim/status fields)]
    (when (and (= :pim/task type) (valid-ref? ref) (revision? revision) (string? title)
               (contains? #{:open :done} status) (valid-ref? source) (revision? source-revision))
      {:ref ref :revision revision :title title :status status
       :source source :source-revision source-revision})))

(defn row-key [row] (pr-str (:ref row)))

(defn selected [rows key]
  (when key (some #(when (= key (row-key %)) %) rows)))

(defn derive-op [{:keys [captures capture-key title]}]
  (when-let [{:keys [ref revision]} (selected captures capture-key)]
    (when-not (str/blank? title)
      {:op :task/derive :temp-id "task" :source ref :source-revision revision :title (str/trim title)})))

(defn complete-op [{:keys [tasks task-key]}]
  (when-let [{:keys [ref revision status]} (selected tasks task-key)]
    (when (= :open status) {:op :task/complete :ref ref :revision revision})))

(defn- preview-uuid [value]
  (cond
    (uuid? value) value
    (and (string? value) (re-matches #"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}" value)) (uuid value)))

(defn checked-preview [op preview]
  (let [{:keys [preview-id digest request missing-blobs]} preview
        id (preview-uuid preview-id)]
    (when (and id (string? digest) (re-matches #"sha256:[0-9a-f]{64}" digest)
               (= [op] (:ops request)) (empty? missing-blobs))
      {:preview-id id :preview-digest digest})))

(defn- optional-match? [item key expected]
  (or (not (contains? item key)) (= (get item key) expected)))

(defn receipt-item [{:keys [transaction-id preview-id preview-digest op row]} receipt]
  (let [items (:items receipt)
        item (when (vector? items) (first items))
        {:keys [ref revision status]} item]
    (when (and (= :committed (:status receipt)) (= transaction-id (:transaction-id receipt))
               (= preview-id (preview-uuid (:preview-id receipt))) (= preview-digest (:preview-digest receipt))
               (vector? items) (= 1 (count items)) (valid-ref? ref) (revision? revision)
               (optional-match? item :action (:op op)))
      (when (case (:op op)
              :task/derive
              (and (= :new status) (= (:temp-id op) (:temp-id item))
                   (= (first (:source op)) (first ref)) (not= (:source op) ref)
                   (optional-match? item :before nil) (optional-match? item :after :open)
                   (optional-match? item :source (:source op))
                   (optional-match? item :source-revision (:source-revision op)))
              :task/complete
              (and (= :changed status) (= (:ref op) ref) (not= (:revision op) revision)
                   (optional-match? item :before :open) (optional-match? item :after :done)
                   (optional-match? item :source (:source row))
                   (optional-match? item :source-revision (:source-revision row)))
              false)
        item))))

(defn confirmed-task [{:keys [op row]} {:keys [ref revision]}]
  (case (:op op)
    :task/derive (assoc (select-keys op [:title :source :source-revision])
                        :ref ref :revision revision :status :open)
    :task/complete (assoc row :revision revision :status :done)))
