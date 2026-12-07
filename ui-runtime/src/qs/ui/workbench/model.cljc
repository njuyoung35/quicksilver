(ns qs.ui.workbench.model
  "Pure workbench state helpers shared by the browser and tests."
  (:require [clojure.string :as str]))

(def initial-layout
  {:left? true :right? false :panel? true :ilhs 280 :bhs 220})

(def initial-state
  {:spaces [] :space nil :workbench nil :tree [] :pages [] :folders []
   :currentPath nil :text "" :savedText "" :dirty false :savedAt nil
   :overview nil :special {} :loading true :error nil :logs []
   :collapsed #{} :activity "explorer" :panel-tab "overview"
   :filter "" :layout initial-layout :palette false :palette-query "" :palette-index 0
   :theme {:theme/mode :dark :theme/density :compact}
   :ui-mode "declarative"})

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
                             :pageMeta :loading :error])))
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

(defn layout-style [layout]
  (str "--qs-wb-ilhs-w:" (:ilhs layout 280) "px;"
       "--qs-wb-bhs-h:" (:bhs layout 220) "px"))
