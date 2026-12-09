(ns qs.workbench.command-palette
  "Pure command-palette engine: catalog filtering, namespace display, runtime
   keybinding resolution, conflict detection and chord sequencing.

   UI rendering and side effects stay in bundles/qs-workbench."
  (:require [clojure.string :as str]))

(defn- runnable? [command]
  (let [context (set (:context command))]
    (and (not= false (:palette command))
         (nil? (:form command))
         (every? (fn [[key spec]]
                   (or (not (:required spec))
                       (contains? context key)))
                 (:args command)))))

(defn palette-commands [workbench]
  (->> (:commands workbench)
       (filter runnable?)
       (sort-by (juxt #(or (:category %) "") #(or (:title %) "")))
       vec))

(defn command-parts [command]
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

(defn- view-keybindings [state]
  (into {}
        (for [view (vals (get-in state [:workbench :views] {}))
              binding (:keybindings view)
              :let [id (:command binding)]
              :when (and id (:key binding))]
          [id (:key binding)])))

(defn all-keybindings [state]
  (merge (into {}
               (for [command (get-in state [:workbench :commands])
                     :when (:key command)]
                 [(:id command) (:key command)]))
         (view-keybindings state)
         (:keybindings state)))

(defn command-keybinding [state command]
  (let [id (if (string? command) command (:id command))]
    (display-key (get (all-keybindings state) id))))

(defn binding-conflicts
  "Returns command ids already using `key`, excluding `ignore-id`.
   Comparison uses the rendered key form so Mod-S and Ctrl-S conflict."
  [state key ignore-id]
  (let [wanted (display-key key)]
    (->> (all-keybindings state)
         (remove (fn [[id _]] (= id ignore-id)))
         (filter (fn [[_ binding]] (= wanted (display-key binding))))
         (mapv first)
         sort)))

(defn- haystack [command]
  (let [{:keys [namespace name]} (command-parts command)]
    (str/lower-case (str (:id command) " " namespace " " name " " (:category command) " " (:title command)))))

(defn- substring-match? [query command]
  (str/includes? (haystack command) query))

(defn- token-match? [query command]
  (let [text (haystack command)]
    (every? #(str/includes? text %) (str/split query #"\s+"))))

(defn- fuzzy-match? [query command]
  (let [text (haystack command)]
    (loop [q (seq query) t (seq text)]
      (cond
        (empty? q) true
        (empty? t) false
        (= (first q) (first t)) (recur (next q) (next t))
        :else (recur q (next t))))))

(def ^:private match-fns
  {:substring substring-match?
   :token token-match?
   :fuzzy fuzzy-match?})

(defn match-modes [] (sort (keys match-fns)))

(defn visible-commands [state]
  (let [commands (palette-commands (:workbench state))
        query (str/lower-case (str/trim (or (:palette-query state) "")))
        mode (or (:palette-match state) :fuzzy)
        match (get match-fns mode substring-match?)]
    (if (str/blank? query)
      commands
      (->> commands
           (filter #(match query %))
           (sort-by (juxt #(or (:category %) "") #(or (:title %) "")))
           vec))))

(defn chord-parts [binding]
  (when (and (string? binding) (not (str/blank? binding)))
    (mapv display-key (str/split (str/trim binding) #"\s+"))))

(defn chord? [binding]
  (> (count (or (chord-parts binding) [])) 1))

(defn chord-step
  "Processes one normalized key against local keybindings.
   Returns {:action :execute :command id}, {:action :pending :pending map},
   or {:action :none}. Chords use spaces, e.g. \"Ctrl-K Ctrl-S\"."
  [bindings pending key now]
  (let [key (display-key key)
        timeout 1500
        pending (when (and pending (< (- now (:at pending)) timeout)) pending)
        entries (vec (for [[id binding] bindings
                           :let [parts (chord-parts binding)]
                           :when (seq parts)]
                       [id parts]))
        exact (some (fn [[id parts]] (when (= [key] parts) id)) entries)]
    (cond
      exact {:action :execute :command exact}

      (and pending (:remaining pending))
      (if (= key (first (:remaining pending)))
        (let [rest (vec (rest (:remaining pending)))]
          (if (empty? rest)
            {:action :execute :command (:command pending)}
            {:action :pending :pending {:command (:command pending) :remaining rest :at now}}))
        {:action :none})

      (seq entries)
      (when-let [[id parts] (first (filter (fn [[_ parts]] (= key (first parts))) entries))]
        (if (= 1 (count parts))
          {:action :execute :command id}
          {:action :pending :pending {:command id :remaining (vec (rest parts)) :at now}}))

      :else {:action :none})))
