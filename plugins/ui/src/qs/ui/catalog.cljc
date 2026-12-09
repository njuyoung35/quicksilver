(ns qs.ui.catalog
  "Pure definition assembly. A catalog entry is not a live implementation."
  (:require [clojure.set :as set]))

(def document-ids
  #{:components :workbench :state :capabilities :contributions :commands
    :tokens :recipes :design-sources})

(defn reject! [code data]
  (throw (ex-info (name code) (assoc data :code code))))

(defn id? [x]
  (and (keyword? x) (some? (namespace x))))

(defn finite? [x]
  (and (number? x) #?(:clj (Double/isFinite (double x)) :cljs (js/Number.isFinite x))))

(defn data-value? [x]
  (cond
    (or (nil? x) (boolean? x) (string? x) (keyword? x) (finite? x)) true
    (map? x) (every? (fn [[k v]] (and (or (string? k) (keyword? k)) (data-value? v))) x)
    (or (vector? x) (list? x) (set? x)) (every? data-value? x)
    :else false))

(defn valid-value? [schema value]
  (cond
    (= schema :boolean) (boolean? value)
    (= schema :string) (string? value)
    (= schema :keyword) (keyword? value)
    (= schema :number) (finite? value)
    (vector? schema)
    (let [[kind & spec] schema]
      (case kind
        :maybe (and (= 1 (count spec)) (or (nil? value) (valid-value? (first spec) value)))
        :vector (and (= 1 (count spec)) (vector? value)
                     (every? #(valid-value? (first spec) %) value))
        :enum (boolean (some #(= value %) spec))
        :map (and (map? value) (= (set (keys value)) (set (map first spec)))
                  (every? (fn [[k s]] (valid-value? s (get value k))) spec))
        false))
    :else false))

(defn- check-version! [id doc]
  (when-not (and (map? doc) (= 1 (:schema/version doc)) (data-value? doc))
    (reject! :invalid-document {:document id})))

(defn- ref! [registry id info]
  (when-not (and (id? id) (contains? registry id))
    (reject! :missing-reference (assoc info :reference id))))

(defn- unique! [kind ids]
  (when-not (= (count ids) (count (set ids)))
    (reject! :duplicate-identity {:kind kind :ids (vec ids)})))

(defn- orientation? [x] (contains? #{:horizontal :vertical} x))

(defn- layout-nodes [node]
  (let [{:keys [kind id orientation children weights tabs active]} node]
    (when-not (id? id) (reject! :invalid-layout-identity {:id id}))
    (case kind
      :group
      (do (when-not (and (vector? tabs) (every? id? tabs)
                         (if (seq tabs) (some #{active} tabs) (nil? active)))
            (reject! :invalid-group {:id id :tabs tabs :active active}))
          [node])
      :split
      (do (when-not (and (orientation? orientation)
                         (vector? children) (<= 2 (count children))
                         (vector? weights) (= (count weights) (count children))
                         (every? #(and (finite? %) (pos? %)) weights)
                         (< -1.0e-9 (- (reduce + weights) 1) 1.0e-9))
            (reject! :invalid-split {:id id :weights weights}))
          (into [node] (mapcat layout-nodes children)))
      (reject! :invalid-layout-kind {:id id :kind kind}))))

(defn validate-editor-layout!
  "Checks the seed invariants without a machine or DOM. Recursive EDN is a
   value tree; duplicate node IDs (including ancestor ID reuse) are rejected."
  [layout editors]
  (let [nodes (layout-nodes layout)
        tabs (vec (mapcat :tabs nodes))]
    (unique! :layout-node (map :id nodes))
    (unique! :editor-membership tabs)
    (doseq [tab tabs] (ref! editors tab {:kind :editor}))
    layout))

(defn- topology-entries [node]
  (when-not (vector? node) (reject! :invalid-topology {:node node}))
  (let [[kind x y & tail] node]
    (case kind
      :chrome (if (and (keyword? x) (= 2 (count node))) [[:chrome x]]
                  (reject! :invalid-topology {:node node}))
      :location (if (and (id? x) (= 2 (count node))) [[:location x]]
                    (reject! :invalid-topology {:node node}))
      :stack (if (and (orientation? x) (< 2 (count node)))
               (mapcat topology-entries (drop 2 node))
               (reject! :invalid-topology {:node node}))
      :split (if (and (id? x) (orientation? y) (<= 2 (count tail)))
               (into [[:split x]] (mapcat topology-entries tail))
               (reject! :invalid-topology {:node node}))
      (reject! :invalid-topology {:node node}))))

(defn- check-placement! [{:keys [locations containers instances components commands]} id entry]
  (let [{:keys [kind location container instance component command]} entry]
    (when-not (contains? #{:view :activity-item :menu-item :status-item} kind)
      (reject! :unknown-contribution-kind {:contribution id :kind kind}))
    (when location (ref! locations location {:contribution id :kind :location}))
    (when container
      (ref! containers container {:contribution id :kind :container})
      (when-not (= location (get-in containers [container :location]))
        (reject! :mismatched-placement {:contribution id :location location :container container})))
    (when instance (ref! instances instance {:contribution id :kind :instance}))
    (when component (ref! components component {:contribution id :kind :component}))
    (when command (ref! commands command {:contribution id :kind :command}))))

(defn- validate! [{:keys [components templates recipes dimensions capabilities operations
                          policies instances locations containers workbench commands contributions desired] :as catalog}]
  (doseq [[id {:keys [recipe dimensions capabilities children]}] components]
    (when recipe (ref! recipes recipe {:component id :kind :recipe}))
    (doseq [dimension (keys dimensions)]
      (ref! (:dimensions catalog) dimension {:component id :kind :dimension}))
    (doseq [cap capabilities] (ref! (:capabilities catalog) cap {:component id :kind :capability}))
    (doseq [child (vals children)] (ref! components child {:component id :kind :component})))
  (doseq [[id capability] capabilities]
    (doseq [d (:requires-dimensions capability)] (ref! dimensions d {:capability id :kind :dimension}))
    (doseq [op (:operations capability)] (ref! operations op {:capability id :kind :operation})))
  (doseq [[id {:keys [component]}] instances]
    (ref! components component {:instance id :kind :component}))
  (doseq [[id rules] policies]
    (ref! instances id {:kind :instance-policy})
    (let [component (get-in instances [id :component])]
      (doseq [[d {:keys [authority binding]}] rules]
        (ref! (get-in components [component :dimensions]) d {:instance id :kind :dimension-policy})
        (when-not (contains? #{[:application :controlled] [:application :commit-on-resize-end]
                               [:machine :uncontrolled] [:machine :observed] [:derived :observed]}
                             [authority binding])
          (reject! :invalid-authority {:instance id :dimension d :authority authority :binding binding})))))
  (doseq [[id values] desired [d v] values]
    (when-not (and (= :application (get-in policies [id d :authority]))
                   (valid-value? (get-in dimensions [d :schema]) v))
      (reject! :invalid-desired-state {:instance id :dimension d})))
  (let [entries (topology-entries (get-in workbench [:window :root]))]
    (unique! :topology-entry entries)
    (doseq [[kind id] entries :when (= kind :location)]
      (ref! locations id {:kind :topology-location})))
  (doseq [[location {:keys [active-container]}] locations :when active-container]
    (ref! containers active-container {:kind :container :location location})
    (when-not (= location (get-in containers [active-container :location]))
      (reject! :mismatched-active-container {:location location :container active-container})))
  (doseq [[id {:keys [location views]}] containers]
    (ref! locations location {:kind :container-location :container id})
    (doseq [view views] (ref! contributions view {:kind :container-view :container id})))
  (doseq [[id {:keys [component]}] (:editors workbench)]
    (ref! components component {:kind :editor-component :editor id}))
  (validate-editor-layout! (:editor-layout workbench) (:editors workbench))
  (doseq [[id command] commands :let [op (get-in command [:invoke :op])] :when op]
    (ref! operations op {:command id :kind :operation}))
  (doseq [[id entry] contributions] (check-placement! catalog id entry))
  (doseq [[id template] templates]
    (when-not (and (id? id) (vector? template)) (reject! :invalid-template {:template id})))
  catalog)

(defn- extend! [current proposed kind]
  (when-not (and (map? proposed) (every? id? (keys proposed)))
    (reject! :invalid-pack-registry {:kind kind}))
  (when-let [ids (seq (set/intersection (set (keys current)) (set (keys proposed))))]
    (reject! :contribution-conflict {:kind kind :ids (set ids)}))
  (merge current proposed))

(defn assemble
  "Assembles v1 documents plus an optional first-party pack. Reserved template,
   provider and engine IDs stay data until an implementation realizes them."
  ([docs] (assemble docs nil))
  ([docs pack]
   (doseq [id document-ids] (check-version! id (get docs id)))
   (when pack
     (check-version! :pack pack)
     (when-not (and (id? (:plugin/id pack)) (= "plugin" (namespace (:plugin/id pack))))
       (reject! :invalid-pack-identity {})))
   (let [wb (:workbench docs)
         s (:state docs)
         contributed (into {} (map (fn [[id entry]] [id (assoc entry :plugin/id (:plugin/id pack))]))
                           (:contributions pack))]
     (validate!
      {:components (get-in docs [:components :components])
       :templates (get-in docs [:components :template/examples])
       :recipes (get-in docs [:recipes :recipes])
       :dimensions (:dimensions s)
       :policies (extend! (:policies s) (or (:policies pack) {}) :policy)
       :desired (extend! (get-in s [:initial :desired]) (get-in pack [:initial :desired] {}) :desired)
       :capabilities (get-in docs [:capabilities :capabilities])
       :operations (get-in docs [:capabilities :operations])
       :commands (extend! (get-in docs [:commands :commands]) (or (:commands pack) {}) :command)
       :contributions (extend! (get-in docs [:contributions :contributions]) contributed :contribution)
       :provided-views (set (keys contributed))
       :surfaces (:surfaces pack)
       :workbench wb
       :locations (:locations wb)
       :containers (:containers wb)
       :instances (extend! (:instances wb) (or (:instances pack) {}) :instance)}))))
