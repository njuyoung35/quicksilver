(ns qs.ui.icons
  "Lucide icon data as pure Hiccup. The same icon package is used by the
   legacy client; only the renderer differs."
  (:require [clojure.string :as str]
            ["lucide" :as lucide]))

(def ^:private aliases
  {"sidebar-left" "PanelLeft"
   "sidebar-right" "PanelRight"
   "panel-left" "PanelLeft"
   "panel-right" "PanelRight"
   "panel-bottom" "PanelBottom"
   "save" "Save"
   "theme" "SunMoon"
   "sun-moon" "SunMoon"
   "clock" "Clock"
   "explorer" "FolderTree"
   "files" "Files"
   "search" "Search"
   "command" "Command"
   "chevron-left" "ChevronLeft"
   "chevron-up" "ChevronUp"
   "check" "Check"
   "settings" "Settings"
   "more" "Ellipsis"
   "objects" "Boxes"
   "plus" "Plus"
   "navigator" "PanelLeft"
   "calendar" "CalendarDays"
   "calendar-days" "CalendarDays"
   "close" "X"
   "x" "X"
   "menu" "Menu"
   "library" "Library"
   "file" "FileText"
   "file-text" "FileText"
   "file-plus" "FilePlus"
   "folder-plus" "FolderPlus"
   "folder" "Folder"
   "chevron-right" "ChevronRight"
   "chevron-down" "ChevronDown"
   "circle" "Circle"})

(defn- pascal [name]
  (if (re-find #"[A-Z]" name)
    name
    (apply str (map str/capitalize (str/split name #"-")))))

(defn- export-name [name]
  (get aliases name (pascal name)))

(defn- nodes [name]
  (let [export (export-name name)]
    (or (aget lucide export) (aget lucide "Circle"))))

(defn- node->hiccup [node]
  (let [[tag attrs] (js->clj node)]
    [(keyword tag)
     (into {} (map (fn [[key value]] [(keyword key) value])) attrs)]))

(defn icon
  "Returns an SVG Hiccup node. `name` accepts QS aliases or Lucide's PascalCase
   names. Unknown names fall back to Circle, matching the legacy helper."
  ([name] (icon name {}))
  ([name {:keys [size class] :or {size 16 class "qs-wb-icon"}}]
   (let [name (if (keyword? name) (str (symbol name)) (str name))]
     (into [:svg {:xmlns "http://www.w3.org/2000/svg"
                  :width size :height size :viewBox "0 0 24 24"
                  :fill "none" :stroke "currentColor" :stroke-width 2
                  :stroke-linecap "round" :stroke-linejoin "round"
                  :class class :aria-hidden "true" :focusable "false"}]
           (mapv node->hiccup (js->clj (nodes name)))))))
