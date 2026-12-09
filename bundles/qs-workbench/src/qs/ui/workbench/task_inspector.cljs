(ns qs.ui.workbench.task-inspector
  "Owns Task Inspector requests. The server owns task state; pending receipts
   are in-memory and keyed by space, never replayed as another mutation."
  (:require [qs.ui.workbench.task-api :as api]
            [qs.ui.workbench.task-model :as model]))

(defn invalidate [state]
  (assoc state :task-inspector {:generation (inc (get-in state [:task-inspector :generation] 0))}))

(defn- visible? [state]
  (get-in state [:layout (if (:mobile? state) :right-drawer :right?)]))

(defn dismiss-hidden [state]
  (if (and (get-in state [:task-inspector :open?]) (not (visible? state)))
    (invalidate state)
    state))

(defn- current? [state scope]
  ;; Each app instance owns a different state atom; teardown invalidates the
  ;; old instance. A real space switch or a new section invalidates its scope.
  (and (get-in state [:task-inspector :open?]) (visible? state)
       (= (:space scope) (:space state))
       (= (:generation scope) (get-in state [:task-inspector :generation]))))

(defn- apply-current! [state render! scope f]
  (when (current? @state scope)
    (swap! state f)
    (render!)
    true))

(defn- inspector! [state render! scope f]
  (apply-current! state render! scope #(update % :task-inspector f)))

(defn- pending [state scope]
  (get-in state [:task-pending (:space scope)]))

(defn- pending-current? [state scope tx]
  (and (current? state scope) (= tx (pending state scope))))

(defn- auth-message [status]
  (case status
    401 "HTTP 401: This browser is not authorized for v1 PIM. Use the CLI or contact the operator of the authenticated v1 API."
    403 "HTTP 403: This browser does not have the required v1 PIM permission. Use the CLI or contact the operator of the authenticated v1 API."
    nil))

(defn- error-message [error]
  (or (auth-message (:status (ex-data error)))
      (let [code (:code (ex-data error))]
        (str (when code (str code ": ")) (or (ex-message error) "Could not reach v1")))))

(defn- load! [state render! scope]
  (when (inspector! state render! scope #(assoc % :busy :query :notice nil))
    (let [space (:space scope)]
      (-> (js/Promise.all #js [(api/query space :pim/capture) (api/query space :pim/task)])
          (.then (fn [results]
                   (when (current? @state scope)
                     (let [capture-page (aget results 0)
                           task-page (aget results 1)]
                       (when-not (and (vector? (:items capture-page)) (vector? (:items task-page)))
                         (throw (ex-info "v1 did not return valid query pages" {:code :invalid-v1-response})))
                       (let [captures (into [] (keep model/capture-row) (:items capture-page))
                             tasks (into [] (keep model/task-row) (:items task-page))]
                         (inspector! state render! scope
                                     (fn [{:keys [capture-key task-key] :as inspector}]
                                       (assoc inspector :busy nil :captures captures :tasks tasks
                                              :capture-key (when (model/selected captures capture-key) capture-key)
                                              :task-key (when (model/selected tasks task-key) task-key)
                                              :truncated? (boolean (or (:cursor capture-page) (:cursor task-page)))))))))))
          (.catch (fn [error]
                    (inspector! state render! scope
                                #(assoc % :busy nil :captures [] :tasks [] :capture-key nil :task-key nil
                                        :truncated? false
                                        :notice {:kind :error :message (error-message error)}))))))))

(defn- set-unknown! [state render! scope tx message]
  (when (pending-current? @state scope tx)
    (inspector! state render! scope #(assoc % :busy nil :notice {:kind :unknown :message message}))))

(defn- confirm! [state render! scope tx receipt]
  (when (pending-current? @state scope tx)
    (if-let [item (model/receipt-item tx receipt)]
      (apply-current! state render! scope
                      (fn [state]
                        (-> state
                            (update :task-pending dissoc (:space scope))
                            (update :task-inspector
                                    (fn [{:keys [tasks] :as inspector}]
                                      (let [derived? (= :task/derive (get-in tx [:op :op]))
                                            result (model/confirmed-task tx item)
                                            key (model/row-key result)
                                            observed (model/selected tasks key)
                                            ;; A later query (after reopening) may already have
                                            ;; observed a newer committed revision of this task.
                                            task (if (and observed (or derived? (= :done (:status observed))))
                                                   observed
                                                   result)]
                                        (cond-> (assoc inspector :busy nil :task-key key
                                                       :tasks (conj (filterv #(not= key (model/row-key %)) tasks) task)
                                                       :receipt (assoc (select-keys receipt [:transaction-id :preview-id :preview-digest])
                                                                       :item item)
                                                       :notice {:kind :success
                                                                :message (if derived? "Task derived; source capture unchanged."
                                                                             "Task completion confirmed.")})
                                          derived? (assoc :title ""))))))))
      (set-unknown! state render! scope tx "v1 did not return the matching committed receipt."))))

(defn- known-rejection? [error]
  (let [{:keys [status code]} (ex-data error)]
    (or (contains? #{401 403} status)
        (and (contains? #{400 404 409 410 413 422} status) (keyword? code)
             (not= :transaction-reconciliation-required code)))))

(defn- submit! [state render! scope tx]
  (when (apply-current! state render! scope
                        #(-> % (assoc-in [:task-pending (:space scope)] tx)
                             (assoc-in [:task-inspector :busy] :commit)))
    (-> (api/commit (:space scope) tx)
        (.then #(confirm! state render! scope tx %))
        (.catch (fn [error]
                  (when (pending-current? @state scope tx)
                    (if (known-rejection? error)
                      (apply-current! state render! scope
                                      #(-> % (update :task-pending dissoc (:space scope))
                                           (update :task-inspector assoc :busy nil
                                                   :notice {:kind :error :message (error-message error)})))
                      (set-unknown! state render! scope tx (error-message error))))))))
  nil)

(defn- start-write! [state render! scope op row]
  (when (and op (not (pending @state scope))
             (inspector! state render! scope #(assoc % :busy :preview :notice nil :receipt nil)))
    (-> (api/preview (:space scope) op)
        (.then (fn [preview]
                 (when (current? @state scope)
                   (if-let [intent (model/checked-preview op preview)]
                     (submit! state render! scope (assoc intent :transaction-id (str (random-uuid)) :op op :row row))
                     (throw (ex-info "The preview did not match this task action" {:code :invalid-preview}))))))
        (.catch (fn [error]
                  (inspector! state render! scope
                              #(assoc % :busy nil :notice {:kind :error
                                                           :message (str "No commit sent. " (error-message error))})))))))

(defn- check-receipt! [state render! scope tx]
  (when (inspector! state render! scope #(assoc % :busy :receipt :notice nil))
    (-> (api/receipt (:space scope) tx)
        (.then #(confirm! state render! scope tx %))
        (.catch #(set-unknown! state render! scope tx (error-message %))))))

(defn dispatch! [state render! action value]
  (let [{:keys [space task-inspector] :as active} @state
        {:keys [open? busy generation tasks task-key]} task-inspector
        scope {:space space :generation generation}
        outstanding (pending active scope)]
    (cond
      (= :toggle action)
      (if open?
        (do (swap! state invalidate) (render!))
        (when (some? space)
          (let [opened (swap! state #(-> % invalidate (assoc-in [:task-inspector :open?] true)))]
            (load! state render! (assoc scope :generation (get-in opened [:task-inspector :generation]))))))

      (or busy (not (current? active scope))) nil
      :else
      (case action
        :refresh (when-not outstanding (load! state render! scope))
        :select-capture (inspector! state render! scope #(assoc % :capture-key value))
        :select-task (inspector! state render! scope #(assoc % :task-key value))
        :title (inspector! state render! scope #(assoc % :title value))
        :derive (start-write! state render! scope (model/derive-op task-inspector) nil)
        :complete (start-write! state render! scope (model/complete-op task-inspector) (model/selected tasks task-key))
        :check-receipt (when outstanding (check-receipt! state render! scope outstanding))
        nil))))
