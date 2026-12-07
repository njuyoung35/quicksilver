(ns qs.ui.workbench-test
  (:require [cljs.test :refer-macros [deftest is testing]]
            [qs.ui.workbench.model :as model]))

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
        ids (mapv :id (model/palette-commands workbench))]
    (is (= ["editor/save" "palette/open"] ids))))

(deftest layout-style-is-data
  (is (= "--qs-wb-ilhs-w:280px;--qs-wb-bhs-h:220px"
         (model/layout-style {:ilhs 280 :bhs 220}))))
