(ns qs.ui.design.css
  "Compile the supported QS recipe grammar without accepting raw CSS."
  (:require [clojure.string :as str]
            [qs.ui.design.value :as v]))

(def ^:private scope "[data-qs-runtime]")
(def ^:private cascade
  [:reset :tokens :base :recipes :variants :conditions :application-overrides])

(def ^:private runtime-properties
  ;; Recipe data may protect additional properties, but cannot unprotect these
  ;; or set logical equivalents/shorthands for Zag-owned geometry.
  #{:position :inset :inset-block :inset-inline :inset-block-start :inset-block-end
    :inset-inline-start :inset-inline-end :top :right :bottom :left :transform
    :translate :scale :rotate :z-index :pointer-events :width :height
    :inline-size :block-size :flex :flex-basis :flex-grow :flex-shrink :all})

(def ^:private style-grammar
  {:display #{:flex :inline-flex :grid :inline-grid :block :inline :inline-block}
   :flex-direction #{:row :row-reverse :column :column-reverse}
   :background-color :color :color :color :border-color :color :outline-color :color
   :gap :dimension :min-width :dimension :min-height :dimension :padding :dimension
   :padding-inline :dimension :padding-block :dimension :border-radius :dimension
   :border-width :dimension :outline-width :dimension
   :border-style #{:solid :dotted :dashed :double}
   :outline-style #{:solid :dotted :dashed :double}
   :font-family :font-family :font-size :dimension :font-weight :number :line-height :number})

