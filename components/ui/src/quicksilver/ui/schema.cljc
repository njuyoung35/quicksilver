(ns quicksilver.ui.schema
  "Pure schemas for the UI token, layout, and Hiccup boundary.")

(def theme-mode [:enum :dark :light])
(def viewport [:enum :mobile :tablet :desktop])
(def css-var-name [:re #"^--[a-z0-9-]+$"])

(def css-var-map [:map-of css-var-name :string])

(defn- keyword-map? [value]
  (and (map? value)
       (every? keyword? (keys value))))

(defn hiccup-props? [value]
  (keyword-map? value))

(defn hiccup-node?
  "A small, strict Hiccup subset: strings, numbers, booleans, nil, and
  keyword-tagged vectors carrying a props map. Children recurse."
  [node]
  (cond
    (or (nil? node) (string? node) (number? node) (boolean? node)) true
    (and (vector? node)
         (keyword? (first node))
         (hiccup-props? (second node)))
    (every? hiccup-node? (drop 2 node))
    :else false))

(def hiccup-node
  [:fn {:error/message "expected Hiccup :tag props children..."} hiccup-node?])
(def hiccup-props
  [:fn {:error/message "expected keyword-keyed props map"} hiccup-props?])
(def hiccup-children [:vector hiccup-node])

(def container-spec
  [:map {:closed true}
   [:location :keyword]
   [:views [:vector :keyword]]])

(def view-spec
  [:map {:closed true}
   [:container :keyword]
   [:status [:enum :active :reserved]]])

(def number-map [:map-of viewport pos-int?])
(def boolean-map [:map-of viewport :boolean])

(def layout-spec
  [:map {:closed true}
   [:layout/version [:= 1]]
   [:layout/breakpoints
    [:map {:closed true}
     [:mobile pos-int?]
     [:tablet pos-int?]]]
   [:layout/locations
    [:map {:closed true}
     [:vloc/titlebar
      [:map {:closed true}
       [:kind [:= :titlebar]]
       [:height number-map]]]
     [:vloc/top-modes
      [:map {:closed true}
       [:kind [:= :mode-switch]]
       [:height number-map]
       [:visible? boolean-map]]]
     [:vloc/lhs
      [:map {:closed true}
       [:kind [:= :activity-bar]]
       [:width number-map]
       [:visible? boolean-map]]]
     [:vloc/ilhs
      [:map {:closed true}
       [:kind [:= :secondary-sidebar]]
       [:width number-map]
       [:min-width number-map]
       [:max-width number-map]
       [:visible? boolean-map]
       [:drawer
        [:map {:closed true}
         [:width-vw [:= 92]]
         [:max-width [:= 360]]
         [:edge-width [:= 32]]
         [:navigation [:= :footer]]]]]]
     [:vloc/main
      [:map {:closed true}
       [:kind [:= :main]]
       [:reading-max pos-int?]
       [:capture-max pos-int?]]]
     [:vloc/rhs
      [:map {:closed true}
       [:kind [:= :view-host]]
       [:width pos-int?]
       [:visible? [:= false]]]]
     [:vloc/bhs
      [:map {:closed true}
       [:kind [:= :panel-host]]
       [:height pos-int?]
       [:visible? [:= false]]]]
     [:vloc/sbar
      [:map {:closed true}
       [:kind [:= :status-bar]]
       [:height number-map]]]
     [:vloc/mobile-nav
      [:map {:closed true}
       [:kind [:= :bottom-nav]]
       [:height pos-int?]
       [:safe-area? [:= true]]]]]]
   [:layout/containers [:map-of :keyword container-spec]]
   [:layout/views [:map-of :keyword view-spec]]
   [:layout/controls
    [:map {:closed true}
     [:touch-target-min pos-int?]
     [:desktop-control-height pos-int?]]]])

(def button-props hiccup-props)
(def card-props hiccup-props)
(def textarea-props hiccup-props)
(def badge-props hiccup-props)
(def empty-props hiccup-props)
