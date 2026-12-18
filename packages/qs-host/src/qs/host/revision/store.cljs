(ns qs.host.revision.store
  "Git-backed revision store for one Space.

  The repository is a bare shadow repo under .qs/revisions/git. Markdown is
  scanned by us, hashed with `git hash-object --no-filters`, assembled into a
  tree through a temporary index, committed with `commit-tree`, and published
  with a compare-and-set `update-ref`. No worktree or .git directory is added
  to the Space."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [promesa.core :as p]
            [qs.revision.ids :as ids]
            [qs.revision.message :as message]
            [qs.revision.model :as model]
            [qs.revision.plan :as plan]
            [qs.host.revision.git :as git]
            [qs.host.revision.scan :as scan]
            ["node:crypto" :as crypto]
            ["node:fs" :as fs]
            ["node:path" :as path]))

(declare status)
(declare changes)

(def ^:private default-author
  {:name "Quicksilver" :email "quicksilver@quicksilver.local"})

(defn store-dir [space-root] (path/join space-root ".qs" "revisions"))
(defn git-dir [space-root] (path/join (store-dir space-root) "git"))
(defn store-file [space-root] (path/join (store-dir space-root) "store.edn"))
(defn receipts-dir [space-root] (path/join (store-dir space-root) "receipts"))
(defn tmp-dir [space-root] (path/join (store-dir space-root) "tmp"))
(defn lock-file [space-root] (path/join (store-dir space-root) "lock"))

