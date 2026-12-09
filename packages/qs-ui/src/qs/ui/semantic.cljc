(ns qs.ui.semantic
  "Context predicates, invocation resolution and pure state reduction."
  (:require [qs.ui.catalog :as catalog]))

(def ^:private unknown ::unknown)

(defn- predicate-value [ctx form]
  (if-not (vector? form)
    form
    (let [[op & args] form
          [x y] args
          arity (count args)
          value #(predicate-value ctx %)]
      (case op
        :ctx (if (and (= arity 1) (keyword? x)) (get ctx x unknown) unknown)
        :not (if (= arity 1)
               (let [v (value x)] (if (boolean? v) (not v) unknown)) unknown)
        :and (let [values (mapv value args)]
               (cond (some false? values) false (and (seq values) (every? true? values)) true :else unknown))
        :or (let [values (mapv value args)]
              (cond (some true? values) true (and (seq values) (every? false? values)) false :else unknown))
        := (let [left (value x) right (value y)]
             (if (and (= arity 2) (not= unknown left) (not= unknown right)) (= left right) unknown))
        :member? (let [left (value x) right (value y)]
                   (if (and (= arity 2) (not= unknown left) (coll? right))
                     (boolean (some #(= left %) right)) unknown))
        unknown))))

(defn matches?
  "Only true enables a contribution. Unknown under :not is still unknown."
  [ctx form]
  (or (nil? form) (true? (predicate-value ctx form))))

(defn views-at [definitions ctx location]
  (->> (:provided-views definitions)
       (keep (fn [id]
               (let [entry (get-in definitions [:contributions id])]
                 (when (and (= :view (:kind entry)) (= location (:location entry))
                            (matches? ctx (:when entry)))
                   (assoc entry :contribution/id id)))))
       (sort-by (juxt #(get % :order 100) :contribution/id))
       vec))

(defn- resolve-expr [value args context]
  (cond
    (map? value) (into {} (map (fn [[k v]] [k (resolve-expr v args context)])) value)
    (vector? value)
    (case (first value)
      :arg (get args (second value))
      :context (get context (second value))
      :invocation/args args
      (mapv #(resolve-expr % args context) value))
    :else value))

(defn directive
  "Vectors are shorthand, not a second command model. The two aliases keep
   the v0.2 Collapsible REPL example readable."
  [request]
  (if (map? request)
    request
    (let [[id x y] (when (vector? request) request)]
      (cond
        (and (#{:disclosure/open :disclosure/close} id) (= 2 (count request)))
        {:kind :operation :op :op/disclosure-set :target x :args {:value (= :disclosure/open id)}}
        (and (catalog/id? id) (= "cmd" (namespace id)) (= 2 (count request)))
        {:kind :command :command id :args x}
        (and (catalog/id? id) (= "op" (namespace id)) (= 3 (count request)))
        {:kind :operation :op id :target x :args y}
        :else (catalog/reject! :invalid-directive {})))))

(defn- command-invocation [definitions state ctx {:keys [command args]}]
  (let [{:keys [params target invoke handler enabled-when] :as decl} (get-in definitions [:commands command])]
    (when-not decl (catalog/reject! :unknown-command {:command command}))
    (when-not (catalog/valid-value? params args)
      (catalog/reject! :invalid-command-args {:command command}))
    (when-not (matches? ctx enabled-when)
      (catalog/reject! :command-unavailable {:command command}))
    (let [target (resolve-expr target args ctx)]
      (cond
        invoke {:kind :operation :op (:op invoke) :target target
                :args (resolve-expr (:args invoke) args ctx)}
        (= :command/toggle-location handler)
        {:kind :operation :op :op/location-set-visible :target target
         :args {:value (not (get-in state [:locations target :visible?]))}}
        :else (catalog/reject! :unimplemented-command {:command command})))))

(defn- dimension-plan [definitions state {:keys [op target args]} [_ dimension]]
  (let [{:keys [component generation policies]} (get-in state [:instances target])
        component-def (get-in definitions [:components component])
        bound-ops (into #{} (mapcat #(get-in definitions [:capabilities % :operations])) (:capabilities component-def))
        policy (get policies dimension)
        binding (get-in component-def [:dimensions dimension])]
    (when-not generation (catalog/reject! :unknown-instance {:target target}))
    (when-not (and (contains? bound-ops op) binding)
      (catalog/reject! :unsupported-operation {:target target :op op}))
    (let [value (:value args)
          effect {:target target :generation generation :dimension dimension :value value}]
      (case [(:authority policy) (:binding policy)]
        [:application :controlled]
        (do (when-not (:controlled-prop binding)
              (catalog/reject! :unsupported-control {:target target :dimension dimension}))
            {:updates [{:path [:desired target dimension] :value value}]
             :effects [(assoc effect :effect :zag/configure-dimension)]})
        [:machine :uncontrolled]
        (do (when-not (:write binding)
              (catalog/reject! :readonly-dimension {:target target :dimension dimension}))
            {:updates [] :effects [(assoc effect :effect :zag/write-dimension)]})
        (catalog/reject! :readonly-dimension {:target target :dimension dimension})))))

(defn plan
  "Returns data updates and effects from a command or operation. Does not
   mutate state, address a JS method, or report an unobserved success."
  [definitions state ctx request]
  (let [request (directive request)
        invocation (if (= :command (:kind request))
                     (command-invocation definitions state ctx request)
                     request)
        {:keys [op target args]} invocation
        decl (get-in definitions [:operations op])]
    (when-not (= :operation (:kind invocation))
      (catalog/reject! :unsupported-directive {:kind (:kind invocation)}))
    (when-not decl (catalog/reject! :unknown-operation {:op op}))
    (when-not (catalog/valid-value? (:args decl) args)
      (catalog/reject! :invalid-operation-args {:op op}))
    (let [result (cond
                   (= :dimension/write (first (:binding decl)))
                   (dimension-plan definitions state invocation (:binding decl))
                   (= :reduce/location-visibility (:handler decl))
                   (do (when-not (contains? (:locations state) target)
                         (catalog/reject! :unknown-location {:target target}))
                       {:updates [{:path [:locations target :visible?] :value (:value args)}]
                        :effects []})
                   :else (catalog/reject! :unimplemented-operation {:op op}))]
      (assoc result :operation op :target target))))

(defn apply-updates [state updates]
  (reduce (fn [state {:keys [path value]}] (assoc-in state path value)) state updates))

(defn observe
  "A projection is never copied to :desired; stale generations and revisions
   are discarded even when an instance ID has been reused."
  [state {:keys [target generation revision values status]}]
  (let [instance (get-in state [:instances target])
        previous (get-in state [:observed target :revision] -1)]
    (if (and instance (= generation (:generation instance))
             (integer? revision) (< previous revision) (catalog/data-value? values))
      (-> state
          (assoc-in [:instances target :status] status)
          (assoc-in [:observed target] {:generation generation :revision revision :values values}))
      state)))
