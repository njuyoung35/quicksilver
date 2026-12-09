(ns qs.ui.workbench-test
  (:require [cljs.test :refer-macros [deftest is testing]]
            [qs.ui.workbench.model :as model]
            [qs.workbench.command-palette :as palette]))

(def spaces [{:name "notes"} {:name "archive"}])

(deftest route-selection
  (is (= {:space "notes" :path "a.md"} (model/parse-route "/s/notes/a.md" spaces)))
  (is (= {:space "archive" :path nil} (model/parse-route "/archive" spaces)))
  (is (nil? (model/parse-route "/" spaces)))
  (is (nil? (model/parse-route "/api/health" spaces)))
  (is (nil? (model/parse-route "/missing/page.md" spaces))))

(deftest patch-preserves-runtime-layout
  (let [state (assoc model/initial-state :layout {:ilhs 320 :bhs 180})
        patched (model/merge-patch state {:space "notes" :currentPath "index.md" :text "body"})]
    (is (= "notes" (:space patched)))
    (is (= "index.md" (:currentPath patched)))
    (is (= {:ilhs 320 :bhs 180} (:layout patched)))
    (is (= "" (:savedText patched)))))

(deftest tree-filter-and-breadcrumbs
  (let [tree [{:type "folder" :path "docs" :name "docs"
               :children [{:type "page" :path "docs/a.md" :name "a.md"}
                          {:type "page" :path "docs/b.md" :name "b.md"}]}
              {:type "page" :path "root.md" :name "root.md"}]]
    (is (= ["docs/b.md"] (mapv :path (model/filter-pages tree "b"))))
    (is (= [] (model/filter-pages tree "zzz")))
    (is (= ["docs"] (mapv :label (model/breadcrumbs "docs"))))
    (is (= ["docs" "a.md"] (mapv :label (model/breadcrumbs "docs/a.md"))))
    (is (= "docs/a.md" (:path (model/find-node tree "docs/a.md"))))))

(deftest palette-excludes-forms-and-unmet-required-args
  (let [workbench {:commands [{:id "palette/open" :title "Palette" :category "View"}
                              {:id "editor/save" :title "Save" :category "Editor"
                               :context [:space :path :text]
                               :args {:space {:required true} :path {:required true} :text {:required true}}}
                              {:id "file:new-file" :title "New" :category "File"
                               :form {:title "New"} :args {:name {:required true}}}
                              {:id "navigation/open-page" :title "Open" :category "Navigation"
                               :palette false :args {:path {:required true}}}]}
        ids (mapv :id (palette/palette-commands workbench))]
    (is (= ["editor/save" "palette/open"] ids))))

(deftest layout-style-is-data
  (is (= "--qs-wb-ilhs-w:280px;--qs-wb-bhs-h:220px"
         (model/layout-style {:ilhs 280 :bhs 220}))))

(deftest mobile-config-and-swipe-policy
  (let [state (assoc model/initial-state :workbench
                     {:devices {:mobile {:breakpoint 600
                                         :hide-containers ["lhs"]
                                         :drawer {:width "88%" :navigation :rail}}}})]
    (is (= 600 (:breakpoint (model/mobile-config state))))
    (is (= #{"lhs"} (model/hidden-containers state)))
    (is (= "88%" (get-in (model/mobile-config state) [:drawer :width])))
    (is (= :rail (get-in (model/mobile-config state) [:drawer :navigation])))
    (is (= :footer (get-in (model/mobile-config model/initial-state) [:drawer :navigation])))
    (is (= #{"lhs" "ilhs"} (model/drawer-containers state)))
    (is (= #{"rhs"} (model/right-drawer-containers state))))
  (is (= #{"lhs" "ilhs" "bhs" "rhs"} (model/hidden-containers model/initial-state)))
  (is (= {:x 5 :y 10} (model/edge-swipe-start 5 10 true false 28 390 false)))
  (is (nil? (model/edge-swipe-start 100 10 true false 28 390 false)))
  (is (some? (model/edge-swipe-start 100 10 true false 28 390 true)))
  (is (nil? (model/edge-swipe-start 5 10 false false 28 390 false)))
  (is (= :open-left (model/edge-swipe-end {:x 5 :y 10} 100 12 true 28 390 false false)))
  (is (= :open-right (model/edge-swipe-end {:x 385 :y 10} 290 12 true 28 390 false false)))
  (is (= :close-left (model/edge-swipe-end {:x 250 :y 10} 100 12 true 28 390 true false)))
  (is (nil? (model/edge-swipe-end {:x 250 :y 10} 100 200 true 28 390 true false))))

(deftest command-palette-labels-and-keybindings
  (is (= {:id "editor/save" :namespace "editor" :name "Save page"}
         (palette/command-parts {:id "editor/save" :title "Save page"})))
  (is (= "view: Toggle panel"
         (let [{:keys [namespace name]} (palette/command-parts {:id "view:toggle-panel" :title "Toggle panel"})]
           (str namespace ": " name))))
  (is (= "Ctrl+Shift+O" (palette/display-key "Mod-Shift-O")))
  (is (= "Ctrl+/" (palette/display-key "Ctrl-/")))
  (is (= "Ctrl+K"
         (palette/command-keybinding
          {:keybindings {"editor/save" "Ctrl-K"}
           :workbench {:commands [{:id "editor/save" :key "Mod-S" :title "Save page"}]}}
          "editor/save")))
  (is (= "Ctrl+Shift+O"
         (palette/command-keybinding
          {:workbench {:commands [{:id "objects/open-model" :key "Mod-Shift-O" :title "Open"}]}}
          "objects/open-model"))))

(deftest command-palette-engine
  (let [workbench {:commands [{:id "editor/save" :title "Save page" :category "Editor" :key "Mod-S"}
                              {:id "view:toggle-panel" :title "Toggle panel" :category "View"}
                              {:id "file:new-file" :title "New file" :category "File" :form {}}]}
        state {:workbench workbench :palette-query "" :palette-match :fuzzy}]
    (is (= ["editor/save" "view:toggle-panel"]
           (mapv :id (palette/visible-commands state))))
    (is (= ["view:toggle-panel"]
           (mapv :id (palette/visible-commands (assoc state :palette-query "toggle")))))
    (is (some #{"view:toggle-panel"}
              (mapv :id (palette/visible-commands (assoc state :palette-query "vtp" :palette-match :fuzzy)))))
    (is (= ["editor/save"]
           (palette/binding-conflicts (assoc state :keybindings {}) "Ctrl-S" "view:toggle-panel")))
    (is (= {:action :pending :pending {:command "editor/save" :remaining ["Ctrl+S"] :at 0}}
           (palette/chord-step {"editor/save" "Ctrl-K Ctrl-S"} nil "Ctrl+K" 0)))
    (is (= {:action :execute :command "editor/save"}
           (palette/chord-step {"editor/save" "Ctrl-K Ctrl-S"}
                               {:command "editor/save" :remaining ["Ctrl+S"] :at 0}
                               "Ctrl+S" 100)))))