(def ^:private pseudos #{:hover :focus :focus-visible :focus-within :active :disabled :checked})

(defn slot-class [recipe-id slot]
  (when-not (and (v/qualified-id? recipe-id) (v/slot-id? slot))
    (v/fail! :design/invalid-id "Expected a qualified recipe ID and an unqualified slot ID"
             {:recipe recipe-id :slot slot}))
  ;; Valid identifier segments never contain a double hyphen, so component/slot
  ;; boundaries cannot collide for IDs that themselves contain hyphens.
  (str "qs-" (namespace recipe-id) "--" (name recipe-id) "--" (name slot)))

(defn- token-var [id]
  (str "--qs-" (namespace id) "-" (name id)))

(defn- token-declarations [tokens]
  (let [variables
        (reduce (fn [variables [token {:keys [type value]}]]
                  (let [prefix (token-var token)
                        scalars (if (= type :typography)
                                  (map (fn [[field type]]
                                         [(str prefix "-" (name field)) type (get value field)])
                                       v/typography-fields)
                                  [[prefix type value]])]
                    (reduce (fn [result [variable type value]]
                              (when-let [owner (get-in result [variable :token])]
                                (v/fail! :design/name-collision "Two tokens generate the same CSS variable"
                                         {:variable variable :tokens [owner token]}))
                              (assoc result variable
                                     {:token token :css (v/css-value type value {:token token})}))
                            variables scalars)))
                (sorted-map) tokens)]
    (map (fn [[variable {:keys [css]}]] [variable css]) variables)))

(defn- attribute? [s]
  (and (string? s) (boolean (re-matches #"(?:aria|data)-[a-z][a-z0-9]*(?:-[a-z0-9]+)*" s))))

(defn- condition-selector [expr details]
  (let [invalid #(v/fail! :design/invalid-condition "Invalid or unsupported recipe condition"
                           (assoc details :when expr))]
    (when-not (vector? expr) (invalid))
    (let [[op a b] expr]
      (case op
        :pseudo (if (and (= 2 (count expr)) (pseudos a))
                  (str ":" (name a))
                  (invalid))
        :attr-present (if (and (= 2 (count expr)) (attribute? a))
                        (str "[" a "]")
                        (invalid))
        :attr (if (and (= 3 (count expr)) (attribute? a) (string? b)
                       (re-matches #"[A-Za-z0-9_-]*" b))
                (str "[" a "=\"" b "\"]")
                (invalid))
        :and (if (<= 3 (count expr))
               (apply str (map #(condition-selector % details) (subvec expr 1)))
               (invalid))
        (invalid)))))

(defn- recipe-ref [tokens grammar expr details]
  (let [[op token-id] expr]
    (when-not (and (= op :ref) (= 2 (count expr)) (v/qualified-id? token-id))
      (v/fail! :design/invalid-style "Only typed token references are supported in recipe values"
               (assoc details :expression expr)))
    (let [{:keys [type] :as token} (get tokens token-id)]
      (when-not token
        (v/fail! :design/missing-token "Recipe refers to a missing token" (assoc details :token token-id)))
      (when-not (= grammar type)
        (v/fail! :design/type-mismatch "Token type does not match the CSS property"
                 (assoc details :token token-id :expected grammar :actual type)))
      (str "var(" (token-var token-id) ")"))))

(defn- declarations [tokens protected style details]
  (v/map! style details)
  (mapv (fn [[property raw]]
          (let [details (assoc details :property property)
                grammar (get style-grammar property)]
            (when (protected property)
              (v/fail! :design/protected-property "Recipe cannot write a runtime-owned property" details))
            (when-not grammar
              (v/fail! :design/unsupported-property "Unsupported recipe CSS property" details))
            [(name property)
             (cond
               (and (vector? raw) (keyword? (first raw)))
               (recipe-ref tokens grammar raw details)

               (set? grammar)
               (if (grammar raw)
                 (name raw)
                 (v/fail! :design/invalid-style "Unsupported CSS keyword"
                          (assoc details :value raw :allowed grammar)))

               (and (= grammar :dimension) (number? raw) (zero? raw))
               "0"

               :else
               (v/css-value grammar (v/normalize grammar raw details) details))]))
        (sort-by (comp str key) style)))

(defn- rule [selector declarations]
  (when (seq declarations)
    (str "  " selector " {\n"
         (apply str (map (fn [[k x]] (str "    " k ": " x ";\n")) declarations))
         "  }\n")))

(defn- slot-selector [id slot suffix]
  (let [part (str "." (slot-class id slot) suffix)]
    (str scope part ",\n  " scope " " part)))

(defn- validate-composition! [recipes recipe-id recipe]
  (when (or (contains? recipe :slots) (contains? recipe :conditions))
    (v/fail! :design/unsupported-composition "Composite recipes cannot own slots or conditions"
             {:recipe recipe-id}))
  (doseq [[part target] (sort-by (comp str key) (v/map! (:composition recipe) {:recipe recipe-id}))]
    (when-not (and (v/slot-id? part) (v/qualified-id? target) (contains? recipes target))
      (v/fail! :design/invalid-composition "Composite part must reference an existing recipe"
               {:recipe recipe-id :part part :target target}))
    (let [target-recipe (v/map! (get recipes target) {:recipe target})]
      (when-not (and (contains? target-recipe :slots) (not (contains? target-recipe :composition)))
        (v/fail! :design/unsupported-composition "Composite parts must use slot recipes directly"
                 {:recipe recipe-id :part part :target target})))))

(defn- recipe-rules [recipes tokens protected [recipe-id recipe]]
  (let [details {:recipe recipe-id}]
    (v/known-keys! recipe #{:slots :conditions :composition :notes} details)
    (if (contains? recipe :composition)
      (do (validate-composition! recipes recipe-id recipe) {})
      (let [slots (v/map! (:slots recipe) details)
            conditions (get recipe :conditions [])]
        (when-not (vector? conditions)
          (v/fail! :design/invalid-condition "Recipe conditions must be ordered in a vector" details))
        {:recipes
         (into [] (keep (fn [[slot style]]
                          (rule (slot-selector recipe-id slot "")
                                (declarations tokens protected style (assoc details :slot slot)))))
               (sort-by (comp str key) slots))
         :conditions
         (into [] (keep (fn [[index condition]]
                          (let [details (assoc details :condition index)
                                {:keys [slot style] predicate :when}
                                (v/known-keys! condition #{:slot :when :style} details)
                                details (assoc details :slot slot)]
                            (when-not (and (v/slot-id? slot) (contains? slots slot))
                              (v/fail! :design/unknown-slot "Condition must refer to a declared slot" details))
                            (rule (slot-selector recipe-id slot (condition-selector predicate details))
                                  (declarations tokens protected style details)))))
               (map-indexed vector conditions))}))))

(defn- layer [id rules]
  (when (seq rules)
    (str "@layer qs-" (name id) " {\n" (apply str rules) "}\n")))

(defn compile-css [tokens recipes-doc]
  (v/schema! recipes-doc #{:recipes :cascade :protected-runtime-properties :notes} :recipes)
  (when-not (and (vector? (get recipes-doc :cascade cascade))
                 (= cascade (get recipes-doc :cascade cascade)))
    (v/fail! :design/unsupported-cascade "Expected the QS v0.1 cascade order"
             {:expected cascade :value (:cascade recipes-doc)}))
  (let [declared (get recipes-doc :protected-runtime-properties [])
        recipes (v/map! (:recipes recipes-doc) {:document :recipes :field :recipes})
        ordered-recipes (sort-by (comp str key) recipes)]
    (when-not (and (vector? declared) (every? v/slot-id? declared))
      (v/fail! :design/invalid-data "Protected runtime properties must be a vector of CSS keywords"
               {:value declared}))
    (doseq [[id _] ordered-recipes]
      (when-not (v/qualified-id? id)
        (v/fail! :design/invalid-id "Recipe IDs must be qualified CSS-safe keywords" {:recipe id})))
    (let [protected (into runtime-properties declared)
          rules (reduce #(merge-with into %1 (recipe-rules recipes tokens protected %2)) {} ordered-recipes)]
      (str "@layer " (str/join ", " (map #(str "qs-" (name %)) cascade)) ";\n"
           (when-let [vars (rule scope (token-declarations tokens))] (layer :tokens [vars]))
           (layer :recipes (:recipes rules))
           (layer :conditions (:conditions rules))))))
