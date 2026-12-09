(ns qs-workbench.modules.qs-page-picker
  "Page picker module: a self-contained overlay view plus its command.")

{:manifest {:qs/module 1
            :id "qs-page-picker"
            :title "Page picker"
            :version "0.1.0"
            :api 1
            :plugin-id "qs-workbench"
            :views
            [{:qs/view 1
              :id "page-picker"
              :title "Go to page"
              :type :picker/page
              :props {:placeholder "Search pages"}
              :placements [{:container "overlay" :slot :items :order 20}]}]}
 :commands
 [{:id "picker/open"
   :title "Go to page"
   :icon "file-search"
   :category "View"
   :scope "global"
   :key "Mod-K"
   :context []
   :handler (fn [_ _]
              {:effects [{:effect "overlay/open" :view "page-picker"}]})}]}