(defn- ensure-dir! [dir]
  (fs/mkdirSync dir #js {:recursive true}))

(defn- now-iso []
  (.toISOString (js/Date.)))

(defn- temp-name [prefix]
  (str prefix "-" (.-pid js/process) "-" (js/Date.now) "-" (crypto/randomUUID)))

(defn read-store [space-root]
  (let [file (store-file space-root)]
    (when (fs/existsSync file)
      (try
        (edn/read-string (fs/readFileSync file "utf8"))
        (catch :default _ nil)))))

(defn- write-store! [space-root value]
  (ensure-dir! (store-dir space-root))
  (let [file (store-file space-root)
        tmp (str file ".tmp-" (crypto/randomUUID))]
    (fs/writeFileSync tmp (str (pr-str value) "\n"))
    (fs/renameSync tmp file)))

(defn mode [space-root]
  (or (:mode (read-store space-root)) :disabled))

(defn init!
  "Creates the shadow repository and store metadata. Read paths never call this."
  [space-root {:keys [mode] :or {mode :manual}}]
  (when-not (ids/mode? mode)
    (throw (ex-info "invalid revision mode" {:code :invalid-mode :mode mode})))
  (if (= :disabled mode)
    (do
      (ensure-dir! (store-dir space-root))
      (write-store! space-root
                    (merge {:revision/store 1
                            :mode :disabled
                            :created-at (now-iso)}
                           (read-store space-root)
                           {:mode :disabled}))
      (p/resolved (status space-root)))
    (p/let [_ (git/available?)
            _ (ensure-dir! (store-dir space-root))
            _ (ensure-dir! (receipts-dir space-root))
            _ (ensure-dir! (tmp-dir space-root))
            _ (if (fs/existsSync (git-dir space-root))
                (p/resolved nil)
                (git/init-bare! (git-dir space-root)))
            object-format (git/object-format (git-dir space-root))]
      (let [existing (read-store space-root)]
        (write-store! space-root
                      (merge {:revision/store 1
                              :algorithm :sha1
                              :object-format object-format
                              :created-at (now-iso)
                              :tracked ["**/*.md" "**/*.markdown"]
                              :limits {:max-file-bytes scan/max-file-bytes
                                       :max-files scan/max-files}}
                             existing
                             {:mode mode})))
      (status space-root))))

(defn head [space-root]
  (if-not (fs/existsSync (git-dir space-root))
    (p/resolved nil)
    (p/let [result (git/run! (git-dir space-root)
                             ["rev-parse" "--verify" "--quiet" "HEAD"]
                             {:allow-exit #{0 1}})]
      (when (zero? (:code result))
        (str/trim (str (:stdout result)))))))

(defn- tree-of [space-root rev]
  (p/let [result (git/run! (git-dir space-root)
                           ["rev-parse" (str rev "^{tree}")]
                           {})]
    (str/trim (str (:stdout result)))))

(defn- tree-entries
  "path -> blob id for a commit. Empty map for a missing revision."
  [space-root rev]
  (if-not rev
    (p/resolved {})
    (p/let [result (git/run! (git-dir space-root)
                             ["ls-tree" "-r" "-z" "--full-tree" rev]
                             {})]
      (let [records (str/split (str (:stdout result)) #"\u0000")]
        (into {}
              (for [record records
                    :when (seq record)
                    :let [[meta file] (str/split record #"\t" 2)
                          [_ _ sha] (str/split meta #" ")]
                    :when (and file sha)]
                [file sha]))))))

(defn- hash-paths!
  [space-root paths {:keys [write?] :or {write? true}}]
  (if (empty? paths)
    (p/resolved [])
    (p/let [args (if write?
                   ["hash-object" "-w" "--no-filters" "--stdin-paths"]
                   ["hash-object" "--no-filters" "--stdin-paths"])
            result (git/run! (git-dir space-root)
                             args
                             {:cwd space-root
                              :stdin (str (str/join "\n" paths) "\n")})]
      (let [lines (vec (str/split-lines (str (:stdout result))))]
        (when-not (= (count lines) (count paths))
          (throw (ex-info "git hashed a different number of files"
                          {:code :scan-changed
                           :paths (count paths)
                           :hashed (count lines)})))
        lines))))

(defn- build-tree!
  "Hashes paths and returns {:tree id :entries {path blob-id}}."
  [space-root paths]
  (p/let [hashes (hash-paths! space-root paths)
          index-file (path/join (tmp-dir space-root) (temp-name "index"))
          _ (ensure-dir! (tmp-dir space-root))
          index-text (->> (map vector paths hashes)
                          (map (fn [[file sha]]
                                 (str "100644 blob " sha "\t" file "\u0000")))
                          (apply str))
          index-input (js/Buffer.from index-text "utf8")
          env #js {"GIT_INDEX_FILE" index-file}]
    (-> (p/let [_ (git/run! (git-dir space-root)
                            ["update-index" "--add" "-z" "--index-info"]
                            {:cwd space-root :env env :stdin index-input})
                result (git/run! (git-dir space-root)
                                 ["write-tree"]
                                 {:cwd space-root :env env})]
          {:tree (str/trim (str (:stdout result)))
           :entries (zipmap paths hashes)})
        (.finally (fn [] (fs/unlink index-file (fn [_])))))))

(defn- commit-tree!
  [space-root tree parents message {:keys [author now]}]
  (let [author (merge default-author (or author {}))
        timestamp (if (instance? js/Date now)
                    (.toISOString now)
                    (str (or now (js/Date.))))
        args (into ["commit-tree" tree]
                   (mapcat (fn [parent] ["-p" parent]) parents))
        env #js {"GIT_AUTHOR_NAME" (:name author)
                 "GIT_AUTHOR_EMAIL" (:email author)
                 "GIT_COMMITTER_NAME" (:name author)
                 "GIT_COMMITTER_EMAIL" (:email author)
                 "GIT_AUTHOR_DATE" timestamp
                 "GIT_COMMITTER_DATE" timestamp}]
    (p/let [result (git/run! (git-dir space-root)
                             args
                             {:stdin (str message "\n") :env env})]
      (str/trim (str (:stdout result))))))

(defn- update-ref! [space-root new-commit old-commit]
  ;; An empty old value is the initial "must not exist" compare-and-set.
  (git/run! (git-dir space-root)
            ["update-ref" "refs/heads/main" new-commit (or old-commit "")]
            {}))

(defn- receipt-file [space-root operation-id]
  (path/join (receipts-dir space-root) (str operation-id ".edn")))

(defn read-receipt [space-root operation-id]
  (when-not (ids/operation-id? operation-id)
    (throw (ex-info "invalid operation id" {:code :invalid-operation-id})))
  (let [file (receipt-file space-root operation-id)]
    (when (fs/existsSync file)
      (try
        (edn/read-string (fs/readFileSync file "utf8"))
        (catch :default _ nil)))))

(defn- write-receipt! [space-root receipt]
  (ensure-dir! (receipts-dir space-root))
  (let [file (receipt-file space-root (:operation-id receipt))
        tmp (str file ".tmp-" (crypto/randomUUID))]
    (fs/writeFileSync tmp (str (pr-str receipt) "\n"))
    (fs/renameSync tmp file)))

(defn- acquire-lock! [space-root]
  (ensure-dir! (store-dir space-root))
  (let [file (lock-file space-root)
        try-once (fn try-once [attempt]
                   (p/create
                    (fn [resolve reject]
                      (let [fd (try
                                 (fs/openSync file "wx")
                                 (catch :default error
                                   (if (= "EEXIST" (.-code error))
                                     nil
                                     (throw error))))]
                        (if fd
                          (do
                            (fs/writeSync fd (str (.-pid js/process) " " (js/Date.now)))
                            (fs/closeSync fd)
                            (resolve file))
                          (let [stat (try (fs/statSync file) (catch :default _ nil))
                                stale? (and stat
                                            (> (- (js/Date.now) (.-mtimeMs stat)) 30000))]
                            (when stale?
                              (try (fs/unlinkSync file) (catch :default _ nil)))
                            (if (>= attempt 100)
                              (reject (ex-info "revision store is locked"
                                               {:code :revision-locked :lock file}))
                              (js/setTimeout
                               (fn []
                                 (-> (try-once (inc attempt))
                                     (.then resolve)
                                     (.catch reject)))
                               50))))))))]
    (try-once 0)))

(defn- release-lock! [file]
  (try
    (fs/unlinkSync file)
    (catch :default _ nil)))

(defn- parse-log-line [line]
  (let [[rev parents name email created-at message] (str/split line #"\u001f" 6)]
    (when (and rev (ids/full-rev? rev))
      {:rev rev
       :parents (if (str/blank? parents) [] (vec (str/split parents #" ")))
       :author {:name name :email email}
       :created-at created-at
       :message message})))

(defn log
  "Newest-first commit summaries. `before` is exclusive; `path` scopes to one file."
  [space-root {:keys [limit before q path] :or {limit 50}}]
  (when-not (and (integer? limit) (<= 1 limit 200))
    (throw (ex-info "limit must be between 1 and 200"
                    {:code :invalid-request :limit limit})))
  (when (and before (not (ids/full-rev? before)))
    (throw (ex-info "before must be a full commit id"
                    {:code :invalid-revision :before before})))
  (when (and path (not (ids/valid-path? path)))
    (throw (ex-info "invalid path" {:code :invalid-path :path path})))
  (p/let [current (head space-root)]
    (if-not current
      {:commits [] :more false}
      (let [args (cond-> ["log" (str "-n" (inc limit))
                          "--format=%H%x1f%P%x1f%an%x1f%ae%x1f%aI%x1f%s"]
                   before (conj (str before "^"))
                   q (conj (str "--grep=" q))
                   path (conj "--" path))]
        (-> (p/let [result (git/run! (git-dir space-root) args {})]
              (let [commits (->> (str/split-lines (str (:stdout result)))
                                 (keep parse-log-line)
                                 vec)
                    more (> (count commits) limit)]
                {:commits (vec (take limit commits)) :more more}))
            (.catch (fn [error]
                      (if (or (str/includes? (str (:stderr (ex-data error))) "unknown revision")
                              (str/includes? (str (:stderr (ex-data error))) "bad revision"))
                        {:commits [] :more false}
                        (throw error)))))))))

(defn- parse-name-status [text]
  (let [chunks (vec (str/split text #"\u0000"))]
    (loop [index 0 changes []]
      (if (>= index (count chunks))
        changes
        (let [status (nth chunks index)]
          (if (empty? status)
            (recur (inc index) changes)
            (let [code (subs status 0 1)
                  first-path (nth chunks (inc index) nil)
                  rename? (contains? #{"R" "C"} code)
                  path (if rename? (nth chunks (+ index 2) nil) first-path)
                  entry (when path
                          (cond-> {:path path
                                   :status (case code
                                             "A" :added
                                             "D" :deleted
                                             "R" :renamed
                                             "C" :added
                                             :modified)}
                            rename? (assoc :old-path first-path)))]
              (recur (+ index (if rename? 3 2))
                     (if entry (conj changes entry) changes)))))))))

(defn commit
  "One commit with its changes. Missing revisions return nil."
  [space-root rev]
  (when-not (ids/full-rev? rev)
    (throw (ex-info "invalid revision" {:code :invalid-revision :rev rev})))
  (p/let [result (git/run! (git-dir space-root)
                           ["show" "-s" "--format=%H%x1f%P%x1f%an%x1f%ae%x1f%aI%x1f%s" rev]
                           {:allow-exit #{0 128}})]
    (if-not (zero? (:code result))
      nil
      (when-let [entry (parse-log-line (str/trim (str (:stdout result))))]
        (p/let [changed (changes space-root rev)]
          (assoc entry :changes changed))))))

(defn- empty-tree [space-root]
  (p/let [result (git/run! (git-dir space-root) ["mktree"] {:stdin ""})]
    (str/trim (str (:stdout result)))))

(defn- tree-for [space-root rev]
  (if (= rev "WORKING")
    (p/let [entries (scan/scan space-root)
            built (build-tree! space-root (mapv :path entries))]
      (:tree built))
    (p/let [head (if (= rev "HEAD") (head space-root) rev)]
      (if head
        (tree-of space-root head)
        (empty-tree space-root)))))

(defn- working-diff
  [space-root {:keys [from to path]}]
  (p/let [to (or to "HEAD")
          from-tree (if from (tree-for space-root from) (empty-tree space-root))
          to-tree (tree-for space-root to)
          args (cond-> ["diff" "--no-color" "--no-ext-diff" "--no-textconv"
                       "--unified=3" from-tree to-tree]
                 path (conj "--" path))
          result (git/run! (git-dir space-root) args {:allow-exit #{0 1}})]
    (let [text (str (:stdout result))]
      (when-not (str/blank? text) text))))

(defn diff
  "Unified diff for a commit (`from` nil) or a from/to range. `WORKING`
  compares the current scanned Markdown tree; it writes no ref or commit."
  [space-root {:keys [from to path]}]
  (when (and from (not (ids/rev-or-head? from)))
    (throw (ex-info "invalid from revision" {:code :invalid-revision :rev from})))
  (when (and to (not (ids/rev-or-head? to)))
    (throw (ex-info "invalid to revision" {:code :invalid-revision :rev to})))
  (when (and path (not (ids/valid-path? path)))
    (throw (ex-info "invalid path" {:code :invalid-path :path path})))
  (if (or (= from "WORKING") (= to "WORKING"))
    (working-diff space-root {:from from :to to :path path})
    (let [to (or to "HEAD")
          args (if from
                 (cond-> ["diff" "--no-color" "--no-ext-diff" "--no-textconv"
                          "--unified=3" from to]
                   path (conj "--" path))
                 (cond-> ["diff-tree" "-p" "--root" "--no-commit-id" "--no-color"
                          "--no-ext-diff" "--no-textconv" "--unified=3" to]
                   path (conj "--" path)))]
      (p/let [result (git/run! (git-dir space-root) args {:allow-exit #{0 1}})]
        (let [text (str (:stdout result))]
          (when-not (str/blank? text) text))))))

(defn changes
  "Changes introduced by one commit, relative to its parent (or empty tree)."
  [space-root rev]
  (when-not (ids/full-rev? rev)
    (throw (ex-info "invalid revision" {:code :invalid-revision :rev rev})))
  (p/let [result (git/run! (git-dir space-root)
                           ["diff-tree" "--no-commit-id" "--name-status" "-r" "--root" "-z" rev]
                           {:allow-exit #{0 1}})]
    (if (zero? (:code result))
      (parse-name-status (str (:stdout result)))
      [])))

(defn show
  "Exact bytes of a file at a revision, or nil when that path is absent."
  [space-root rev file]
  (when-not (ids/full-rev? rev)
    (throw (ex-info "invalid revision" {:code :invalid-revision :rev rev})))
  (when-not (ids/valid-path? file)
    (throw (ex-info "invalid path" {:code :invalid-path :path file})))
  (p/let [result (git/run! (git-dir space-root)
                           ["show" (str rev ":" file)]
                           {:allow-exit #{0 1 128}})]
    (if (zero? (:code result))
      (:stdout result)
      (let [stderr (str (:stderr result))]
        (if (or (str/includes? stderr "does not exist")
                (str/includes? stderr "exists on disk, but not in")
                (str/includes? stderr "invalid object name")
                (str/includes? stderr "bad revision"))
          nil
          (throw (ex-info "cannot read file at revision"
                          {:code :git-failed :stderr stderr})))))))

(defn- current-entries [space-root]
  (p/let [entries (scan/scan space-root)
          paths (mapv :path entries)
          hashes (hash-paths! space-root paths {:write? false})]
    (zipmap paths hashes)))

(defn working-changes [space-root]
  (p/let [old (p/let [current (head space-root)]
                (if current (tree-entries space-root current) {}))
          current (current-entries space-root)]
    (model/tree-changes old current)))

(defn status [space-root]
  (let [store (read-store space-root)
        mode (or (:mode store) :disabled)]
    (if-not (contains? #{:manual :managed} mode)
      (p/let [available (git/available?)
              version (git/git-version)]
        {:revision/status 1
         :mode :disabled
         :enabled false
         :head nil
         :commits 0
         :uncommitted []
         :git {:available available :version version}})
      (p/let [current (head space-root)
              changes (working-changes space-root)
              commits (if current
                        (p/let [result (git/run! (git-dir space-root)
                                                 ["rev-list" "--count" "HEAD"] {})]
                          (js/parseInt (str/trim (str (:stdout result))) 10))
                        0)
              available (git/available?)
              version (git/git-version)]
        {:revision/status 1
         :mode mode
         :enabled true
         :head current
         :commits commits
         :uncommitted changes
         :git {:available available :version version}}))))

(defn- do-snapshot! [space-root {:keys [message expected-head operation-id paths author now]}]
  (p/let [current (head space-root)
          _ (when (and expected-head (not= expected-head current))
              (throw (ex-info "revision head changed"
                              {:code :revision-head-mismatch
                               :expected expected-head
                               :head current})))
          entries (scan/scan space-root)
          selected (mapv :path entries)
          _ (when (and paths (not= (vec (sort paths)) (vec (sort selected))))
              (throw (ex-info "subset snapshots are not supported yet"
                              {:code :unsupported-subset})))
          base-receipt {:revision/receipt 1
                        :operation-id operation-id
                        :expected-head expected-head
                        :message message}]
    (if (and (empty? selected) (nil? current))
      (let [receipt (assoc base-receipt
                           :committed false
                           :head nil
                           :changes [])]
        (when operation-id (write-receipt! space-root receipt))
        receipt)
      (p/let [built (build-tree! space-root selected)
              old-tree (when current (tree-of space-root current))
              old-entries (if current (tree-entries space-root current) {})
              changed (model/tree-changes old-entries (:entries built))
              noop? (and old-tree (= old-tree (:tree built)))]
        (if noop?
          (let [receipt (assoc base-receipt
                               :committed false
                               :head current
                               :changes changed)]
            (when operation-id (write-receipt! space-root receipt))
            receipt)
          (p/let [text (message/with-operation-id
                        (or message (message/summary changed))
                        (or operation-id (str (crypto/randomUUID))))
                  commit (commit-tree! space-root (:tree built) (if current [current] [])
                                       text {:author author :now now})
                  _ (update-ref! space-root commit current)
                  receipt {:revision/receipt 1
                           :operation-id operation-id
                           :committed true
                           :head commit
                           :changes changed
                           :created-at (now-iso)}]
            (when operation-id (write-receipt! space-root receipt))
            receipt))))))

(defn snapshot!
  "Manual snapshot. Only Markdown under the Space is captured."
  [space-root options]
  (let [store (read-store space-root)
        plan (plan/snapshot-plan (merge options {:mode (:mode store)}))]
    (if-not (:ok plan)
      (p/rejected (ex-info (:message plan) (select-keys plan [:code])))
      (let [operation-id (:operation-id options)]
        (if-let [receipt (and operation-id (read-receipt space-root operation-id))]
          (p/resolved receipt)
          (p/let [lock (acquire-lock! space-root)]
            (-> (do-snapshot! space-root options)
                (.finally (fn [] (release-lock! lock))))))))))
