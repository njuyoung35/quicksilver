(ns qs.ui.browser
  "Composition root for the P0/P1 lab. Functions are also usable from a
   shadow-cljs browser REPL. The console facade crosses the boundary as EDN."
  (:require [cljs.reader :as edn]
            [replicant.dom :as r]
            [qs.ui.catalog :as catalog]
            [qs.ui.design :as design]
            [qs.ui.hiccup :as hiccup]
            [qs.ui.scheduler :as scheduler]
            [qs.ui.seed :as seed]
            [qs.ui.semantic :as semantic]
            [qs.ui.view :as view]
            [qs.ui.workbench :as workbench]
            [qs.ui.zag :as zag]))

(defonce ^:private current (atom nil))
(def ^:private context {:workspace/ready? true})

(defn- request-render! [app] ((get-in app [:scheduler :request!])))

(defn- error-receipt [error]
  (let [data (ex-data error)]
    {:status :rejected
     :error (if (and data (catalog/data-value? data)) data
                {:code :adapter-error :message (or (ex-message error) (str error))})}))

(defn- invoke! [{:keys [definitions state bridge invocation] :as app} request]
  (let [invocation-id (swap! invocation inc)
        receipt (try
                  (let [{:keys [operation target updates effects]} (semantic/plan definitions @state context request)]
                    (doseq [{:keys [target generation]} effects]
                      (let [instance (get-in @state [:instances target])]
                        (when-not (and (= generation (:generation instance)) (= :running (:status instance)))
                          (catalog/reject! :instance-not-running {:target target}))))
                    (swap! state semantic/apply-updates updates)
                    (doseq [effect effects] (zag/effect! bridge effect))
                    {:status (if (seq effects) :dispatched :succeeded) :operation operation :target target})
                  (catch :default error (error-receipt error)))
        receipt (assoc receipt :invocation/id invocation-id)]
    (swap! state assoc :last-receipt receipt)
    (request-render! app)
    receipt))

(defn- control! [{:keys [definitions state] :as app} {:keys [target generation dimension value]}]
  (let [instance (get-in @state [:instances target])
        component-def (get-in definitions [:components (:component instance)])]
    (when (and (= generation (:generation instance))
               (= :application (get-in instance [:policies dimension :authority])))
      (when-let [op (->> (:capabilities component-def)
                         (mapcat #(get-in definitions [:capabilities % :operations]))
                         sort
                         (some #(when (= [:dimension/write dimension]
                                         (get-in definitions [:operations % :binding])) %)))]
        (invoke! app [op target {:value value}])))))

(defn- add-instance! [{:keys [definitions state bridge] :as app}
                      {:keys [id component type props parent title]} policies desired]
  (let [component (or component (when (= type :zag/collapsible) :ui/disclosure))
        definition (get-in definitions [:components component])]
    (when-not (and (catalog/id? id) definition (or (nil? title) (string? title))
                   (or (nil? type) (= type (:engine definition))))
      (catalog/reject! :invalid-instance {:id id :component component :type type}))
    (when-not (get-in definitions [:templates (:template definition)])
      (catalog/reject! :unimplemented-template {:component component}))
    (when (and parent (not (contains? (:instances @state) parent)))
      (catalog/reject! :unknown-parent {:target parent}))
    (when (>= (count (:instances @state)) 64) (catalog/reject! :lab-instance-limit {}))
    (let [generation (zag/create! bridge {:id id :definition definition :props (or props {})
                                          :policies policies :desired desired})]
      (swap! state (fn [s]
                     (cond-> (assoc-in s [:instances id] {:component component :status :created
                                                          :generation generation :policies policies
                                                          :parent parent :title title})
                       (seq desired) (assoc-in [:desired id] desired))))
      (request-render! app)
      {:id id :generation generation :status :created})))

