(ns qs.ui.zag
  "Live VanillaMachine adapter. The catalog describes bindings but never owns
   JavaScript objects. Each attachment gets its own generation and DOM IDs."
  (:require ["@zag-js/collapsible" :as collapsible]
            ["@zag-js/vanilla" :refer [VanillaMachine normalizeProps]]
            [qs.ui.catalog :as catalog]
            [qs.ui.props :as props]))

(def ^:private implementations
  {:zag/collapsible {:machine collapsible/machine :connect collapsible/connect}})

(defonce ^:private session-sequence (atom 0))

(defn runtime [{:keys [observe! control! invalidate! document]}]
  {:live (atom {}) :retiring (atom #{}) :diagnostics (atom [])
   :sequence (atom 0) :session (swap! session-sequence inc)
   :observe! observe! :control! control! :invalidate! invalidate! :document document})

(defn- invoke-js [obj method args]
  (let [f (aget obj method)]
    (when-not (fn? f) (catalog/reject! :missing-adapter-method {:method method}))
    (.apply f obj (to-array args))))

(defn entry [runtime id] (get @(:live runtime) id))

(defn- current? [runtime id generation]
  (= generation (:generation (entry runtime id))))

(defn- running? [runtime id generation]
  (and (current? runtime id generation) (= :running (:status (entry runtime id)))))

(defn- api-for [{:keys [machine connect]}]
  (connect (aget machine "service") normalizeProps))

(defn- proj-value [api [kind member]]
  (let [value (case kind :api (aget api member) :call (invoke-js api member [])
                    (catalog/reject! :unsupported-projection {:kind kind}))
        data (js->clj value)]
    (when-not (catalog/data-value? data)
      (catalog/reject! :non-data-projection {:member member}))
    data))

(defn- publish! [runtime id generation]
  (when (running? runtime id generation)
    (let [{:keys [definition revision]} (entry runtime id)
          api (api-for (entry runtime id))
          values (into {} (keep (fn [[dim {:keys [read]}]]
                                  (when read [dim (proj-value api read)])))
                       (:dimensions definition))]
      ((:observe! runtime) {:event :ui/state-observed :target id :status :running
                            :generation generation :revision (swap! revision inc) :values values})
      ((:invalidate! runtime)))))

(defn- config-props [props initial?]
  (when-not (map? props) (catalog/reject! :invalid-machine-props {}))
  (reduce-kv (fn [m k value]
               (let [key (cond (string? k) k
                               (and (keyword? k) (nil? (namespace k))) (name k)
                               :else nil)]
                 (when-not (case key
                             "defaultOpen" (and initial? (boolean? value))
                             "disabled" (boolean? value)
                             "dir" (contains? #{"ltr" "rtl"} value)
                             false)
                   (catalog/reject! :unsupported-machine-prop {:key k}))
                 (when (contains? m key) (catalog/reject! :duplicate-machine-prop {:key key}))
                 (assoc m key value)))
             {} props))

(defn create!
  [runtime {:keys [id definition props policies desired]}]
  (when (entry runtime id) (catalog/reject! :duplicate-instance {:id id}))
  (let [{:keys [machine connect]} (get implementations (:engine definition))
        generation (swap! (:sequence runtime) inc)
        scope-root (atom nil)
        conf (config-props props true)]
    (when-not (and machine connect)
      (catalog/reject! :unimplemented-engine {:engine (:engine definition)}))
    (let [controlled (for [[dimension policy] policies :when (= :controlled (:binding policy))]
                       [dimension (get-in definition [:dimensions dimension])])
          _ (when (and (seq controlled) (contains? conf "defaultOpen"))
              (catalog/reject! :mixed-control-mode {:id id}))
          initial (reduce (fn [props [dimension {:keys [controlled-prop change-callback payload-path]}]]
                            (when-not (and controlled-prop change-callback (contains? desired dimension))
                              (catalog/reject! :missing-controlled-value {:id id :dimension dimension}))
                            (assoc props controlled-prop (get desired dimension)
                                   change-callback
                                   (fn [payload]
                                     (when (running? runtime id generation)
                                       ((:control! runtime)
                                        {:target id :generation generation :dimension dimension
                                         :value (js->clj (reduce (fn [obj key] (when (some? obj) (aget obj key)))
                                                                  payload payload-path))})))))
                          conf controlled)
          js-props (clj->js initial)
          _ (aset js-props "id" (str "qs-" (:session runtime) "-" generation))
          _ (aset js-props "getRootNode" (fn [] (or @scope-root (:document runtime))))
          service (VanillaMachine. machine js-props)
          unsubscribe (invoke-js service "subscribe" [(fn [_] (publish! runtime id generation))])]
      (swap! (:live runtime) assoc id {:machine service :connect connect :definition definition
                                       :scope-root scope-root :unsubscribe unsubscribe
                                       :generation generation :status :created :revision (atom 0)})
      generation)))

(defn start! [runtime id generation host]
  (when (and (current? runtime id generation) (= :created (:status (entry runtime id))))
    (let [{:keys [machine scope-root]} (entry runtime id)
          root (.getRootNode host)]
      ;; Keep the mounted Document/ShadowRoot, not a live lookup via host.
      ;; After unmount host.getRootNode() can return a detached HTMLElement.
      (when-not (fn? (aget root "getElementById"))
        (catalog/reject! :invalid-dom-scope {:id id :generation generation}))
      (reset! scope-root root)
      (swap! (:live runtime) assoc-in [id :status] :running)
      (invoke-js machine "start" [])
      (publish! runtime id generation))))

(defn dispose! [runtime id generation]
  (when (current? runtime id generation)
    (let [{:keys [machine unsubscribe scope-root]} (entry runtime id)]
      (swap! (:live runtime) dissoc id)
      (unsubscribe)
      ;; In Vanilla 1.49 send() can already have queued work. Retire the
      ;; generation synchronously; stop after the microtask queue drains so
      ;; effects registered by queued work are also cleaned up. The old
      ;; machine only knows its generation-specific DOM IDs.
      (swap! (:retiring runtime) conj generation)
      (js/setTimeout
       (fn []
         (try
           (invoke-js machine "stop" [])
           (catch :default error
             (swap! (:diagnostics runtime) conj {:code :zag-stop-failed :id id :generation generation
                                                  :message (or (ex-message error) (str error))}))
           (finally
             (reset! scope-root nil)
             (swap! (:retiring runtime) disj generation))))
       0)
      true)))

(defn dispose-all! [runtime]
  (doseq [[id {:keys [generation]}] @(:live runtime)] (dispose! runtime id generation)))

(defn stats [runtime]
  {:live-machines (count @(:live runtime)) :retiring-machines (count @(:retiring runtime))
   :diagnostics @(:diagnostics runtime)})

(defn binding-for [runtime id]
  (when-let [{:keys [definition generation] :as e} (entry runtime id)]
    {:id id :definition definition :generation generation :api (api-for e)
     :current? #(running? runtime id generation)}))

(defn part-attrs [{:keys [definition api current?]} part args]
  (let [method (get-in definition [:parts part])]
    (when-not method (catalog/reject! :unknown-part {:part part}))
    (props/to-attrs (invoke-js api method (mapv clj->js args)) current?)))

(defn configure! [runtime id values]
  (let [patch (config-props values false)
        {:keys [machine]} (entry runtime id)]
    (when-not machine (catalog/reject! :unknown-instance {:target id}))
    (invoke-js machine "updateProps" [(clj->js patch)])
    ((:invalidate! runtime))))

(defn effect! [runtime {:keys [effect target generation dimension value]}]
  (when-not (running? runtime target generation)
    (catalog/reject! :instance-not-running {:target target}))
  (let [{:keys [machine definition] :as e} (entry runtime target)
        {:keys [controlled-prop write]} (get-in definition [:dimensions dimension])]
    (case effect
      :zag/configure-dimension (do (when-not controlled-prop (catalog/reject! :unsupported-control {:dimension dimension}))
                                   (invoke-js machine "updateProps" [(clj->js {controlled-prop value})]))
      :zag/write-dimension (do (when-not write (catalog/reject! :readonly-dimension {:dimension dimension}))
                               (invoke-js (api-for e) write [(clj->js value)]))
      (catalog/reject! :unknown-effect {:effect effect}))))
