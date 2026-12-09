(ns qs.ui.design-test
  (:require [clojure.string :as str]
            [qs.ui.design :as design]
            #?(:clj [clojure.java.io :as io] :cljs [qs.ui.design.resources :as design-data])
            ;; Unlike clojure.edn, tools.reader accepts the numeric seed IDs.
            #?(:clj [clojure.tools.reader.edn :as edn])
            #?(:clj [clojure.test :refer [deftest is testing]]
               :cljs [cljs.test :refer-macros [deftest is testing]])))

(def ^:private seed-tokens
  #?(:clj (edn/read-string (slurp (io/resource "qs/ui/design/v0.1/tokens.edn")))
     :cljs design-data/tokens))
(def ^:private seed-recipes
  #?(:clj (edn/read-string (slurp (io/resource "qs/ui/design/v0.1/recipes.edn")))
     :cljs design-data/recipes))
(def ^:private provisional
  #?(:clj (edn/read-string (slurp (io/resource "qs/ui/design/themes/qs-provisional.edn")))
     :cljs design-data/theme))

(defn- seed-design [options]
  (design/compile-design seed-tokens seed-recipes provisional options))

(deftest original-seed-theme-snapshots
  (doseq [[mode bg fg] [[:dark "#151c29" "#edf3fa"] [:light "#f3f6fa" "#1b293b"]]
          [density space control size] [[:compact 4 28 13] [:comfortable 6 34 14]]]
    (testing (str mode " / " density)
      (let [{:keys [tokens constraints css]} (seed-design {:theme/mode mode :theme/density density})]
        (is (= 30 (count tokens)))
        (is (= {:type :color :value bg} (get tokens :color/bg)))
        (is (= fg (get-in tokens [:color/fg :value])))
        (is (= {:type :dimension :value {:value (* space 2) :unit :px}}
               (get tokens (keyword "space" "2"))))
        (is (= {:value control :unit :px} (get-in tokens [:size/control :value])))
        (is (= {:type :typography
                :value {:font-family ["system-ui" "sans-serif"] :font-size {:value size :unit :px}
                        :font-weight 400 :line-height 1.45}}
               (get tokens :typography/ui)))
        (is (= [:contrast/text :contrast/muted :contrast/selected :contrast/focus] (mapv :id constraints)))
        (is (every? :pass? constraints))
        (is (str/includes? css (str "--qs-color-bg: " bg ";")))
        (is (str/includes? css (str "--qs-typography-ui-font-size: " size "px;")))
        (is (str/includes? css ".qs-recipe--tree-view--item:hover[data-selected]"))
        (is (str/includes? css ".qs-recipe--disclosure--trigger:focus-visible"))
        (is (not (str/includes? css ".qs-recipe--command-palette--")))
        (is (not (str/includes? css "@import"))))))
  (is (= (seed-design {}) (seed-design {:theme/mode :dark :theme/density :compact})))
  (is (= :source/qs-provisional (get-in provisional [:provenance :source-id]))))

(def ^:private empty-recipes {:recipes {}})

(def ^:private demo-tokens
  {:tokens {:color/accent {:type :color :value [:value "#0AC"]}
            :space/pad {:type :dimension :value [:derive :scale/multiply
                                                [[:value {:value 0.1 :unit :rem}] [:value 3]]]}}})

(def ^:private demo-recipes
  {:recipes {:recipe/demo {:slots {:item {:padding [:ref :space/pad] :color [:ref :color/accent]}}
                           :conditions [{:slot :item :when [:and [:attr "aria-selected" "false"] [:pseudo :hover]]
                                         :style {:color "#123456"}}]}}})

