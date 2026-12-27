(ns quicksilver.ui.api
  "Pure UI primitives, layout data, and theme tokens for the Quicksilver client."
  (:require [clojure.string :as str]
            [malli.core :as m]
            [quicksilver.ui.layout :as layout]
            [quicksilver.ui.schema :as schema]
            [quicksilver.ui.tokens :as tokens]))

(def theme-mode schema/theme-mode)
(def viewport schema/viewport)
(def hiccup-node schema/hiccup-node)
(def css-var-map schema/css-var-map)
(def layout-spec-schema schema/layout-spec)

(defn- with-class [props base]
  (let [provided (:class props)
        classes (->> (str/split (str base " " (or provided "")) #"\s+")
                     (remove str/blank?)
                     distinct)]
    (assoc props :class (str/join " " classes))))

(m/=> layout-spec [:=> [:cat] schema/layout-spec])
(defn layout-spec
  "Return the named workbench locations, sizes, visibility, and breakpoints."
  []
  layout/layout-spec)

(m/=> layout-vars [:=> [:cat schema/viewport] schema/css-var-map])
(defn layout-vars
  "Derive CSS custom properties for the selected viewport from layout-spec."
  [viewport-id]
  (layout/layout-vars viewport-id))

(m/=> theme-vars [:=> [:cat schema/theme-mode] schema/css-var-map])
(defn theme-vars
  "Return CSS custom properties for the light or dark theme."
  [mode]
  (let [colors (tokens/color-values mode)]
    {"--qs-color-surface" (:surface colors)
     "--qs-color-surface-raised" (:surface-raised colors)
     "--qs-color-text" (:text colors)
     "--qs-color-text-muted" (:text-muted colors)
     "--qs-color-border" (:border colors)
     "--qs-color-control-border" (:text-muted colors)
     "--qs-color-accent" (:accent colors)
     "--qs-color-selection" (:selection colors)
     "--qs-color-hover" (:hover colors)
     "--qs-color-focus" (:focus colors)
     "--qs-color-on-accent" (:on-accent colors)
     "--qs-color-danger" (:danger colors)
     "--qs-color-success" (:success colors)
     "--qs-font-ui" "system-ui, \"Apple SD Gothic Neo\", \"Noto Sans CJK KR\", sans-serif"
     "--qs-font-mono" "ui-monospace, SFMono-Regular, Consolas, monospace"
     "--qs-font-size-body" "16px"
     "--qs-font-size-meta" "13px"
     "--qs-font-size-small" "12px"
     "--qs-line-height" "1.5"
     "--qs-space-1" "8px"
     "--qs-space-2" "16px"
     "--qs-space-3" "24px"
     "--qs-space-4" "32px"
     "--qs-radius-card" "12px"
     "--qs-radius-control" "8px"
     "--qs-focus-ring" "2px"}))

(m/=> button
      [:=> [:cat schema/button-props schema/hiccup-children] schema/hiccup-node])
(defn button
  "Pure Hiccup button primitive. Props are passed through unchanged."
  [props children]
  (into [:button (merge {:type "button"} (with-class props "qs-button"))]
        children))

(m/=> card
      [:=> [:cat schema/card-props schema/hiccup-children] schema/hiccup-node])
(defn card
  "Pure Hiccup card region."
  [props children]
  (into [:section (with-class props "qs-card")] children))

(m/=> textarea [:=> [:cat schema/textarea-props] schema/hiccup-node])
(defn textarea
  "Pure Hiccup textarea primitive."
  [props]
  [:textarea (merge {:rows 4} (with-class props "qs-textarea"))])

(m/=> badge [:=> [:cat schema/badge-props :string] schema/hiccup-node])
(defn badge
  "Pure Hiccup status badge; callers also supply visible text."
  [props text]
  [:span (with-class props "qs-badge") text])
