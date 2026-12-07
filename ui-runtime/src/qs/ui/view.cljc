(ns qs.ui.view
  "Pure Hiccup. The lab renders a small region of the v1 topology, not a
   second copy of widget behavior or a full workbench renderer."
  (:require [qs.ui.catalog :as catalog]
            [qs.ui.design :as design]
            [qs.ui.semantic :as semantic]))

(defn- fill-template [template recipe slots]
  (letfn [(walk [node]
            (cond
              (and (vector? node) (= :qs/slot (first node))) (get slots (second node))
              (and (vector? node) (keyword? (first node)))
              (let [[tag attrs & children] node
                    attributes (if (map? attrs) attrs {})
                    children (if (map? attrs) children (rest node))
                    part (:qs/part attributes)
                    attributes (cond-> attributes
                                 part (assoc :class (design/slot-class recipe part))
                                 (= :indicator part) (assoc :aria-hidden "true"))]
                (into [tag attributes] (map walk) children))
              :else node))]
    (walk template)))

(defn- children-of [state id]
  (sort (keep (fn [[child {:keys [parent]}]] (when (= id parent) child)) (:instances state))))

(defn- instance-view [definitions state id]
  (let [{:keys [component title]} (get-in state [:instances id])
        surface (get-in definitions [:surfaces id])
        {:keys [template recipe]} (get-in definitions [:components component])
        form (get-in definitions [:templates template])]
    (when-not form (catalog/reject! :unimplemented-template {:id id :template template}))
    (let [values (get-in state [:observed id :values])
          body [:div {:class "qs-lab-pane-content"}
                (when (:description surface) [:p (:description surface)])
                (when (seq (:items surface))
                  (into [:ul] (map (fn [text] [:li text])) (:items surface)))
                (into [:div {:class "qs-lab-nested"}]
                      (map #(instance-view definitions state %)) (children-of state id))]
          filled (fill-template form recipe {:title (or title (:title surface) (str id)) :body body})]
      [:article {:replicant/key id :class "qs-lab-widget"}
       (update filled 1 assoc :qs/instance id)
       [:div {:class "qs-lab-observation"}
        [:code (str id)]
        [:span (str "open " (pr-str (:disclosure/open values)) " · visible " (pr-str (:presentation/visible values)))]]])))

(defn- option-button [key value active]
  [:button {:type "button" :aria-pressed (str (= active value))
            :data-qs-theme (when (= key :theme/mode) (name value))
            :data-qs-density (when (= key :theme/density) (name value))
            :on {:click [:lab/theme key value]}}
   (case value :dark "Dark" :light "Light" :compact "Compact" :comfortable "Comfortable")])

(defn render-app [definitions state context]
  (let [declared (mapv :instance (semantic/views-at definitions context :vloc/ilhs))
        ids (set declared)
        extras (->> (:instances state)
                    (keep (fn [[id spec]] (when (and (nil? (:parent spec)) (not (ids id))) id)))
                    sort)
        present (filter #(contains? (:instances state) %) (concat declared extras))
        mode (get-in state [:theme :theme/mode])
        density (get-in state [:theme :theme/density])]
    [:main {:class "qs-lab"}
     [:header {:class "qs-lab-header"}
      [:div [:p {:class "qs-lab-kicker"} "Quicksilver / UI Runtime"]
       [:h1 "Declarative Workbench"]
       [:p "A browser lab for the QS data model and the Zag bridge."]]
      [:div {:class "qs-lab-options"}
       [:div {:role "group" :aria-label "Color mode"}
        (option-button :theme/mode :dark mode) (option-button :theme/mode :light mode)]
       [:div {:role "group" :aria-label "Density"}
        (option-button :theme/density :compact density)
        (option-button :theme/density :comfortable density)]]]
     [:div {:class "qs-lab-main"}
      [:section {:class "qs-lab-panel" :aria-label "Workbench components"}
       [:div {:class "qs-lab-section-head"}
        [:h2 "Component instances"]
        [:button {:type "button" :on {:click [:cmd/explorer-toggle {}]}}
         (if (get-in state [:locations :vloc/ilhs :visible?]) "Hide location" "Show location")]]
       (into [:div {:class "qs-lab-components"
                    :hidden (not (get-in state [:locations :vloc/ilhs :visible?]))}]
             (map #(instance-view definitions state %)) present)]
      [:aside {:class "qs-lab-panel qs-lab-inspector" :aria-label "Semantic inspector"}
       [:h2 "Semantic inspector"]
       [:p "Desired state and observed state are separate. Only data is shown."]
       [:pre (pr-str {:desired (:desired state)
                      :observed (into (sorted-map) (map (fn [[id entry]] [id (:values entry)])) (:observed state))})]
       [:div {:class "qs-lab-options"}
        [:button {:type "button" :on {:click [:cmd/lab-open-disclosure {}]}} "Open workspace"]
        [:button {:type "button" :on {:click [:cmd/lab-close-disclosure {}]}} "Close workspace"]]
       (when-let [receipt (:last-receipt state)]
         [:p {:class "qs-lab-kicker"} (str "Last invocation: " (name (:status receipt)))])]]
     [:footer {:class "qs-lab-footer" :data-qs-ui-mode "declarative"}
      [:span "Runtime foundation · P0/P1 · v0.1 seed"]
      [:span {:class "qs-lab-mode" :data-qs-ui-mode "declarative" :title "UI hosting: declarative"} "ui-runtime"]]]))