(deftest deterministic-scoped-stylesheet
  (let [compile #(design/compile-design %1 %2 {} {})
        actual (compile demo-tokens demo-recipes)
        descending #(into (sorted-map-by (fn [a b] (compare (str b) (str a)))) %)]
    (is (= actual (compile (update demo-tokens :tokens descending)
                           (update-in demo-recipes [:recipes :recipe/demo :slots :item] descending))))
    (is (= "qs-recipe--demo--item" (design/slot-class :recipe/demo :item)))
    (is (not= (design/slot-class :recipe/demo-item :root) (design/slot-class :recipe/demo :item-root)))
    (is (= (str "@layer qs-reset, qs-tokens, qs-base, qs-recipes, qs-variants, qs-conditions, qs-application-overrides;\n"
                "@layer qs-tokens {\n"
                "  [data-qs-runtime] {\n"
                "    --qs-color-accent: #00aacc;\n"
                "    --qs-space-pad: 0.3rem;\n"
                "  }\n}\n"
                "@layer qs-recipes {\n"
                "  [data-qs-runtime].qs-recipe--demo--item,\n"
                "  [data-qs-runtime] .qs-recipe--demo--item {\n"
                "    color: var(--qs-color-accent);\n"
                "    padding: var(--qs-space-pad);\n"
                "  }\n}\n"
                "@layer qs-conditions {\n"
                "  [data-qs-runtime].qs-recipe--demo--item[aria-selected=\"false\"]:hover,\n"
                "  [data-qs-runtime] .qs-recipe--demo--item[aria-selected=\"false\"]:hover {\n"
                "    color: #123456;\n"
                "  }\n}\n")
           (:css actual)))))

(deftest declared-contrast-is-a-pair-check
  (let [pair {:id :contrast/example :type :contrast :foreground :color/fg :background :color/bg
              :algorithm :wcag/relative-luminance :minimum 4.5}
        token-doc {:tokens {:color/fg {:type :color :value [:value "#000"]}
                            :color/bg {:type :color :value [:value "#fff"]}}
                   :constraints [pair]}
        result #(first (:constraints (design/compile-design % empty-recipes {} {})))
        black-on-white (result token-doc)
        gray-on-white (result (assoc-in token-doc [:tokens :color/fg :value] [:value "#777"]))]
    (is (== 21 (:ratio black-on-white)))
    (is (:pass? black-on-white))
    (is (< 4.47 (:ratio gray-on-white) 4.49))
    (is (false? (:pass? gray-on-white)))))

(defn- error-data [f]
  (try (f) nil
       (catch #?(:clj clojure.lang.ExceptionInfo :cljs :default) e
         (or (ex-data e) (throw e)))))

(deftest typed-token-errors
  (let [compile #(design/compile-design {:tokens %} empty-recipes {} {})
        a :test/a
        b :test/b
        color (fn [expr] {:type :color :value expr})
        length (fn [expr] {:type :dimension :value expr})]
    (is (= {:code :design/token-cycle :token a :cycle [a b a]}
           (error-data #(compile {b (color [:ref a]) a (color [:ref b])}))))
    (doseq [[code definitions]
            [[:design/missing-token {a (color [:ref b])}]
             [:design/missing-input {a (color [:input :theme/unavailable])}]
             [:design/type-mismatch {a (color [:ref b]) b (length [:value {:value 1 :unit :px}])}]
             [:design/type-mismatch {a (color [:value "#12345678"])}]
             [:design/type-mismatch {a (length [:value {:value 2 :unit :deg}])}]
             [:design/type-mismatch {a (length [:derive :scale/multiply [[:value {:value 2 :unit :px}] "2"]])}]
             [:design/invalid-expression {a (length [:derive :scale/multiply [2]])}]
             [:design/unsupported-algorithm {a (length [:derive :type/modular-scale []])}]
             [:design/unsupported-expression {a (color [:external :source/custom "value"])}]
             [:design/name-collision {:alpha-beta/c (color [:value "#fff"])
                                      :alpha/beta-c (color [:value "#000"])}]]]
      (is (= code (:code (error-data #(compile definitions)))) (str code))))
  (is (= :design/unsupported-context
         (:code (error-data #(seed-design {:theme/density :dense})))))
  (is (= :design/missing-context
         (:code (error-data #(design/compile-design seed-tokens seed-recipes
                                                    (update provisional :modes dissoc :dark) {}))))))

(deftest restricted-recipe-errors
  (let [compile #(design/compile-design demo-tokens % {} {})
        slot-doc (fn [style] {:recipes {:recipe/demo {:slots {:item style}}}})
        condition-doc (fn [slot expr style]
                        {:recipes {:recipe/demo {:slots {:item {}}
                                                 :conditions [{:slot slot :when expr :style style}]}}})]
    (doseq [[code recipes]
            [[:design/protected-property (assoc (slot-doc {:width 0}) :protected-runtime-properties [])]
             [:design/protected-property (condition-doc :item [:pseudo :hover] {:pointer-events :none})]
             [:design/protected-property (slot-doc {:inset-inline-start 0})]
             [:design/protected-property (assoc (slot-doc {:padding 0}) :protected-runtime-properties [:padding])]
             [:design/unknown-slot (condition-doc :other [:pseudo :hover] {:padding 0})]
             [:design/invalid-condition (condition-doc :item [:attr "data-state" "a\"b"] {:padding 0})]
             [:design/invalid-condition (condition-doc :item [:attr-present "class"] {:padding 0})]
             [:design/invalid-condition (condition-doc :item [:pseudo :has] {:padding 0})]
             [:design/invalid-condition (condition-doc :item [:and [:pseudo :hover]] {:padding 0})]
             [:design/invalid-condition (condition-doc :item [:or [:pseudo :hover] [:pseudo :focus]] {:padding 0})]
             [:design/missing-token (slot-doc {:color [:ref :color/missing]})]
             [:design/type-mismatch (slot-doc {:min-height [:ref :color/accent]})]
             [:design/type-mismatch (slot-doc {:font-family ["Alpha; Beta"]})]
             [:design/unsupported-property (slot-doc {:background-image :none})]
             [:design/unsupported-cascade (assoc (slot-doc {}) :cascade [:recipes :tokens])]
             [:design/invalid-composition {:recipes {:recipe/demo {:composition {:child :recipe/absent}}}}]
             [:design/unsupported-fields {:recipes {:recipe/demo {:slots {} :variants {}}}}]]]
      (is (= code (:code (error-data #(compile recipes)))) (str code)))))
