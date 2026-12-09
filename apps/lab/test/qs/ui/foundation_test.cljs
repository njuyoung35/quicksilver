(ns qs.ui.foundation-test
  (:require [cljs.test :refer-macros [deftest is testing]]
            [qs.ui.catalog :as catalog]
            [qs.ui.design.resources :as design-data]
            [qs.ui.props :as props]
            [qs.ui.scheduler :as scheduler]
            [qs.ui.seed :as seed]
            [qs.ui.semantic :as semantic]
            [qs.ui.view :as view]))

(defn error-code [f]
  (try (f) nil (catch :default error (:code (ex-data error)))))

(def definitions (delay (catalog/assemble seed/documents seed/demo)))
(def explorer :widget/explorer-disclosure)
(def controlled :widget/lab-controlled-disclosure)

(defn test-state []
  (let [defs @definitions]
    {:instances (into {} (map (fn [id]
                                [id {:component :ui/disclosure :generation 2 :status :running
                                     :policies (get-in defs [:policies id])}])) [explorer controlled])
     :locations (:locations defs) :desired {controlled {:disclosure/open false}}
     :observed {} :theme {:theme/mode :dark :theme/density :compact}}))

(deftest versioned-seed-and-extension-points
  (is (= catalog/document-ids (set (keys seed/documents))))
  (is (= :zag/collapsible (get-in @definitions [:components :ui/disclosure :engine])))
  (is (contains? (:components @definitions) :ui/splitter) "known, not claimed as executable")
  (is (= :plugin/runtime-lab
         (get-in @definitions [:contributions :view/lab-explorer-disclosure :plugin/id])))
  (is (= :invalid-document (error-code #(catalog/assemble (assoc-in seed/documents [:tokens :schema/version] 2)))))
  (is (= :missing-reference
         (error-code #(catalog/assemble (assoc-in seed/documents [:components :components :ui/disclosure :recipe] :recipe/missing)))))
  (is (= :contribution-conflict
         (error-code #(catalog/assemble seed/documents (assoc seed/demo :commands {:cmd/explorer-show {}})))))
  (is (= :mismatched-placement
         (error-code #(catalog/assemble seed/documents (assoc-in seed/demo [:contributions :view/lab-explorer-disclosure :location] :vloc/rhs))))))

(deftest source-spacing-keyword-compatibility-is-narrow
  (is (= {:key (keyword "space" "2") :literal ":space/2"}
         (design-data/read-v01 "{:key :space/2 :literal \":space/2\" ; ignore :space/3\n}")))
  (is (contains? (get-in seed/documents [:tokens :tokens]) (keyword "space" "1"))))

(deftest editor-layout-invariants-are-portable
  (let [{:keys [editor-layout editors]} (:workbench @definitions)]
    (is (= editor-layout (catalog/validate-editor-layout! editor-layout editors)))
    (is (= :invalid-split (error-code #(catalog/validate-editor-layout! (assoc editor-layout :weights [0.7 0.6]) editors))))
    (is (= :invalid-group (error-code #(catalog/validate-editor-layout!
                                        (assoc-in editor-layout [:children 0 :active] :editor/not-in-this-group) editors))))
    (is (= :duplicate-identity (error-code #(catalog/validate-editor-layout!
                                             (update-in editor-layout [:children 0 :tabs] conj :editor/commands) editors))))))

(deftest context-predicates-are-data-and-fail-closed
  (is (semantic/matches? {:a true :b :markdown} [:and [:ctx :a] [:= [:ctx :b] :markdown]]))
  (is (not (semantic/matches? {} [:not [:ctx :missing]])))
  (is (not (semantic/matches? {} [:unsafe/eval "true"])))
  (is (= [explorer controlled] (mapv :instance (semantic/views-at @definitions {:workspace/ready? true} :vloc/ilhs))))
  (is (empty? (semantic/views-at @definitions {} :vloc/ilhs))))

(deftest command-resolution-and-single-writer
  (let [state (test-state)
        machine (semantic/plan @definitions state {} [:cmd/lab-close-disclosure {}])
        owned (semantic/plan @definitions state {} [:op/disclosure-set controlled {:value true}])
        visibility (semantic/plan @definitions state {} [:cmd/explorer-toggle {}])]
    (is (= :op/disclosure-set (:operation machine)))
    (is (= [{:effect :zag/write-dimension :target explorer :generation 2
             :dimension :disclosure/open :value false}] (:effects machine)))
    (is (empty? (:updates machine)))
    (is (= :zag/configure-dimension (get-in owned [:effects 0 :effect])))
    (is (true? (get-in (semantic/apply-updates state (:updates owned)) [:desired controlled :disclosure/open])))
    (is (false? (get-in (semantic/apply-updates state (:updates visibility)) [:locations :vloc/ilhs :visible?])))
    (is (= :invalid-operation-args (error-code #(semantic/plan @definitions state {} [:op/disclosure-set explorer {:value "false"}]))))
    (is (= :unsupported-operation (error-code #(semantic/plan @definitions state {} [:op/input-set explorer {:value "n/a"}]))))
    (is (= :unsupported-directive (error-code #(semantic/plan @definitions state {} {:kind :goal :target explorer}))))
    (is (= :unknown-command (error-code #(semantic/plan @definitions state {} [:cmd/unknown {}]))))))

(deftest projection-drops-stale-generations-and-revisions
  (let [state (test-state)
        event {:target controlled :generation 2 :revision 3 :status :running :values {:disclosure/open true}}
        observed (semantic/observe state event)]
    (is (= state (semantic/observe state (assoc event :generation 1))))
    (is (= observed (semantic/observe observed (assoc event :revision 2))))
    (is (true? (get-in observed [:observed controlled :values :disclosure/open])))
    (is (false? (get-in observed [:desired controlled :disclosure/open])))
    (is (catalog/data-value? (view/render-app @definitions observed {:workspace/ready? true})))))

(deftest vanilla-prop-boundary
  (let [live? (atom true) hits (atom 0)
        attrs (props/to-attrs #js {"aria-expanded" false "hidden" false "data-state" "closed"
                                   "data-flag" "" "style" #js {"--height" "20px" "backgroundColor" "transparent"}
                                   "onclick" (fn [_] (swap! hits inc))} #(deref live?))]
    (is (= "false" (:aria-expanded attrs)))
    (is (false? (:hidden attrs)))
    (is (= "" (:data-flag attrs)))
    (is (= {:--height "20px" :background-color "transparent"} (:style attrs)))
    ((get-in attrs [:on :click]) nil)
    (reset! live? false)
    ((get-in attrs [:on :click]) nil)
    (is (= 1 @hits))
    (is (= :part-event-conflict (error-code #(props/merge-part {:on {:click [:other/do]}} attrs))))))

(deftest scheduler-coalesces-and-cancels
  (let [next-id (atom 0) frames (atom {}) hits (atom 0) reference (atom nil)
        sched (scheduler/create (fn [f] (let [id (swap! next-id inc)] (swap! frames assoc id f) id))
                                #(swap! frames dissoc %)
                                #(when (= 1 (swap! hits inc)) ((:request! @reference))))]
    (reset! reference sched)
    ((:request! sched))
    ((:request! sched))
    (is (= [1] (vec (keys @frames))))
    (let [f (get @frames 1)] (swap! frames dissoc 1) (f 0))
    (is (= {:commits 1 :pending-render? true} ((:stats sched))))
    (is (= [2] (vec (keys @frames))))
    ((:stop! sched))
    ((:request! sched))
    (is (empty? @frames))
    (is (= {:commits 1 :pending-render? false} ((:stats sched))))))
