(ns qs.pim
  "PIM v1 store and operations.

  The store is space-local and file backed:
    .qs/pim/state.edn         current records + head seq
    .qs/pim/commits.edn       append-only commit feed
    .qs/pim/previews/         immutable previews
    .qs/pim/transactions/     idempotent receipts
    .qs/pim/blobs/            content-addressed bytes
  Vocabulary comes from the first EDN block in Library/PIM.md."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [qs.fs :as fs]
            [qs.spaces :as spaces]
            ["node:crypto" :as crypto]
            ["node:fs" :as node-fs]
            ["node:path" :as path]))

(def api-version 1)
(def max-page-size 100)
(def preview-ttl-ms (* 60 60 1000))

(defn now [] (js/Date.))
(defn now-iso [] (.toISOString (now)))
(defn uuid [] (str (random-uuid)))

(defn- safe-name [value]
  (str/replace (str value) #"[^A-Za-z0-9_-]" "_"))

(defn- pim-dir [root] (path/join root ".qs" "pim"))
(defn- state-file [root] (path/join (pim-dir root) "state.edn"))
(defn- commits-file [root] (path/join (pim-dir root) "commits.edn"))
(defn- previews-dir [root] (path/join (pim-dir root) "previews"))
(defn- transactions-dir [root] (path/join (pim-dir root) "transactions"))
(defn- blobs-dir [root] (path/join (pim-dir root) "blobs"))

(defn- ensure-store! [root]
  (fs/ensure-dir! (pim-dir root))
  (fs/ensure-dir! (previews-dir root))
  (fs/ensure-dir! (transactions-dir root))
  (fs/ensure-dir! (blobs-dir root)))

(defn- read-edn-file [file]
  (when (and file (node-fs/existsSync file))
    (try (edn/read-string (node-fs/readFileSync file "utf8"))
         (catch :default _ nil))))

(defn- write-edn! [file value]
  (let [tmp (str file ".tmp-" (uuid))]
    (node-fs/writeFileSync tmp (pr-str value))
    (node-fs/renameSync tmp file)))

(defn- append-edn! [file value]
  (node-fs/appendFileSync file (str (pr-str value) "\n")))

(defn- read-lines [file]
  (when (node-fs/existsSync file)
    (->> (str/split-lines (node-fs/readFileSync file "utf8"))
         (keep (fn [line]
                 (let [line (str/trim line)]
                   (when (seq line)
                     (try (edn/read-string line) (catch :default _ nil))))))
         vec)))

(defn- model-block [body]
  (when-let [match (re-find #"(?s)```edn\s*\n(.*?)\n```" (str (or body "")))]
    (try (edn/read-string (nth match 1)) (catch :default _ nil))))

(defn- model-page [cfg space]
  (when-let [page (spaces/read-page cfg space "Library/Objects.md")]
    (model-block (:body page))))

(defn persisted-space-id
  "The identity already used by committed PIM refs, without initializing storage."
  [cfg space]
  (when-let [root (spaces/space-root cfg space)]
    (:space-id (read-edn-file (state-file root)))))

(defn space-id [cfg space]
  (or (persisted-space-id cfg space)
      (:space/id (model-page cfg space))
      (str "sp-" (safe-name space))))

(defn- pim-page [cfg space]
  (spaces/read-page cfg space "Library/PIM.md"))

(defn vocabulary
  "Active PIM vocabulary and a digest of its source EDN block."
  [cfg space]
  (let [page (pim-page cfg space)
        raw (or (when-let [body (:body page)]
                  (some-> (re-find #"(?s)```edn\s*\n(.*?)\n```" (str body)) second))
                "")]
    (try
      (let [value (edn/read-string raw)
            digest (str "sha256:" (.toString (.digest (.update (crypto/createHash "sha256") (js/Buffer.from raw "utf8"))) "hex"))]
        (assoc value :vocabulary {:id :quicksilver/pim
                                  :version (or (:pim/pack value) 0)
                                  :digest digest}))
      (catch :default _
        {:vocabulary {:id :quicksilver/pim :version 0 :digest "sha256:"}}))))

(defn- normalize-key [key] (when key (keyword (name key))))
(defn- types [vocab]
  (into {} (map (fn [[key value]] [(normalize-key key) value])) (:pim/types vocab)))
(defn- type-info [vocab type] (get (types vocab) (normalize-key type)))
(defn- field-key [key] (normalize-key key))

(defn- required-fields [vocab type]
  (or (:required (type-info vocab type)) #{}))

(defn- missing-required [vocab type fields]
  (let [fields (or fields {})
        by-name (into {} (map (fn [[key value]] [(name key) value]) fields))]
    (->> (required-fields vocab type)
         (keep (fn [required]
                 (let [key (field-key required)]
                   (when (nil? (get by-name (name key)))
                     key))))
         set)))

(defn- valid-type? [vocab type]
  (boolean (type-info vocab type)))

(defn- parse-ref [space-id value]
  (cond
    (and (vector? value) (= 2 (count value))) value
    (string? value) [space-id value]
    :else nil))

(defn- entry-key [ref]
  (str (first ref) "/" (second ref)))

(defn- empty-state [space-id]
  {:space-id space-id :head-seq 0 :records {}})

(defn state [cfg space]
  (when-let [root (spaces/space-root cfg space)]
    (ensure-store! root)
    (or (read-edn-file (state-file root))
        (empty-state (space-id cfg space)))))

(defn- record-ref [space-id record-id] [space-id record-id])

(defn- record-entry [state ref]
  (get (:records state) (entry-key ref)))

(defn space-info [cfg space]
  (let [root (spaces/space-root cfg space)
        s (state cfg space)
        model (model-page cfg space)
        model-id (:space/id model)
        committed-id (:space-id s)
        vocab (vocabulary cfg space)]
    (cond-> {:space/id (or committed-id model-id (str "sp-" (safe-name space)))
             :space/name space
             :space/zone (or (get-in model [:policies :time/display-zone]) "UTC")
             :space/head-seq (or (:head-seq s) 0)
             :api/version api-version
             :api/capabilities #{:records :query :changes :blobs :previews :transactions :vocabulary}
             :vocabulary (select-keys (:vocabulary vocab) [:id :version :digest])
             :limits {:max-edn-bytes (* 4 1024 1024)
                      :max-blob-bytes (* 256 1024 1024)
                      :max-ops 200
                      :max-page-size max-page-size}
             :paths {:root root}}
      (and committed-id model-id (not= committed-id model-id))
      (assoc :space/identity-conflict {:committed-id committed-id :model-id model-id}))))

(defn- sha256-buffer [buffer]
  (str "sha256:" (.toString (.digest (.update (crypto/createHash "sha256") buffer)) "hex")))

(defn- canonical-edn [value]
  (cond
    (map? value)
    (str "{" (str/join " " (sort (map (fn [[key item]]
                                        (str (canonical-edn key) " " (canonical-edn item)))
                                      value))) "}")
    (set? value)
    (str "#{" (str/join " " (sort (map canonical-edn value))) "}")
    (vector? value)
    (str "[" (str/join " " (map canonical-edn value)) "]")
    (instance? js/Date value)
    (str "#inst \"" (.toISOString value) "\"")
    :else (pr-str value)))

(defn- sha256-string [text]
  (sha256-buffer (js/Buffer.from (str text) "utf8")))

(defn- blob-file [root sha]
  (path/join (blobs-dir root) (str/replace sha #"^sha256:" "")))

(defn put-blob [cfg space expected-sha buffer]
  (if-let [root (spaces/space-root cfg space)]
    (let [bytes (.-length buffer)
          sha (sha256-buffer buffer)
          file (blob-file root sha)]
      (if (and expected-sha (not= expected-sha sha))
        {:ok false :status 422 :code :digest-mismatch :message "blob digest mismatch"}
        (do
          (ensure-store! root)
          (if (and (node-fs/existsSync file) (= (.-size (node-fs/statSync file)) bytes))
            {:ok true :status 200 :body {:blob sha :bytes bytes :staged-until nil}}
            (do
              (let [tmp (str file ".tmp-" (uuid))]
                (node-fs/writeFileSync tmp buffer)
                (node-fs/renameSync tmp file))
              {:ok true :status 201 :body {:blob sha :bytes bytes :staged-until nil}})))))
    {:ok false :status 404 :code :not-found :message "unknown space"}))

(defn get-blob [cfg space sha]
  (if-let [root (spaces/space-root cfg space)]
    (let [file (blob-file root sha)]
      (if (node-fs/existsSync file)
        {:ok true :body (node-fs/readFileSync file)}
        {:ok false :status 404 :code :not-found :message "blob not found"}))
    {:ok false :status 404 :code :not-found :message "unknown space"}))

(defn- walk-strings [value]
  (cond
    (map? value) (mapcat walk-strings (vals value))
    (set? value) (mapcat walk-strings value)
    (vector? value) (mapcat walk-strings value)
    (string? value) [value]
    :else []))

(defn- without-body-text [fields]
  (if (map? fields) (dissoc fields :body :pim/body) fields))

(defn- missing-blobs [root request]
  ;; Vocabulary digests and raw body text are data, not material references.
  (let [references (-> (dissoc request :vocabulary)
                       (update :ops (fn [ops]
                                      (mapv (fn [op]
                                              (case (:op op)
                                                :record/create (update-in op [:record :fields] without-body-text)
                                                :record/patch (update op :set-fields without-body-text)
                                                op))
                                            ops))))]
    (->> (walk-strings references)
         (filter #(re-matches #"sha256:[0-9a-f]{64}" %))
         (remove #(node-fs/existsSync (blob-file root %)))
         set)))

(defn- item-status [op]
  (case (:op op)
    :record/create :new
    :record/patch :changed
    :record/tombstone :changed
    :link/add :changed
    :link/remove :changed
    :changed))

(defn- validate-create [vocab op]
  (let [record (:record op)
        type (:type record)
        fields (:fields record)]
    (cond
      (nil? (:temp-id op)) {:ok false :message "record/create needs :temp-id"}
      (not (valid-type? vocab type)) {:ok false :message (str "unknown PIM type: " type)}
      (seq (missing-required vocab type fields))
      {:ok false :message (str "missing required fields: " (str/join ", " (sort (map name (missing-required vocab type fields)))))}
      :else {:ok true})))

(defn- validate-op [vocab op index]
  (let [result (case (:op op)
                 :record/create (validate-create vocab op)
                 :record/patch (if (:ref op) {:ok true} {:ok false :message "record/patch needs :ref"})
                 :record/tombstone (if (:ref op) {:ok true} {:ok false :message "record/tombstone needs :ref"})
                 :link/add (if (and (:from op) (:relation op) (:to op)) {:ok true} {:ok false :message "link/add needs :from :relation :to"})
                 :link/remove (if (and (:from op) (:relation op) (:to op)) {:ok true} {:ok false :message "link/remove needs :from :relation :to"})
                 {:ok false :message (str "unknown op: " (:op op))})]
    (if (:ok result) result (assoc result :op-index index))))

(defn- preview-items [vocab ops]
  (mapv (fn [op index]
          (cond-> {:op-index index :status (item-status op)}
            (:temp-id op) (assoc :temp-id (:temp-id op))
            (:ref op) (assoc :ref (:ref op))
            (= :record/create (:op op)) (assoc :type (get-in op [:record :type]))))
        ops (range)))

(defn- preview-path [root id] (path/join (previews-dir root) (str id ".edn")))
(defn- transaction-path [root id] (path/join (transactions-dir root) (str id ".edn")))

(defn create-preview [cfg space request subject]
  (if-let [root (spaces/space-root cfg space)]
    (let [vocab (vocabulary cfg space)
          ops (:ops request)
          base-vocab (:vocabulary request)
          digest (sha256-string (canonical-edn request))
          validations (mapv #(validate-op vocab %1 %2) ops (range))
          invalid (first (remove :ok validations))]
      (cond
        (not (vector? ops)) {:ok false :status 400 :code :invalid-request :message " :ops must be a vector"}
        (empty? ops) {:ok false :status 400 :code :invalid-request :message ":ops must not be empty"}
        (> (count ops) 200) {:ok false :status 413 :code :limit-exceeded :message "too many ops"}
        (and base-vocab (:digest base-vocab) (not= (:digest base-vocab) (get-in vocab [:vocabulary :digest])))
        {:ok false :status 409 :code :vocabulary-changed :message "vocabulary digest changed"}
        invalid {:ok false :status 422 :code :validation-failed :message (:message invalid) :op-index (:op-index invalid)}
        :else
        (let [id (uuid)
              expires (.toISOString (js/Date. (+ (.getTime (now)) preview-ttl-ms)))
              preview {:preview-id id
                       :digest digest
                       :request request
                       :created-at (now)
                       :expires-at expires
                       :prepared-by subject
                       :items (preview-items vocab ops)
                       :warnings []}
              response (assoc preview
                              :vocabulary (:vocabulary vocab)
                              :base-seq (:head-seq (state cfg space))
                              :missing-blobs (missing-blobs root request))]
          (ensure-store! root)
          (write-edn! (preview-path root id) preview)
          {:ok true :status 201 :body response})))
    {:ok false :status 404 :code :not-found :message "unknown space"}))

(defn get-preview [cfg space id]
  (if-let [root (spaces/space-root cfg space)]
    (if-let [preview (read-edn-file (preview-path root id))]
      {:ok true :body preview}
      {:ok false :status 404 :code :not-found :message "preview not found"})
    {:ok false :status 404 :code :not-found :message "unknown space"}))

(defn- base-map [request]
  (into {}
        (keep (fn [item]
                (let [ref (parse-ref nil (:ref item))]
                  (when ref [(entry-key ref) (:revision item)]))))
        (:base request)))

(defn- resolve-op-ref [temp-map value]
  (cond
    (and (vector? value) (= :new (first value))) (get temp-map (second value))
    (and (vector? value) (= "new" (first value))) (get temp-map (second value))
    (vector? value) value
    :else nil))

(defn- link-present? [links from relation to]
  (boolean (some #(= [from relation to] %) links)))

(defn- add-link [links link]
  (if (link-present? links (nth link 0) (nth link 1) (nth link 2))
    links
    (conj links link)))

(defn- remove-link [links from relation to]
  (vec (remove #(= [from relation to] %) links)))

(defn- apply-op [state op temp-map base seq]
  (let [sid (:space-id state)
        op-ref (resolve-op-ref temp-map (:ref op))
        temp ((juxt :temp-id identity) op)]
    (case (:op op)
      :record/create
      (let [temp-id (:temp-id op)
            record (:record op)
            id (str "r-" (uuid))
            ref (record-ref sid id)
            revision (str "rev:" (uuid))
            fields (or (:fields record) {})
            entry {:record (merge record
                                  {:ref ref
                                   :revision revision
                                   :recorded-at (or (:recorded-at record) (now))
                                   :fields fields})
                   :meta (or (:meta op) {})
                   :version {:state :active :seq seq :committed-at (now) :transaction-id nil}
                   :links []}
            state (assoc-in state [:records (entry-key ref)] entry)]
        {:state state
         :temp-map (assoc temp-map temp-id ref)
         :item {:op-index nil :status :new :temp-id temp-id :ref ref :revision revision}
         :changed true})

      :record/patch
      (if-let [entry (record-entry state op-ref)]
        (let [fields (merge (get-in entry [:record :fields] {})
                            (or (:set-fields op) {}))
              fields (apply dissoc fields (or (:unset-fields op) []))
              type (or (:set-type op) (get-in entry [:record :type]))
              meta (merge (:meta entry) (or (:set-meta op) {}))
              revision (str "rev:" (uuid))
              next-entry (-> entry
                             (assoc-in [:record :fields] fields)
                             (assoc-in [:record :type] type)
                             (assoc-in [:record :revision] revision)
                             (assoc :meta meta)
                             (assoc :version {:state :active :seq seq :committed-at (now) :transaction-id nil}))]
          {:state (assoc-in state [:records (entry-key op-ref)] next-entry)
           :temp-map temp-map
           :item {:status :changed :ref op-ref :revision revision}
           :changed true})
        {:error {:status 409 :code :not-found :message (str "record not found: " op-ref)}})

      :record/tombstone
      (if-let [entry (record-entry state op-ref)]
        (let [revision (str "rev:" (uuid))
              next-entry (-> entry
                             (assoc-in [:record :revision] revision)
                             (assoc :version {:state :tombstoned
                                              :seq seq
                                              :committed-at (now)
                                              :transaction-id nil}))]
          {:state (assoc-in state [:records (entry-key op-ref)] next-entry)
           :temp-map temp-map
           :item {:status :changed :ref op-ref :revision revision}
           :changed true})
        {:error {:status 409 :code :not-found :message (str "record not found: " op-ref)}})

      :link/add
      (let [from (resolve-op-ref temp-map (:from op))
            to (resolve-op-ref temp-map (:to op))
            entry (record-entry state from)]
        (if (and from to entry)
          (let [revision (str "rev:" (uuid))
                next-entry (-> entry
                               (update :links add-link [from (:relation op) to])
                               (assoc-in [:record :revision] revision)
                               (assoc :version {:state :active :seq seq :committed-at (now) :transaction-id nil}))]
            {:state (assoc-in state [:records (entry-key from)] next-entry)
             :temp-map temp-map
             :item {:status :changed :ref from :revision revision}
             :changed true})
          {:error {:status 409 :code :not-found :message "link endpoints not found"}}))

      :link/remove
      (let [from (resolve-op-ref temp-map (:from op))
            to (resolve-op-ref temp-map (:to op))
            entry (record-entry state from)]
        (if (and from to entry)
          (let [revision (str "rev:" (uuid))
                next-entry (-> entry
                               (update :links remove-link from (:relation op) to)
                               (assoc-in [:record :revision] revision)
                               (assoc :version {:state :active :seq seq :committed-at (now) :transaction-id nil}))]
            {:state (assoc-in state [:records (entry-key from)] next-entry)
             :temp-map temp-map
             :item {:status :changed :ref from :revision revision}
             :changed true})
          {:error {:status 409 :code :not-found :message "link endpoints not found"}}))

      {:error {:status 400 :code :invalid-request :message (str "unknown op: " (:op op))}})))

(defn- invalid-patch-op [state vocab op]
  (when (= :record/patch (:op op))
    (let [ref (parse-ref (:space-id state) (:ref op))
          entry (when ref (record-entry state ref))
          fields (merge (get-in entry [:record :fields] {}) (or (:set-fields op) {}))
          fields (apply dissoc fields (or (:unset-fields op) []))
          type (or (:set-type op) (get-in entry [:record :type]))]
      (when (seq (missing-required vocab type fields))
        {:op op :ref ref :missing (missing-required vocab type fields)}))))

(defn- base-ok? [state base op]
  (let [ref (parse-ref (:space-id state) (:ref op))
        key (when ref (entry-key ref))
        expected (when key (get base key))
        current (when key (get-in state [:records key :record :revision]))]
    (or (nil? expected)
        (= expected current))))

(defn commit-preview [cfg space transaction-id request subject]
  (if-let [root (spaces/space-root cfg space)]
    (let [existing (read-edn-file (transaction-path root transaction-id))]
      (if existing
        (if (and (= (:preview-id existing) (:preview-id request))
                 (= (:preview-digest existing) (:preview-digest request)))
          {:ok true :status 200 :body existing}
          {:ok false :status 409 :code :operation-id-reused :message "operation id reused"})
        (if-let [preview (read-edn-file (preview-path root (:preview-id request)))]
          (let [now-ms (.getTime (js/Date.))]
            (cond
              (not= (:preview-digest request) (:digest preview))
              {:ok false :status 409 :code :preview-expired :message "preview digest mismatch"}

              (> now-ms (.getTime (js/Date. (:expires-at preview))))
              {:ok false :status 410 :code :preview-expired :message "preview expired"}

              :else
              (let [state (state cfg space)
                    missing (missing-blobs root (:request preview))
                    vocab (vocabulary cfg space)
                    invalid-patch (some #(invalid-patch-op state vocab %) (:ops (:request preview)))
                    base (base-map (:request preview))
                    invalid-base (first (remove #(base-ok? state base %) (:ops (:request preview))))]
                (cond
                  (seq missing)
                  {:ok false :status 409 :code :missing-blob :message "preview references missing blobs" :details {:blobs missing}}

                  invalid-patch
                  {:ok false :status 422 :code :validation-failed :message (str "missing required fields: " (str/join ", " (sort (map name (:missing invalid-patch))))) :details {:ref (:ref invalid-patch)}}

                  invalid-base
                  {:ok false :status 409 :code :revision-conflict :message "base revision conflict" :details {:ref (:ref invalid-base)}}

                  :else
                  (let [next-seq (inc (or (:head-seq state) 0))
                        applied (reduce (fn [{:keys [state temp-map items] :as acc} op]
                                          (if (:error acc)
                                            (reduced acc)
                                            (let [result (apply-op state op temp-map base next-seq)]
                                              (if (:error result)
                                                (reduced result)
                                                {:state (:state result)
                                                 :temp-map (:temp-map result)
                                                 :items (conj items (assoc (:item result) :op-index (count items)))
                                                 :changed (or (:changed acc) (:changed result))}))))
                                        {:state state :temp-map {} :items [] :changed false}
                                        (:ops (:request preview)))
                        changed (:changed applied)]
                    (if (:error applied)
                      (assoc applied :ok false :status 409 :code :validation-failed :message (get-in applied [:error :message]))
                      (let [next-state (if changed
                                         (assoc (:state applied) :head-seq next-seq)
                                         (:state applied))
                            committed-at (now)
                            items (mapv (fn [item]
                                          (cond-> item
                                            (:ref item) (update :ref #(parse-ref (:space-id state) %))))
                                        (:items applied))
                            receipt {:transaction-id transaction-id
                                     :preview-id (:preview-id request)
                                     :preview-digest (:preview-digest request)
                                     :vocabulary (:vocabulary (vocabulary cfg space))
                                     :status (if changed :committed :unchanged)
                                     :prepared-by (:prepared-by preview)
                                     :committed-by subject
                                     :completed-at committed-at
                                     :committed-at (when changed committed-at)
                                     :seq (when changed next-seq)
                                     :items items}]
                        (when changed
                          (write-edn! (state-file root) next-state)
                          (append-edn! (commits-file root)
                                       {:seq next-seq
                                        :committed-at committed-at
                                        :transaction-id transaction-id
                                        :changed (vec (keep #(when (:ref %) {:ref (:ref %) :revision (:revision %) :state :active}) items))
                                        :entries (vec (keep (fn [item]
                                                              (when (:ref item)
                                                                (get-in next-state [:records (entry-key (parse-ref (:space-id state) (:ref item)))])))
                                                            items))}))
                        (write-edn! (transaction-path root transaction-id) receipt)
                        {:ok true :status 201 :body receipt})))))))
          {:ok false :status 404 :code :not-found :message "preview not found"})))
    {:ok false :status 404 :code :not-found :message "unknown space"}))

(defn- record-from-history [commits ref revision at-seq]
  (some (fn [commit]
          (when (or (nil? at-seq) (<= (:seq commit) at-seq))
            (let [entry (some #(when (= ref (get-in % [:record :ref])) %) (:entries commit))]
              (when (and entry (or (nil? revision) (= revision (get-in entry [:record :revision]))))
                (assoc entry :history-seq (:seq commit))))))
        (reverse commits)))

(defn get-record [cfg space record-id revision at-seq]
  (let [state (state cfg space)
        sid (:space-id state)
        ref [sid record-id]
        key (entry-key ref)
        current (get-in state [:records key])
        commits (read-lines (commits-file (spaces/space-root cfg space)))]
    (cond
      (and revision at-seq)
      {:ok false :status 400 :code :invalid-request :message "revision and at-seq are mutually exclusive"}

      current
      (cond
        (and at-seq (< at-seq (:head-seq state)))
        (or (some-> (record-from-history commits ref revision at-seq)
                    (as-> entry {:ok true :body entry}))
            {:ok false :status 404 :code :not-found :message "record not found at sequence"})

        (and revision (not= revision (get-in current [:record :revision])))
        (or (some-> (record-from-history commits ref revision at-seq)
                    (as-> entry {:ok true :body entry}))
            {:ok false :status 404 :code :not-found :message "revision not found"})

        :else
        {:ok true :body current})

      :else
      (or (some-> (record-from-history commits ref revision at-seq)
                  (as-> entry {:ok true :body entry}))
          {:ok false :status 404 :code :not-found :message "record not found"}))))

(defn- tags-of [entry]
  (let [tags (get-in entry [:record :fields :pim/tags])
        tags (or tags (get-in entry [:record :fields :tags]) #{})]
    (if (set? tags) tags (set tags))))

(defn- date-string [value]
  (cond
    (instance? js/Date value) (subs (.toISOString value) 0 10)
    (string? value) value
    (map? value) (or (:value value) (:from value) (:label value))
    :else nil))

(defn- entry-date [entry axis]
  (case (normalize-key axis)
    :recorded-at (get-in entry [:record :recorded-at])
    :refer-at (get-in entry [:meta :refer-at :value])
    :occurred (or (get-in entry [:record :fields :pim/occurred])
                  (get-in entry [:record :fields :occurred]))
    nil))

(defn- date-matches? [value {:keys [from until]}]
  (let [value (date-string value)]
    (and value
         (or (nil? from) (>= (compare (subs value 0 (min 10 (count value))) from) 0)
             (str/starts-with? from value))
         (or (nil? until) (< (compare (subs value 0 (min 10 (count value))) until) 0)
             (str/starts-with? until value)))))

(defn- record-matches? [entry where]
  (let [type (normalize-key (get-in entry [:record :type]))
        types (set (map normalize-key (:types where)))
        tags (set (:tags-all where))
        date (:date where)
        axis (or (:axis date) :recorded-at)]
    (and (or (empty? types) (contains? types type))
         (or (empty? tags) (every? #(contains? (tags-of entry) %) tags))
         (or (nil? date) (date-matches? (entry-date entry axis) date)))))

(defn query [cfg space request]
  (let [state (state cfg space)
        where (or (:where request) {})
        limit (min (or (:limit request) 50) max-page-size)
        offset (or (:cursor request) 0)
        items (->> (vals (:records state))
                   (filter #(= :active (get-in % [:version :state])))
                   (filter #(record-matches? % where))
                   (sort-by (juxt #(get-in % [:version :seq]) #(get-in % [:record :ref])))
                   (drop offset)
                   (take limit)
                   vec)
        next-offset (+ offset (count items))]
    {:snapshot-seq (:head-seq state)
     :items items
     :cursor (when (= (count items) limit) next-offset)}))

(defn changes [cfg space after limit through]
  (let [state (state cfg space)
        head (:head-seq state)
        through (max 0 (min (or through head) head))
        after (max 0 (min (or after 0) through))
        limit (min (or limit 50) max-page-size)
        commits (->> (read-lines (commits-file (spaces/space-root cfg space)))
                     (filter #(and (> (:seq %) after) (<= (:seq %) through)))
                     vec)
        page (take limit commits)
        next-after (if (seq page) (:seq (last page)) after)]
    {:through through :next-after next-after :commits (vec page)}))

(defn vocabulary-response [cfg space]
  (let [vocab (vocabulary cfg space)]
    (assoc vocab :space/id (space-id cfg space))))

(defn resolve-space [cfg request]
  (let [uri (:uri request)
        match (when (string? uri) (re-matches #"qs://space/([^/]+).*" uri))
        name (or (second match) (:space request) (:space-id request))
        space (when name (spaces/find-space cfg name))]
    (if space
      {:state :resolved
       :space-id (space-id cfg name)
       :space name
       :uri uri
       :source (:source request)}
      {:state :unregistered
       :space-id (:space-id request)
       :space name
       :uri uri})))

(defn get-transaction [cfg space transaction-id]
  (if-let [root (spaces/space-root cfg space)]
    (if-let [receipt (read-edn-file (transaction-path root transaction-id))]
      {:ok true :body receipt}
      {:ok false :status 404 :code :not-found :message "transaction not found"})
    {:ok false :status 404 :code :not-found :message "unknown space"}))


(defn object-model [cfg space]
  (let [model (model-page cfg space)]
    {:space/id (space-id cfg space)
     :model model
     :model-path "Library/Objects.md"
     :vocabulary (select-keys (vocabulary cfg space) [:vocabulary])
     :pages (or (spaces/pages cfg space) [])}))
