(ns qs.pim.task
  "Portable rules for the managed Task slice. The caller supplies a snapshot lookup;
   identity, revisions, time, persistence, and authorization remain with the host."
  (:require [clojure.string :as str]))

(defn task-op? [action]
  (contains? #{:task/derive :task/complete} action))

(defn reserved-meta? [metadata]
  ;; Do not allow a string spelling to imitate the marker in EDN-to-JSON clients.
  (and (map? metadata) (or (contains? metadata :qs/task) (contains? metadata "qs/task"))))

(defn managed? [entry]
  (reserved-meta? (:meta entry)))

(defn- nonblank? [value]
  (and (string? value) (not (str/blank? value))))

(defn- stable-ref? [ref]
  (and (vector? ref) (= 2 (count ref)) (every? nonblank? ref)))

(defn- same-space? [space-id ref]
  (and (stable-ref? ref) (= space-id (first ref))))

(defn- problem [status code message details]
  {:ok false :status status :code code :message message :details details})

(defn- descriptor? [op]
  (case (:op op)
    :task/derive (and (= #{:op :temp-id :source :source-revision :title} (set (keys op)))
                      (nonblank? (:temp-id op)) (stable-ref? (:source op))
                      (nonblank? (:source-revision op)) (nonblank? (:title op)))
    :task/complete (and (= #{:op :ref :revision} (set (keys op)))
                        (stable-ref? (:ref op)) (nonblank? (:revision op)))
    false))

(defn- derive-plan [source source-revision title entry]
  (if (and (= :active (get-in entry [:version :state]))
           (contains? #{:capture :pim/capture} (get-in entry [:record :type])))
    (let [lineage {:source source :source-revision source-revision}]
      {:ok true
       :descriptor (assoc lineage :action :task/derive :before nil :after :open)
       :record {:type :pim/task :fields {:pim/title title :pim/status :open}}
       :meta {:qs/task lineage}})
    (problem 422 :validation-failed "Task derivation requires an active Capture"
             {:action :task/derive :ref source})))

(defn- completion-plan [space-id ref entry]
  (let [lineage (get-in entry [:meta :qs/task])
        source (:source lineage)
        before (get-in entry [:record :fields :pim/status])]
    (cond
      (not (and (= :pim/task (get-in entry [:record :type]))
                (same-space? space-id source)
                (nonblank? (:source-revision lineage))
                (some #{[ref :derived-from source]} (:links entry))))
      (problem 422 :validation-failed "Task completion requires a managed Task with valid lineage"
               {:action :task/complete :ref ref})

      (not (and (= :active (get-in entry [:version :state])) (= :open before)))
      (problem 409 :invalid-transition "Only an active open Task can be completed"
               {:action :task/complete :ref ref :before before :after :done})

      :else
      {:ok true
       :descriptor (assoc (select-keys lineage [:source :source-revision]) :action :task/complete :before :open :after :done)
       :entry (assoc-in entry [:record :fields :pim/status] :done)})))

(defn plan
  "Asserts a same-space stable ref and exact revision, then describes one transition.
   Return a new record or a revised entry without touching the original snapshot."
  [space-id lookup op]
  (let [action (:op op)
        derive? (= :task/derive action)
        ref (get op (if derive? :source :ref))
        expected (get op (if derive? :source-revision :revision))]
    (cond
      (not (descriptor? op))
      (problem 422 :validation-failed
               (if derive?
                 "task/derive requires a temp-id, source ref, source revision, and nonblank title"
                 "task/complete requires a stable ref and revision")
               {:action action})

      (not (same-space? space-id ref))
      (problem 422 :validation-failed "Task operation ref must belong to the selected space"
               {:action action :ref ref})

      :else
      (let [entry (lookup ref)
            actual (get-in entry [:record :revision])]
        (cond
          (not= ref (get-in entry [:record :ref]))
          (problem 404 :not-found "Task operation record not found" {:action action :ref ref})

          (not= expected actual)
          (problem 409 :revision-conflict "Task operation revision changed"
                   {:action action :ref ref :expected expected :actual actual})

          derive? (derive-plan ref expected (:title op) entry)
          :else (completion-plan space-id ref entry))))))
