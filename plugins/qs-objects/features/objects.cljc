(ns qs-objects.features.objects
  "Object-index MVP module.

  Registers a small, generic object surface:
  - a Time inbox overlay for time-anchored entries
  - a titlebar button for the same surface
  - commands for opening the inbox, capturing an entry and refreshing the index

  The actual space model and entry log are space data; this feature only owns
  the metamodel/engine wiring."
  (:require [qs.commands :as commands]
            [qs.objects :as objects]
            [qs.spaces :as spaces]))

(defn- space-of [ctx args]
  (or (:space args)
      (get-in ctx [:client :space])
      (spaces/default-space (:cfg ctx))))

(defn- inbox-value [ctx args]
  (let [cfg (:cfg ctx)
        space (space-of ctx args)]
    (when (and space (spaces/find-space cfg space))
      (objects/inbox cfg space))))

(defn- tree-effect [cfg space]
  (let [{:keys [pages folders special]} (spaces/tree cfg space)]
    {:effect "store/patch"
     :value {"pages" (or pages [])
             "folders" (or folders [])
             "special" (or special {})}}))

(defn- with-tree [effects cfg space]
  (into [(tree-effect cfg space)] effects))

(defn- inbox-effects [ctx args]
  (if-let [value (inbox-value ctx args)]
    {:effects (with-tree [{:effect "store/patch" :value {"objects" value}}
                          {:effect "overlay/open" :view "objects-inbox"}]
                        (:cfg ctx) (space-of ctx args))}
    {:ok false :error (str "unknown space: " (space-of ctx args))}))

(defn- refresh-effects [ctx args]
  (if-let [value (inbox-value ctx args)]
    {:effects (with-tree [{:effect "store/patch" :value {"objects" value}}]
                        (:cfg ctx) (space-of ctx args))}
    {:ok false :error (str "unknown space: " (space-of ctx args))}))

(defn- open-special-page [ctx args ensure-page]
  (let [cfg (:cfg ctx)
        space (space-of ctx args)
        path (ensure-page cfg space)]
    (if-not path
      {:ok false :error (str "cannot open special page in space: " space)}
      (let [result (commands/execute! ctx "navigation/open-page"
                                      {:space space :path path :push false})]
        (update (dissoc result :id) :effects
                (fn [effects] (with-tree (or effects []) cfg space)))))))

(defn- open-model [ctx args]
  (open-special-page ctx args objects/ensure-model-page!))

(defn- open-config [ctx args]
  (open-special-page ctx args objects/ensure-config-page!))

(defn- capture-effects [ctx args]
  (let [cfg (:cfg ctx)
        space (space-of ctx args)
        entry (objects/capture! cfg space
                                {:text (:text args)
                                 :refers-to (:refers-to args)
                                 :recorded-at (:recorded-at args)
                                 :client (get-in ctx [:client :client])
                                 :zone (get-in ctx [:client :zone])})]
    (cond
      (not (and space (spaces/find-space cfg space)))
      {:ok false :error (str "unknown space: " space)}

      (nil? entry)
      {:ok false :error "entry text is required"}

      :else
      {:effects (with-tree [{:effect "store/patch" :value {"objects" (objects/inbox cfg space)}}
                            {:effect "overlay/open" :view "objects-inbox"}
                            {:effect "notify" :level "info" :message "captured entry"}]
                           cfg space)})))

{:manifest {:qs/feature 1
            :id "objects"
            :title "Objects"
            :version "0.1.0"
            :api 1
            :plugin-id "qs-objects"
            :views
            [{:qs/view 1
              :id "objects-inbox"
              :title "Time inbox"
              :type :objects/inbox
              :props {:placeholder "Write a time entry…"}
              :placements [{:container "overlay" :slot :items :order 5}]}
             {:qs/view 1
              :id "objects-time-button"
              :title "Time"
              :type :ui/icon-button
              :props {:title "Time inbox"
                      :icon "clock"
                      :command [:command :objects/open-inbox]}
              :placements [{:container "titlebar" :slot :toolbar :order 35}]}]}
 :commands
 [{:id "objects/open-inbox"
   :title "Open time inbox"
   :category "Objects"
   :icon "clock"
   :scope "global"
   :key "Mod-Shift-T"
   :context ["space" "client" "zone"]
   :handler inbox-effects}

  {:id "objects/open-model"
   :title "Open object model"
   :category "Objects"
   :icon "file-text"
   :scope "global"
   :key "Mod-Shift-O"
   :context ["space"]
   :handler open-model}

  {:id "objects/open-config"
   :title "Open space config"
   :category "Objects"
   :icon "file-text"
   :scope "global"
   :context ["space"]
   :handler open-config}

  {:id "objects/refresh"
   :title "Refresh object index"
   :category "Objects"
   :scope "global"
   :palette false
   :context ["space" "client" "zone"]
   :handler refresh-effects}

  {:id "objects/capture"
   :title "Capture time entry"
   :category "Objects"
   :icon "plus"
   :scope "global"
   :palette false
   :context ["space" "client" "zone"]
   :args {:text :string :refers-to :string :recorded-at :string}
   :handler capture-effects}]}
