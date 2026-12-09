(ns qs.ui.workbench.model
  "Pure workbench state helpers shared by the browser and tests."
  (:require [clojure.string :as str]))

(def initial-layout
  {:left? true :right? false :panel? true :ilhs 280 :bhs 220
   :drawer false :right-drawer false})

(def default-mobile
  {:breakpoint 768
   :hide-containers ["lhs" "ilhs" "bhs" "rhs"]
   :drawer {:containers ["lhs" "ilhs"]
            :right-containers ["rhs"]
            :edge-width 32
            :width "92%"
            :navigation :footer
            :toggle true}})

(def initial-state
  {:spaces [] :space nil :workbench nil :tree [] :pages [] :folders []
   :currentPath nil :text "" :savedText "" :dirty false :savedAt nil
   :overview nil :special {} :loading true :error nil :logs []
   :collapsed #{} :activity "explorer" :panel-tab "overview"
   :filter "" :layout initial-layout :mobile? false
   :palette false :palette-query "" :palette-index 0
   :space-picker false :settings nil :create false :more false :page-menu false :editing? false
   :objects nil :objects-inbox false :keybindings {} :keybinding-editor nil
   :theme {:theme/mode :dark :theme/density :compact}
   :runtime "quicksilver"})

(defn- decode-path [path]
  #?(:clj path :cljs (js/decodeURIComponent path)))

(defn parse-route
  "Returns {:space :path} only when the first segment is a known space.
   `/s/<space>/<path>` and `/<space>/<path>` are both accepted."
  [pathname spaces]
  (let [parts (->> (str/split (str pathname) #"/") (remove str/blank?) vec)
        names (set (map :name spaces))]
    (when (seq parts)
      (let [[space path] (if (= "s" (first parts))
                           [(second parts) (str/join "/" (drop 2 parts))]
                           [(first parts) (str/join "/" (rest parts))])]
        (when (and (contains? names space) (not (str/blank? space)))
          {:space space :path (when-not (str/blank? path) (decode-path path))})))))

(defn merge-patch [state patch]
  (merge state (select-keys patch
                            [:space :workbench :tree :pages :folders :currentPath
                             :text :savedText :dirty :savedAt :overview :special
                             :pageMeta :objects :loading :error])))
(defn command-id [command]
  (cond
    (string? command) command
    (and (vector? command) (= "command" (first command))) (second command)
    :else nil))

(defn runnable-command?
  [command]
  (let [context (set (:context command))]
    (and (not= false (:palette command))
         (nil? (:form command))
         (every? (fn [[key spec]]
                   (or (not (:required spec))
                       (contains? context key)))
                 (:args command)))))

(defn palette-commands [workbench]
  (->> (:commands workbench)
       (filter runnable-command?)
       (sort-by (juxt #(or (:category %) "") #(or (:title %) "")))
       vec))

(defn breadcrumbs [path]
  (when-not (str/blank? path)
    (let [parts (str/split path #"/")]
      (mapv (fn [index part]
              {:label part :path (str/join "/" (subvec parts 0 (inc index)))})
            (range (count parts)) parts))))

(defn find-node [nodes path]
  (some (fn [node]
          (or (when (= path (:path node)) node)
              (when (= "folder" (:type node)) (find-node (:children node) path))))
        nodes))

(defn filter-pages [nodes query]
  (let [needle (str/lower-case (str/trim (or query "")))]
    (when-not (str/blank? needle)
      (letfn [(walk [nodes]
                (mapcat (fn [node]
                          (if (= "folder" (:type node))
                            (walk (:children node))
                            (when (and (= "page" (:type node))
                                       (str/includes? (str/lower-case (:path node)) needle))
                              [node])))
                        nodes))]
        (vec (walk nodes))))))

(defn visible-commands [state]
  (let [commands (palette-commands (:workbench state))
        query (str/lower-case (str/trim (or (:palette-query state) "")))]
    (if (str/blank? query)
      commands
      (filterv (fn [command]
                 (str/includes? (str/lower-case (str (or (:id command) "") " " (:title command) " " (:category command)))
                                query))
               commands))))

(defn mobile-config [state]
  (let [configured (get-in state [:workbench :devices :mobile] {})
        drawer (merge (:drawer default-mobile) (:drawer configured))]
    (merge default-mobile configured {:drawer drawer})))

(defn hidden-containers [state]
  (set (:hide-containers (mobile-config state))))

(defn drawer-containers [state]
  (set (get-in (mobile-config state) [:drawer :containers])))

(defn right-drawer-containers [state]
  (set (get-in (mobile-config state) [:drawer :right-containers])))

(defn- abs-delta [x] (if (neg? x) (- x) x))

(defn edge-swipe-start [x y mobile? overlay? edge width open?]
  (when (and mobile? (not overlay?))
    (let [near-left (<= x edge)
          near-right (>= x (- width edge))]
      (when (or open? near-left near-right)
        {:x x :y y}))))

(defn edge-swipe-end [gesture x y mobile? edge width left-open? right-open?]
  (when (and gesture mobile?)
    (let [dx (- x (:x gesture))
          dy (- y (:y gesture))]
      (when (and (>= (abs-delta dx) 48) (> (abs-delta dx) (abs-delta dy)))
        (cond
          (and left-open? (neg? dx)) :close-left
          (and right-open? (pos? dx)) :close-right
          (and (not left-open?) (not right-open?) (pos? dx) (<= (:x gesture) edge)) :open-left
          (and (not left-open?) (not right-open?) (neg? dx) (>= (:x gesture) (- width edge))) :open-right
          :else nil)))))

(defn layout-style [layout]
  (str "--qs-wb-ilhs-w:" (:ilhs layout 280) "px;"
       "--qs-wb-bhs-h:" (:bhs layout 220) "px"))

(defn command-parts
  "Splits a command id into the namespace and the human command name.
   Slash and colon are both accepted (`editor/save`, `view:toggle-panel`)."
  [command]
  (let [id (str (:id command))
        [namespace local] (cond
                            (str/includes? id "/") (str/split id #"/" 2)
                            (str/includes? id ":") (str/split id #":" 2)
                            :else [nil id])]
    {:id id
     :namespace (or namespace "command")
     :name (or (:title command) local id)}))

(defn display-key [key]
  (when (and (string? key) (not (str/blank? key)))
    (-> key
        (str/replace #"^Mod-" "Ctrl-")
        (str/replace "-" "+"))))

(defn command-keybinding
  "Resolves the best display keybinding for a command at runtime:
   local override, command key, then a matching view keybinding."
  [state command]
  (let [id (if (string? command) command (:id command))
        command (if (map? command)
                  command
                  (some #(when (= id (:id %)) %) (get-in state [:workbench :commands])))
        local (get (:keybindings state) id)
        direct (:key command)
        view-key (some (fn [view]
                         (some (fn [binding]
                                 (when (= id (:command binding)) (:key binding)))
                               (:keybindings view)))
                       (vals (get-in state [:workbench :views] {})))]
    (display-key (or local direct view-key))))
