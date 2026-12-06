(ns qs.objects
  "Object-index MVP for a space.

  This is the first slice of the object model discussed in the design:
  - time entries are append-only in `<space>/.qs/entries.edn`
  - the stateful space model lives in the visible page `Library/Objects.md`
  - the object index is a rebuildable projection over entries, pages, taxa and
    frames
  - @mentions and #tags are resolved against the index; unresolved handles are
    reported as aspiring objects.

  `.qs/` is for derived/cache/data storage. PIM design is visible in the space.
  Pages remain Markdown files; entries are time-anchored records; the visible
  model page owns taxonomy/frame state."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [qs.fs :as fs]
            [qs.spaces :as spaces]
            ["node:fs" :as node-fs]
            ["node:path" :as path]))

(def default-taxa
  "A deliberately small starter taxonomy. Space models own the live copy."
  {:capture {:handle "@capture" :label "Capture" :kind :category}
   :note {:handle "@note" :label "Note" :kind :category}
   :concept {:handle "@concept" :label "Concept" :kind :category}
   :person {:handle "@person" :label "Person" :kind :category}
   :project {:handle "@project" :label "Project" :kind :category}
   :task {:handle "@task" :label "Task" :kind :category}
   :area {:handle "@area" :label "Area" :kind :category}
   :event {:handle "@event" :label "Event" :kind :category}})

(def default-frames
  {:inbox {:handle "@inbox" :label "Inbox" :axis :recorded-at :order :desc}
   :atlas {:handle "@atlas" :label "Atlas" :axis :taxonomy}
   :calendar {:handle "@calendar" :label "Calendar" :axis :refers-to}
   :effort {:handle "@effort" :label "Effort" :axis :taxonomy}
   :archive {:handle "@archive" :label "Archive" :axis :lifecycle}})

(defn- now-iso []
  (.toISOString (js/Date.)))

(def model-page-path
  "Visible, space-owned object model. It is a Markdown page with an EDN block."
  "Library/Objects.md")

(def config-page-path
  "Reserved space configuration page."
  "config.md")

(defn- qs-dir [root]
  (path/join root ".qs"))

(defn- entries-file [root]
  (path/join (qs-dir root) "entries.edn"))

(defn- legacy-model-file [root]
  (path/join (qs-dir root) "model.edn"))

(defn- read-edn-file [file]
  (when (and file (node-fs/existsSync file))
    (try
      (edn/read-string (node-fs/readFileSync file "utf8"))
      (catch :default error
        (.error js/console (str "qs.objects: cannot read " file ": " (.-message error)))
        nil))))

(defn- default-model [space]
  {:space-model/version 1
   :space/id (str (random-uuid))
   :space/name space
   :taxa default-taxa
   :frames default-frames
   :handles {}
   :views {}
   :policies {:promotion/min-uses 3}})

(defn- normalize-model [model space]
  (cond-> model
    (nil? (:taxa model)) (assoc :taxa default-taxa)
    (nil? (:frames model)) (assoc :frames default-frames)
    (nil? (:space/id model)) (assoc :space/id (str "space:" space))
    (nil? (:handles model)) (assoc :handles {})
    (nil? (:views model)) (assoc :views {})
    (nil? (:policies model)) (assoc :policies {:promotion/min-uses 3})))

