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
            [qs.pim :as pim]
            [qs.spaces :as spaces]
            ["node:fs" :as node-fs]
            ["node:path" :as path]))

(def default-taxa
{:statement {:handle "@statement", :label "진술", :kind :category, :pim/id "PIM-016", :facets #{:content :tagged :cited :occurred}, :required #{:body :stance}}, :bookmark {:handle "@bookmark", :label "저장 링크", :kind :category, :pim/id "PIM-037", :facets #{:named :content :tagged :cited :source-backed :occurred}, :required #{:target-uri}}, :group {:handle "@group", :label "그룹", :kind :category, :pim/id "PIM-005", :facets #{:named :content :cited :tagged}, :required #{:title}}, :person {:handle "@person", :label "사람", :kind :category, :pim/id "PIM-004", :facets #{:named :content :cited :tagged}, :required #{:title}}, :place {:handle "@place", :label "장소", :kind :category, :pim/id "PIM-006", :facets #{:named :content :cited :tagged}, :required #{:title}}, :task {:handle "@task", :label "할 일", :kind :category, :pim/id "PIM-012", :facets #{:content :tagged :cited :tracked}, :required #{:title}, :defaults #:pim{:status :open}}, :tab-group {:handle "@tab-group", :label "저장 탭 묶음", :kind :category, :pim/id "PIM-038", :facets #{:named :content :tagged :cited :source-backed :occurred}, :required #{:source-ref :tabs}}, :publication {:handle "@publication", :label "인용 자료·판본", :kind :category, :pim/id "PIM-040", :facets #{:named :content :tagged :cited :source-backed}, :required #{:title}}, :archive-bundle {:handle "@archive-bundle", :label "보관 묶음", :kind :category, :pim/id "PIM-033", :facets #{:named :content :tagged :cited :materialized :source-backed}, :required #{:title :bundle-purpose :materials}, :defaults #:pim{:coverage {:state :unknown}}}, :observation {:handle "@observation", :label "자동 관측", :kind :category, :pim/id "PIM-039", :facets #{:content :tagged :cited :source-backed :occurred}, :required #{:source-ref :signal :occurred}}, :membership {:handle "@membership", :label "소속", :kind :category, :pim/id "PIM-015", :facets #{:content :cited :tagged}, :required #{:member :group-ref}, :defaults #:pim{:status :unknown}}, :note {:handle "@note", :label "노트", :kind :category, :pim/id "PIM-002", :facets #{:content :tagged :cited}, :required #{:body}}, :journal-entry {:handle "@journal-entry", :label "일지", :kind :category, :pim/id "PIM-034", :facets #{:content :tagged :cited :periodized :source-backed}, :required #{:period :body}}, :event {:handle "@event", :label "사건·일정", :kind :category, :pim/id "PIM-007", :facets #{:content :tagged :cited :scheduled :occurred}, :required #{:title}}, :timebox {:handle "@timebox", :label "시간 블록", :kind :category, :pim/id "PIM-008", :facets #{:content :cited :scheduled :occurred :tagged}, :required #{:title :scheduled}}, :review {:handle "@review", :label "회고", :kind :category, :pim/id "PIM-009", :facets #{:content :tagged :cited}, :required #{:body :review-period}}, :project {:handle "@project", :label "프로젝트", :kind :category, :pim/id "PIM-011", :facets #{:content :tagged :cited :tracked}, :required #{:title}, :defaults #:pim{:status :planned}}, :course {:handle "@course", :label "학기에 열린 과목", :kind :category, :pim/id "PIM-041", :facets #{:named :content :tagged :cited :periodized :source-backed}, :required #{:title}}, :conversation {:handle "@conversation", :label "대화", :kind :category, :pim/id "PIM-035", :facets #{:named :content :tagged :cited :source-backed}, :required #{:source-ref}}, :concept {:handle "@concept", :label "개념·주제", :kind :category, :pim/id "PIM-003", :facets #{:named :content :tagged :cited}, :required #{:title}}, :area {:handle "@area", :label "영역", :kind :category, :pim/id "PIM-010", :facets #{:named :content :tagged :cited}, :required #{:title}}, :artifact {:handle "@artifact", :label "자료", :kind :category, :pim/id "PIM-032", :facets #{:named :content :tagged :cited :materialized :source-backed :occurred}, :required #{:materials}}, :capture {:handle "@capture", :label "포착", :kind :category, :pim/id "PIM-001", :facets #{:content :tagged :cited :triageable :occurred}, :required #{:body}, :defaults #:pim{:triage :inbox}}, :collection {:handle "@collection", :label "컬렉션", :kind :category, :pim/id "PIM-014", :facets #{:content :tagged :cited}, :required #{:title}}, :decision {:handle "@decision", :label "결정", :kind :category, :pim/id "PIM-013", :facets #{:content :tagged :cited :occurred}, :required #{:body}}, :message {:handle "@message", :label "메시지", :kind :category, :pim/id "PIM-036", :facets #{:content :tagged :cited :source-backed :occurred}, :required #{:source-ref :conversation-ref}}}
)
(def default-frames
{:inbox {:handle "@inbox", :label "Inbox", :axis :recorded-at, :order :desc, :view :inbox}, :atlas {:handle "@atlas", :label "Atlas", :axis :taxonomy, :view :atlas}, :calendar {:handle "@calendar", :label "Calendar", :axis :time, :view :calendar}, :today {:handle "@today", :label "Today", :axis :time, :period :today, :view :today}, :efforts {:handle "@effort", :label "Efforts", :axis :taxonomy, :view :efforts}, :archive {:handle "@archive", :label "Archive", :axis :source, :view :archive}}
)
(def default-relations
{:represents {:label "내용을 담은 자료", :from #{:artifact}, :to :any, :pim/id "PIM-044", :description "PDF와 서지 판본, 캡처 화면과 저장 링크처럼 확인된 표현에서 피표현 대상으로 향한다. 변환 이력은 derived-from과 표현의 출처에서 조회한다."}, :derived-from {:label "파생됨", :from :any, :to :any, :pim/id "PIM-018", :acyclic true, :description "새로 작성한 기록에서 그 자료가 된 기존 기록으로 향한다."}, :participated-in {:label "참여함", :from #{:person :group}, :to #{:event}, :pim/id "PIM-023", :description "관측하거나 확인한 사건 참여를 기록한다."}, :attaches-to {:label "첨부됨", :from #{:artifact}, :to :any, :pim/id "PIM-043", :description "자료가 메시지·과제·일지 등에 첨부된 맥락을 연결한다. 같은 자료를 여러 맥락에 붙일 수 있다."}, :in-area {:label "영역에 속함", :from #{:project :task :note :artifact :journal-entry :event :course :bookmark}, :to #{:area}, :pim/id "PIM-020", :description "기록과 작업이 닿는 지속적인 책임이나 관심 범위를 연결한다."}, :related-to {:label "관련됨", :from :any, :to :any, :pim/id "PIM-019", :description "사용자가 지정한 연관. 역방향 탐색은 들어오는 간선을 읽는다."}, :part-of {:label "구성 부분", :from #{:tab-group :artifact :publication}, :to #{:tab-group :artifact :publication}, :pim/id "PIM-047", :acyclic true, :pairs #{[:tab-group :tab-group] [:artifact :artifact] [:publication :publication]}, :description "서브 탭 그룹, 자료 구성품, 책의 장처럼 자체 Ref를 가진 구성 부분에서 전체로 향한다."}, :in-collection {:label "컬렉션에 속함", :from :any, :to #{:collection}, :pim/id "PIM-025", :description "기록을 선택한 묶음에 포함한다."}, :for-course {:label "과목 관련", :from :any, :to #{:course}, :pim/id "PIM-045", :description "자료·할 일·행사·노트 등을 확인한 개설 과목에 연결한다."}, :supersedes {:label "새 결정으로 대체함", :from #{:decision}, :to #{:decision}, :pim/id "PIM-026", :acyclic true, :description "새 결정에서 이전 결정으로 향한다. 두 기록을 각각 다시 열 수 있다."}, :time-for {:label "시간을 배정함", :from #{:timebox}, :to #{:task :project :area}, :pim/id "PIM-022", :description "시간 블록을 집중할 대상에 연결한다."}, :for-group {:label "그룹 관련", :from :any, :to #{:group}, :pim/id "PIM-048", :description "자료나 작업을 관련 그룹과 연결한다. 행위자의 정식 소속은 Membership으로 보존한다."}, :in-bundle {:label "보관 묶음에서 발견됨", :from :any, :to #{:archive-bundle}, :pim/id "PIM-042", :acyclic true, :description "출처에서 확인한 구성 또는 별도 표시된 수집 근거를 연결한다. 사본이나 같은 경로 후보는 원래 출처를 각각 유지한다."}, :offered-by {:label "개설 기관", :from #{:course}, :to #{:group}, :pim/id "PIM-046", :description "과목의 개설 기관을 가리킨다."}, :for-project {:label "프로젝트 관련", :from #{:task :observation :note :journal-entry :event :review :conversation :artifact :capture :decision}, :to #{:project}, :pim/id "PIM-021", :description "관련 기록과 다음 행동을 프로젝트에서 이어 찾게 한다."}, :at-place {:label "일어난 장소", :from #{:event}, :to #{:place}, :pim/id "PIM-024", :description "사건의 장소를 연결한다."}, :about {:label "관하여", :from #{:statement :bookmark :publication :observation :note :journal-entry :review :course :artifact :capture :decision :message}, :to :any, :pim/id "PIM-017", :description "내용이 다루는 대상이나 주제를 연결한다."}}
)
(def default-facets
{:periodized #{:period}, :tracked #{:status :due}, :occurred #{:occurred}, :content #{:title :body}, :source-backed #{:source-ref :source-key :source-time :observed-at}, :cited #{:evidence}, :tagged #{:tags}, :triageable #{:triage}, :scheduled #{:scheduled}, :named #{:title :aliases}, :materialized #{:materials}}
)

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

(defn- default-model [cfg space]
  {:space-model/version 1
   :space/id (or (pim/persisted-space-id cfg space) (str (random-uuid)))
   :space/name space
   :taxa default-taxa
   :frames default-frames
   :relations default-relations
   :pim/facets default-facets
   :handles {}
   :views {}
   :policies {:promotion/min-uses 3}})

(defn- normalize-model [model space]
  (cond-> model
    (nil? (:taxa model)) (assoc :taxa default-taxa)
    (nil? (:frames model)) (assoc :frames default-frames)
    (nil? (:relations model)) (assoc :relations default-relations)
    (nil? (:pim/facets model)) (assoc :pim/facets default-facets)
    (nil? (:space/id model)) (assoc :space/id (str "space:" space))
    (nil? (:handles model)) (assoc :handles {})
    (nil? (:views model)) (assoc :views {})
    (nil? (:policies model)) (assoc :policies {:promotion/min-uses 3})))

(defn- ensure-dir! [root rel]
  (node-fs/mkdirSync (path/join root rel) #js {:recursive true}))

(defn- model-page-text [model]
  (str "---\nqs/model: objects\n---\n\n"
       "# Object model\n\n"
       "This is the visible, stateful model for the space. It uses the PIM vocabulary; edit the EDN block deliberately.\n\n"
       "```edn\n"
       (pr-str model)
       "\n```\n"))

(defn- config-page-text []
  (str "---\nqs/config: space\n---\n\n"
       "# Space config\n\n"
       "Reserved space configuration page. PIM import uses `.qs/imports` once the upload contract is adopted.\n\n"
       "```edn\n{:space/config 1\n :pim {:pack-version 2\n       :import {:staging \".qs/imports\"\n                :manifest \"manifest.edn\"}}}\n```\n"))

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
      (let [model (or (legacy-model cfg space) (default-model cfg space))]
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
                  (default-model cfg space))]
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
