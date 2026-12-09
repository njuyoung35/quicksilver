(ns qs.ui.design.tokens
  "Resolve QS v0.1 token expressions and check opaque sRGB color pairs."
  (:require [qs.ui.design.value :as v]))

(def ^:private axes
  [[:theme/mode :modes [:dark :light] :dark]
   [:theme/density :densities [:compact :comfortable] :compact]])

(defn- theme-inputs [tokens-doc theme-doc options]
  (v/schema! theme-doc #{:theme/id :provenance :inputs :modes :densities} :theme)
  (let [axis-ids (set (map first axes))
        parameters (v/map! (get tokens-doc :parameters {}) {:document :tokens :field :parameters})
        defaults (into {} (keep (fn [[id parameter]]
                                  (v/map! parameter {:parameter id})
                                  (when (and (not (axis-ids id))
                                             (contains? parameter :default)
                                             (not= :unresolved (:default parameter)))
                                    [id (:default parameter)])))
                       (sort-by (comp str key) parameters))]
    (v/known-keys! options axis-ids {:document :design-options})
    (reduce (fn [inputs [axis field supported fallback]]
              (let [parameter (get parameters axis {})
                    choice (get options axis (get parameter :default fallback))
                    domain (get parameter :domain supported)]
                (when-not (and (vector? domain) (every? (set supported) domain)
                               (some #{choice} domain))
                  (v/fail! :design/unsupported-context "Unsupported theme context"
                           {:axis axis :choice choice :supported supported :domain domain}))
                (if (contains? theme-doc field)
                  (let [contexts (v/known-keys! (get theme-doc field) (set supported) {:field field})]
                    (when-not (contains? contexts choice)
                      (v/fail! :design/missing-context "Selected theme input set is missing"
                               {:axis axis :choice choice}))
                    (merge inputs (v/map! (get contexts choice) {:axis axis :choice choice})))
                  inputs)))
            (merge defaults (v/map! (get theme-doc :inputs {}) {:document :theme :field :inputs}))
            axes)))

(def ^:private resolution-policy
  {:missing :error :cycles :error :units :typed :context-order (mapv first axes)})

(def ^:private multiply-signature
  {:input [:dimension :number] :output :dimension :implementation :algorithm/dimension-multiply})

(defn- validate-settings! [tokens-doc]
  (let [resolution (v/known-keys! (get tokens-doc :resolution {}) (set (keys resolution-policy))
                                   {:document :tokens :field :resolution})]
    (doseq [[field expected] (sort-by (comp str key) resolution-policy)
            :when (not= expected (get resolution field expected))]
      (v/fail! :design/unsupported-resolution "Unsupported token resolution policy"
               {:field field :expected expected :value (get resolution field)})))
  (doseq [[id declaration] (sort-by (comp str key) (v/map! (get tokens-doc :algorithms {})
                                                          {:document :tokens :field :algorithms}))]
    (when-not (= :scale/multiply id)
      (v/fail! :design/unsupported-algorithm "Unsupported token derivation" {:algorithm id}))
    (v/known-keys! declaration (conj (set (keys multiply-signature)) :status :notes) {:algorithm id})
    (doseq [[field expected] (sort-by (comp str key) multiply-signature)
            :when (not= expected (get declaration field expected))]
      (v/fail! :design/unsupported-algorithm "Invalid :scale/multiply signature"
               {:algorithm id :field field :expected expected :value (get declaration field)}))))

(defn- arity! [expr n details]
  (when-not (= n (count expr))
    (v/fail! :design/invalid-expression "Wrong token expression arity"
             (assoc details :expression expr :arity (dec n)))))

(defn resolve-tokens [tokens-doc theme-doc options]
  (v/schema! tokens-doc #{:value-expressions :parameters :tokens :algorithms
                         :constraints :source-mappings :resolution :notes} :tokens)
  (validate-settings! tokens-doc)
  (let [registry (v/map! (:tokens tokens-doc) {:document :tokens :field :tokens})
        inputs (theme-inputs tokens-doc theme-doc options)
        parameters (:parameters tokens-doc)
        ids (sort-by str (keys registry))
        memo (volatile! (sorted-map))]
    (doseq [id ids]
      (when-not (v/qualified-id? id)
        (v/fail! :design/invalid-id "Token IDs must be qualified CSS-safe keywords" {:token id})))
    (letfn [(resolve-token [id path]
              (or (get @memo id)
                  (do
                    (when (some #{id} path)
                      (v/fail! :design/token-cycle "Cyclic token references"
                               {:token id :cycle (conj (vec (drop-while #(not= id %) path)) id)}))
                    (when-not (contains? registry id)
                      (v/fail! :design/missing-token "Referenced token does not exist"
                               {:token id :path (conj path id)}))
                    (let [path (conj path id)
                          details {:token id :path path}
                          {:keys [type value]} (v/known-keys! (get registry id)
                                                               #{:type :value :notes :provenance} details)]
                      (when-not (v/types type)
                        (v/fail! :design/unsupported-type "Unsupported design token type"
                                 (assoc details :type type)))
                      (let [typed-value
                            (if (and (= type :typography) (map? value))
                              (do (v/typography-shape! value details)
                                  (into {} (map (fn [[field field-type]]
                                                  [field (expression field-type (get value field)
                                                                     (assoc details :field field))]))
                                        v/typography-fields))
                              (expression type value details))
                            result {:type type :value typed-value}]
                        (vswap! memo assoc id result)
                        result)))))
            (argument [type arg details]
              (if (vector? arg)
                (expression type arg details)
                (v/normalize type arg details)))
            (expression [expected expr details]
              (when-not (and (vector? expr) (seq expr))
                (v/fail! :design/invalid-expression "Expected a token expression vector"
                         (assoc details :expression expr)))
              (let [[op arg args] expr]
                (case op
                  :value
                  (do (arity! expr 2 details)
                      (v/normalize expected arg details))

                  :ref
                  (do (arity! expr 2 details)
                      (when-not (v/qualified-id? arg)
                        (v/fail! :design/invalid-expression "Expected a qualified token ID"
                                 (assoc details :expression expr)))
                      (let [{:keys [type value]} (resolve-token arg (:path details))]
                        (when-not (= expected type)
                          (v/fail! :design/type-mismatch "Referenced token has the wrong type"
                                   (assoc details :ref arg :expected expected :actual type)))
                        value))

                  :input
                  (do (arity! expr 2 details)
                      (when-not (v/qualified-id? arg)
                        (v/fail! :design/invalid-expression "Expected a qualified input ID"
                                 (assoc details :expression expr)))
                      (let [details (assoc details :input arg)
                            declared (get-in parameters [arg :type])]
                        (when (and declared (not= expected declared))
                          (v/fail! :design/type-mismatch "Input has a different declared type"
                                   (assoc details :expected expected :actual declared)))
                        (when-not (contains? inputs arg)
                          (v/fail! :design/missing-input "Required theme input is missing" details))
                        (v/normalize expected (get inputs arg) details)))

                  :derive
                  (do (arity! expr 3 details)
                      (let [details (assoc details :algorithm arg)]
                        (when-not (= :scale/multiply arg)
                          (v/fail! :design/unsupported-algorithm "Unsupported token derivation" details))
                        (when-not (= expected :dimension)
                          (v/fail! :design/type-mismatch ":scale/multiply returns a dimension"
                                   (assoc details :expected expected :actual :dimension)))
                        (when-not (and (vector? args) (= 2 (count args)))
                          (v/fail! :design/invalid-expression ":scale/multiply takes a dimension and a number"
                                   (assoc details :expression expr)))
                        (let [base (argument :dimension (nth args 0) (assoc details :argument 0))
                              factor (argument :number (nth args 1) (assoc details :argument 1))]
                          (v/normalize :dimension (update base :value #(* (double %) (double factor)))
                                       details))))

                  (v/fail! :design/unsupported-expression
                           (if (= :external op)
                             "External token sources are not loaded; supply a theme input instead"
                             "Unsupported token expression")
                           (assoc details :expression expr :operator op)))))]
      (doseq [id ids] (resolve-token id []))
      @memo)))

(defn- linear-channel [hex]
  (let [n #?(:clj (Integer/parseInt hex 16) :cljs (js/parseInt hex 16))
        s (/ n 255.0)]
    (if (<= s 0.04045)
      (/ s 12.92)
      (let [x (/ (+ s 0.055) 1.055)]
        #?(:clj (Math/pow x 2.4) :cljs (js/Math.pow x 2.4))))))

(defn- luminance [hex]
  (+ (* 0.2126 (linear-channel (subs hex 1 3)))
     (* 0.7152 (linear-channel (subs hex 3 5)))
     (* 0.0722 (linear-channel (subs hex 5 7)))))

(defn contrast-results
  "Evaluate the seed's opaque sRGB pair checks, not UI accessibility or WCAG compliance."
  [tokens-doc tokens]
  (let [constraints (get tokens-doc :constraints [])]
    (when-not (vector? constraints)
      (v/fail! :design/invalid-constraint "Expected a vector of design constraints" {:value constraints}))
    (mapv (fn [constraint]
            (let [{:keys [id type foreground background algorithm minimum] :as constraint}
                  (v/known-keys! constraint #{:id :constraint/id :type :foreground :background
                                              :algorithm :minimum :scope :notes} {:document :constraints})
                  id (or id (:constraint/id constraint))
                  details {:constraint id :algorithm algorithm}]
              (when-not (and (= type :contrast) (= algorithm :wcag/relative-luminance))
                (v/fail! :design/unsupported-constraint "Unsupported design constraint" details))
              (when-not (and (v/qualified-id? id)
                             (= id (get constraint :constraint/id id))
                             (v/finite-number? minimum) (<= 1 minimum 21))
                (v/fail! :design/invalid-constraint "Expected a constraint ID and a minimum ratio from 1 to 21"
                         (assoc details :minimum minimum)))
              (let [color (fn [field token-id]
                            (let [details (assoc details :field field :token token-id)]
                              (when-not (v/qualified-id? token-id)
                                (v/fail! :design/invalid-constraint "Contrast requires qualified color token IDs"
                                         details))
                              (let [token (get tokens token-id)]
                                (when-not token
                                  (v/fail! :design/missing-token "Constraint refers to a missing token" details))
                                (when-not (= :color (:type token))
                                  (v/fail! :design/type-mismatch "Contrast constraints require opaque sRGB colors"
                                           (assoc details :expected :color :actual (:type token))))
                                (:value token))))
                    a (luminance (color :foreground foreground))
                    b (luminance (color :background background))
                    ratio (/ (+ (max a b) 0.05) (+ (min a b) 0.05))]
                (assoc constraint :id id :ratio ratio :pass? (>= ratio minimum)))))
          constraints)))