(defn- ensure-dir! [root rel]
  (node-fs/mkdirSync (path/join root rel) #js {:recursive true}))

(defn- model-page-text [model]
  (str "---\nqs/model: objects\n---\n\n"
       "# Object model\n\n"
       "This is the visible, stateful model for the space. Edit the EDN block to change taxa and frames.\n\n"
       "```edn\n"
       (pr-str model)
       "\n```\n"))

(defn- config-page-text []
  (str "---\nqs/config: space\n---\n\n"
       "# Space config\n\n"
       "Reserved space configuration page. The object MVP does not interpret these values yet.\n\n"
       "```edn\n{:space/config 1}\n```\n"))

(defn- model-block
  "Extracts the first fenced EDN block from the model page."
  [body]
  (when-let [matched (re-find #"(?s)```edn\s*\n(.*?)\n```" (str (or body "")))]
    (try
      (let [value (edn/read-string (nth matched 1))]
        (when (map? value) value))
      (catch :default error
        (.error js/console (str "qs.objects: cannot read model block: " (.-message error)))
        nil))))

(defn- legacy-model [cfg space]
  (when-let [root (spaces/space-root cfg space)]
    (read-edn-file (legacy-model-file root))))

(defn ensure-model-page!
  "Ensures the visible model page exists. Returns its space-relative path.

  If an older `.qs/model.edn` exists, it is migrated into the page once. An
  existing page is never overwritten."
  [cfg space]
  (when-let [root (spaces/space-root cfg space)]
    (if (spaces/read-page cfg space model-page-path)
      model-page-path
      (let [model (or (legacy-model cfg space) (default-model space))]
        (ensure-dir! root "Library")
        (when (spaces/write-page! cfg space model-page-path (model-page-text model))
          model-page-path)))))

(defn ensure-config-page!
  "Ensures the reserved config.md page exists. Returns its path when present."
  [cfg space]
  (when (and space (spaces/find-space cfg space))
    (if (spaces/read-page cfg space config-page-path)
      config-page-path
      (when (spaces/write-page! cfg space config-page-path (config-page-text))
        config-page-path))))

(defn ensure-model!
  "Reads the space model from the visible model page, seeding it on first use."
  [cfg space]
  (let [page-path (ensure-model-page! cfg space)
        page (when page-path (spaces/read-page cfg space page-path))
        saved (or (model-block (:body page))
                  (legacy-model cfg space)
                  (default-model space))]
    (normalize-model saved space)))

(defn read-entries
  "All entry maps from the sidecar log, oldest first."
  [cfg space]
  (if-let [root (spaces/space-root cfg space)]
    (let [file (entries-file root)]
      (if (node-fs/existsSync file)
        (->> (str/split-lines (node-fs/readFileSync file "utf8"))
             (keep (fn [line]
                     (let [line (str/trim line)]
                       (when (seq line)
                         (try
                           (let [value (edn/read-string line)]
                             (when (map? value) value))
                           (catch :default error
                             (.error js/console (str "qs.objects: skipping malformed entry: " (.-message error)))
                             nil))))))
             vec)
        []))
    []))

(defn- append-entry! [file entry]
  (node-fs/appendFileSync file (str (pr-str entry) "\n")))

(defn capture!
  "Appends one time entry. Returns the stored entry, or nil for empty text."
  [cfg space {:keys [text client zone recorded-at refers-to]}]
  (when-let [root (spaces/space-root cfg space)]
    (let [text (str/trim (str (or text "")))]
      (fs/ensure-dir! (qs-dir root))
      (when (seq text)
        (let [id (str (random-uuid))
              at (if (and (string? recorded-at) (seq recorded-at))
                   recorded-at
                   (now-iso))
              entry {:id id
                     :kind :entry
                     :text text
                     :recorded-at at
                     :recorded-by (let [value (str (or client ""))]
                                    (if (seq value) value "web"))
                     :recorded-zone (let [value (str (or zone ""))]
                                      (if (seq value) value "UTC"))
                     :received-at (now-iso)
                     :refers-to (let [value (str (or refers-to ""))]
                                  (when (seq value) value))
                     :revision (str "ev:" id)}]
          (append-entry! (entries-file root) entry)
          entry)))))

(defn- mention-pattern [sigil]
  (re-pattern (str "(?:^|[^A-Za-z0-9_" sigil "])" sigil "([A-Za-z0-9_./-]+)")))

(def ^:private at-pattern (mention-pattern "@"))
(def ^:private hash-pattern (mention-pattern "#"))

(defn- extract-mentions [text]
  (let [text (str (or text ""))]
    (concat
     (map (fn [match] {:kind :mention :handle (nth match 1)}) (re-seq at-pattern text))
     (map (fn [match] {:kind :tag :handle (nth match 1)}) (re-seq hash-pattern text)))))

(defn- unique-mentions [mentions]
  (->> mentions
       (reduce (fn [acc mention]
                 (let [key [(:kind mention) (:handle mention)]]
                   (if (some #(= key [(:kind %) (:handle %)]) acc)
                     acc
                     (conj acc mention))))
               [])
       vec))

(defn- page-title [rel]
  (str/replace rel #"\.(md|markdown)$" ""))

(defn- entry-title [text]
  (let [line (first (str/split-lines (str (or text ""))))
        line (str/trim (or line ""))]
    (if (> (count line) 80)
      (str (subs line 0 77) "...")
      line)))

(defn- ref-key [ref]
  (if (and (vector? ref) (= 2 (count ref)))
    (str (first ref) "/" (second ref))
    (str ref)))

(defn- object-handles
  "Builds the space-local handle table used by @mentions and #tags."
  [space-id model page-objects entry-objects]
  (let [taxa (:taxa model)
        frames (:frames model)
        taxa-handles
        (reduce
         (fn [handles [name taxon]]
           (let [ref [space-id (str "taxon:" (clojure.core/name name))]
                 handle (str/replace (or (:handle taxon) (str "@" (clojure.core/name name))) #"^@" "")]
             (-> handles
                 (assoc (str "@" handle) ref)
                 (assoc (str "#" handle) ref)
                 (assoc (str "@" (clojure.core/name name)) ref)
                 (assoc (str "#" (clojure.core/name name)) ref))))
         {}
         taxa)
        with-frames
        (reduce
         (fn [handles [name frame]]
           (let [ref [space-id (str "frame:" (clojure.core/name name))]
                 handle (str/replace (or (:handle frame) (str "@" (clojure.core/name name))) #"^@" "")]
             (assoc handles
                    (str "@" handle) ref
                    (str "@" (clojure.core/name name)) ref)))
         taxa-handles
         frames)
        with-pages
        (reduce
         (fn [handles page]
           (let [ref (:ref page)
                 title (:title page)
                 path (:path page)
                 basename (when path (path/basename path))
                 stems (keep (fn [value]
                               (when (and (string? value) (seq value))
                                 (str/replace value #"\.(md|markdown)$" "")))
                             [title basename])]
             (reduce (fn [acc stem] (if (contains? acc (str "@" stem)) acc (assoc acc (str "@" stem) ref)))
                     handles
                     stems)))
         with-frames
         page-objects)]
    ;; Entry ids are addressable too, which lets a Markdown page mention an entry.
    (reduce (fn [handles entry]
              (assoc handles (str "@" (second (:ref entry))) (:ref entry)))
            with-pages
            entry-objects)))

(defn- resolve-handle [handles kind handle]
  (let [key (str (if (= kind :tag) "#" "@") handle)]
    (or (get handles key)
        (when (= kind :tag) (get handles (str "@" handle))))))

(defn- resolve-mentions [handles ref kind text]
  (mapv (fn [mention]
          (let [target (resolve-handle handles (:kind mention) (:handle mention))]
            (assoc mention
                   :from ref
                   :target target
                   :status (if target :resolved :aspiring))))
        (unique-mentions (extract-mentions text))))

(defn- entry-object [space-id handles entry]
  (let [ref [space-id (:id entry)]
        mentions (resolve-mentions handles ref :entry (:text entry))]
    {:ref ref
     :kind :entry
     :mime "text/plain"
     :title (entry-title (:text entry))
     :text (:text entry)
     :recorded-at (:recorded-at entry)
     :recorded-by (:recorded-by entry)
     :recorded-zone (:recorded-zone entry)
     :received-at (:received-at entry)
     :refers-to (:refers-to entry)
     :revision (:revision entry)
     :mentions mentions
     :tags (->> mentions
                (filter #(= :tag (:kind %)))
                (mapv :handle))}))

(defn- special-page? [rel]
  (or (= rel model-page-path)
      (= rel config-page-path)))

(defn- page-object [space-id handles rel page]
  (let [ref [space-id (str "page:" rel)]
        special? (special-page? rel)
        mentions (if special?
                   []
                   (resolve-mentions handles ref :page (:body page)))]
    {:ref ref
     :kind :page
     :mime "text/markdown"
     :title (page-title rel)
     :path rel
     :text (:body page)
     :special special?
     :mentions mentions
     :tags (->> mentions
                (filter #(= :tag (:kind %)))
                (mapv :handle))}))

(defn- taxa-objects [space-id model]
  (mapv (fn [[name taxon]]
          {:ref [space-id (str "taxon:" (clojure.core/name name))]
           :kind :taxon
           :mime "application/edn"
           :title (or (:label taxon) (clojure.core/name name))
           :handle (:handle taxon)
           :taxon-kind (:kind taxon)})
        (:taxa model)))

(defn- frame-objects [space-id model]
  (mapv (fn [[name frame]]
          {:ref [space-id (str "frame:" (clojure.core/name name))]
           :kind :frame
           :mime "application/edn"
           :title (or (:label frame) (clojure.core/name name))
           :handle (:handle frame)
           :axis (:axis frame)})
        (:frames model)))

(defn inbox
  "Builds the object index and returns the payload used by the Time inbox."
  [cfg space]
  (when (and (string? space) (spaces/find-space cfg space))
    (let [model (ensure-model! cfg space)
          space-id (:space/id model)
          entries (read-entries cfg space)
          page-paths (or (spaces/pages cfg space) [])
          pages (keep (fn [rel]
                        (try
                          (when-let [page (spaces/read-page cfg space rel)]
                            {:path rel :body (:body page)})
                          (catch :default _ nil)))
                      page-paths)
          raw-entry-objects (mapv (fn [entry]
                                    {:ref [space-id (:id entry)]
                                     :path nil
                                     :title (entry-title (:text entry))
                                     :text (:text entry)})
                                  entries)
          handles (object-handles space-id model
                                 (mapv (fn [page]
                                         {:ref [space-id (str "page:" (:path page))]
                                          :title (page-title (:path page))
                                          :path (:path page)})
                                       pages)
                                 raw-entry-objects)
          entry-objects (mapv #(entry-object space-id handles %) entries)
          page-objects (mapv #(page-object space-id handles (:path %) %) pages)
          taxa (taxa-objects space-id model)
          frames (frame-objects space-id model)
          mentions (vec (mapcat :mentions (concat entry-objects page-objects)))
          backlinks (reduce (fn [acc mention]
                              (if-let [target (:target mention)]
                                (update acc (ref-key target) (fnil conj [])
                                        {:ref (:from mention)
                                         :kind (:kind mention)
                                         :handle (:handle mention)})
                                acc))
                            {}
                            mentions)]
      {:space space
       :space-id space-id
       :special (spaces/special-paths)
       :model-path model-page-path
       :config-path config-page-path
       :entries (vec (sort-by :recorded-at #(compare %2 %1) entry-objects))
       :pages page-objects
       :taxa taxa
       :frames frames
       :mentions mentions
       :backlinks backlinks
       :stats {:entries (count entry-objects)
               :pages (count page-objects)
               :taxa (count taxa)
               :frames (count frames)}})))

(defn refresh!
  "Alias used by the command layer; keeps the public surface explicit."
  [cfg space]
  (inbox cfg space))