(defn- remove-instance! [{:keys [state bridge] :as app} id]
  (let [instances (:instances @state)
        children (group-by (comp :parent val) instances)
        ids (when (contains? instances id)
              (reverse (tree-seq #(seq (get children %)) #(map key (get children %)) id)))]
    (if (seq ids)
      (do (swap! state (fn [s] (reduce (fn [s registry] (update s registry #(apply dissoc % ids)))
                                      s [:instances :desired :observed])))
          (doseq [child ids] (zag/dispose! bridge child (get-in instances [child :generation])))
          (request-render! app)
          {:status :disposed :id id})
      {:status :missing :id id})))

(defn- apply-theme! [{:keys [state style] :as app} options]
  (let [{:keys [css constraints]} (design/compile-design (:tokens seed/documents) (:recipes seed/documents)
                                                        seed/theme options)]
    (when-not (every? :pass? constraints)
      (catalog/reject! :design-constraint-failed {:constraints (vec (remove :pass? constraints))}))
    (set! (.-textContent style) css)
    (swap! state assoc :theme options)
    (request-render! app)))

(defn- declarative-view [{:keys [definitions state]}] (view/render-app definitions @state context))

(defn- commit! [{:keys [root bridge] :as app}]
  (r/render root (hiccup/bind-view bridge (declarative-view app))))

(defn- dom-dispatch! [{:keys [bridge state] :as app} event action]
  (let [[kind id generation] action]
    (case kind
      :runtime/mount (zag/start! bridge id generation (:replicant/node event))
      :runtime/unmount (zag/dispose! bridge id generation)
      :lab/theme (apply-theme! app (assoc (:theme @state) id generation))
      (invoke! app action))))

(defn- app [] (or @current (catalog/reject! :lab-not-initialized {})))

(defn inspect [id]
  (let [{:keys [definitions state]} (app)
        {:keys [instances desired observed]} @state]
    (when-let [{:keys [component generation status]} (get instances id)]
      (let [{:keys [engine capabilities]} (get-in definitions [:components component])]
        {:id id :component component :type engine :generation generation :status status
         :desired (get desired id {}) :observed (get-in observed [id :values] {})
         :capabilities capabilities}))))

(defn instances [] (mapv inspect (sort (keys (:instances @(:state (app)))))))
(defn view-tree [] (declarative-view (app)))
(defn types [] (:components (:definitions (app))))

(defn create! [spec]
  (when-not (and (map? spec) (catalog/data-value? spec)
                 (every? #{:id :component :type :props :parent :title} (keys spec)))
    (catalog/reject! :invalid-instance-spec {}))
  (add-instance! (app) spec {:disclosure/open {:authority :machine :binding :uncontrolled :persist :none}
                             :presentation/visible {:authority :derived :binding :observed :persist :none}} {}))

(defn dispatch! [request] (invoke! (app) request))
(defn dispose! [id] (remove-instance! (app) id))
(defn configure! [id props] (zag/configure! (:bridge (app)) id props) {:status :dispatched :id id})

(defn stats []
  (let [{:keys [bridge scheduler state]} (app)]
    (assoc (merge (zag/stats bridge) ((:stats scheduler))) :instances (count (:instances @state)))))

(defn- edn-call [f & inputs]
  (pr-str (try
            (apply f (map edn/read-string inputs))
            (catch :default error (error-receipt error)))))

(defn- expose-lab! []
  ;; Local browser lab, not a production extension/agent endpoint. No eval,
  ;; DOM references, hook registration or raw machine methods cross here.
  (aset js/window "qsRuntimeLab"
        #js {"inspect" #(edn-call inspect %) "instances" #(edn-call instances)
             "types" #(edn-call types) "viewTree" #(edn-call view-tree)
             "create" #(edn-call create! %) "dispatch" #(edn-call dispatch! %)
             "dispose" #(edn-call dispose! %) "configure" #(edn-call configure! %1 %2)
             "stats" #(edn-call stats)}))

(defn- stop! [{:keys [root scheduler bridge style]}]
  ((:stop! scheduler))
  (r/unmount root)
  (zag/dispose-all! bridge)
  (.remove style))

(defn init-lab! []
  (when-let [previous @current] (stop! previous))
  (let [root (.getElementById js/document "qs-root")
        style (.createElement js/document "style")
        definitions (catalog/assemble seed/documents seed/demo)
        state (atom {:instances {} :desired {} :observed {} :locations (:locations definitions)})
        instance (atom nil)
        scheduler (scheduler/create #(js/requestAnimationFrame %) #(js/cancelAnimationFrame %)
                                    #(commit! @instance))
        bridge (zag/runtime {:document js/document :observe! #(swap! state semantic/observe %)
                             :control! #(control! @instance %) :invalidate! (:request! scheduler)})
        app {:definitions definitions :state state :bridge bridge :scheduler scheduler
             :root root :style style :invocation (atom 0)}]
    (when-not root (catalog/reject! :missing-lab-root {}))
    (.appendChild (.-head js/document) style)
    (reset! instance app)
    (reset! current app)
    (r/set-dispatch! (fn [event action] (dom-dispatch! app event action)))
    (apply-theme! app {:theme/mode :dark :theme/density :compact})
    (doseq [id (distinct (map :instance (semantic/views-at definitions context :vloc/ilhs)))
            :when id]
      (add-instance! app (assoc (get-in definitions [:instances id]) :id id)
                     (get-in definitions [:policies id]) (get-in definitions [:desired id] {})))
    (expose-lab!)
    (request-render! app)))

(defn- surface []
  (or (.get (js/URLSearchParams. (.-search js/location)) "surface") "workbench"))

(defn ^:dev/after-load init! []
  (if (= "lab" (surface))
    (init-lab!)
    (do
      (when-let [previous @current]
        (stop! previous)
        (reset! current nil))
      (workbench/init!))))
