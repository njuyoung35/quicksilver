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
            [qs.pim.task :as task]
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
  ;; Vocabulary digests and raw body/title text are data, not material references.
  (let [references (-> (dissoc request :vocabulary)
                       (update :ops (fn [ops]
                                      (mapv (fn [op]
                                              (case (:op op)
                                                :record/create (update-in op [:record :fields] without-body-text)
                                                :record/patch (update op :set-fields without-body-text)
                                                :task/derive (dissoc op :title)
                                                op))
                                            ops))))]
    (->> (walk-strings references)
         (filter #(re-matches #"sha256:[0-9a-f]{64}" %))
         (remove #(node-fs/existsSync (blob-file root %)))
         set)))

(defn- temp-ref? [ref]
  (and (vector? ref) (contains? #{:new "new"} (first ref))))

(defn- resolve-op-ref [temp-map value]
  (cond
    (temp-ref? value) (get temp-map (second value))
    (vector? value) value
    :else nil))

(defn- validate-record [vocab {:keys [type fields]}]
  (if-not (valid-type? vocab type)
    {:ok false :message (str "unknown PIM type: " type)}
    (if-let [missing (seq (missing-required vocab type fields))]
      {:ok false :message (str "missing required fields: " (str/join ", " (sort (map name missing))))}
      {:ok true})))

(defn- validate-create [vocab op]
  (if (nil? (:temp-id op))
    {:ok false :message "record/create needs :temp-id"}
    (validate-record vocab (:record op))))

(defn- task-plan [state vocab op]
  (let [plan (task/plan (:space-id state) #(record-entry state %) op)]
    (if-not (:ok plan)
      plan
      (let [record (or (:record plan) (get-in plan [:entry :record]))
            validation (validate-record vocab record)]
        (if (:ok validation) plan (assoc validation :details {:action (:op op)}))))))

(defn- generic-task-problem [state temp-map task-temps op]
  (let [action (:op op)
        refs (case action
               (:record/patch :record/tombstone) [(:ref op)]
               (:link/add :link/remove) [(:from op) (:to op)]
               [])
        target (some (fn [ref]
                       (if (and (temp-ref? ref) (contains? task-temps (second ref)))
                         ref
                         (let [resolved (or (resolve-op-ref temp-map ref)
                                            (when (string? ref) (parse-ref (:space-id state) ref)))]
                           (when (and resolved (task/managed? (record-entry state resolved))) resolved))))
                     refs)
        forged? (case action
                  :record/create (some task/reserved-meta? [(:meta op) (:record op) (get-in op [:record :meta])])
                  :record/patch (task/reserved-meta? (:set-meta op))
                  false)]
    (when (or target forged?)
      {:ok false :status 409 :code :managed-task
       :message "Generic operations cannot create or change managed Task state or links"
       :details (cond-> {:action action} target (assoc :ref target))})))

(defn- validate-generic-op [vocab op]
  (case (:op op)
    :record/create (validate-create vocab op)
    :record/patch (if (:ref op) {:ok true} {:ok false :message "record/patch needs :ref"})
    :record/tombstone (if (:ref op) {:ok true} {:ok false :message "record/tombstone needs :ref"})
    :link/add (if (and (:from op) (:relation op) (:to op)) {:ok true} {:ok false :message "link/add needs :from :relation :to"})
    :link/remove (if (and (:from op) (:relation op) (:to op)) {:ok true} {:ok false :message "link/remove needs :from :relation :to"})
    {:ok false :message (str "unknown op: " (:op op))}))

(defn- validate-preview-ops [state vocab ops]
  (let [task-temps (into #{} (keep #(when (= :task/derive (:op %)) (:temp-id %))) ops)
        temp-counts (frequencies (keep :temp-id ops))
        completes (frequencies (keep #(when (= :task/complete (:op %)) (:ref %)) ops))]
    (mapv (fn [op]
            (let [action (:op op)]
              (cond
                (and (= :task/derive action) (> (get temp-counts (:temp-id op) 0) 1))
                {:ok false :message "Task derivation needs a unique temp-id in the preview" :details {:action action}}

                (and (= :task/complete action) (> (get completes (:ref op) 0) 1))
                {:ok false :status 409 :code :invalid-transition :message "A preview cannot complete the same Task twice"
                 :details {:action action :ref (:ref op)}}

                (task/task-op? action) (task-plan state vocab op)
                :else (or (generic-task-problem state {} task-temps op) (validate-generic-op vocab op)))))
          ops)))

(defn- operation-error [result index]
  (-> result
      (assoc :ok false :status (or (:status result) 422) :code (or (:code result) :validation-failed))
      (update :details assoc :op-index index)))

(defn- preview-items [ops validations]
  (mapv (fn [op validation index]
          (let [action (:op op)]
            (cond-> (merge {:op-index index :status (if (contains? #{:record/create :task/derive} action) :new :changed)}
                           (:descriptor validation))
              (:temp-id op) (assoc :temp-id (:temp-id op))
              (:ref op) (assoc :ref (:ref op))
              (= :record/create action) (assoc :type (get-in op [:record :type]))
              (task/task-op? action) (assoc :type :pim/task))))
        ops validations (range)))

(defn- preview-path [root id] (path/join (previews-dir root) (str id ".edn")))
(defn- transaction-path [root id] (path/join (transactions-dir root) (str id ".edn")))

(defn- read-receipt [root id]
  (let [receipt (read-edn-file (transaction-path root id))]
    (when (and (= id (:transaction-id receipt))
               (contains? #{:committed :unchanged} (:status receipt))
               (string? (:preview-digest receipt))
               (vector? (:items receipt)))
      receipt)))

(defn- pending-receipt [root id]
  (get-in (read-edn-file (state-file root)) [:pending-receipts id]))

(defn- reconciliation-required [id marker]
  {:ok false :status 409 :code :transaction-reconciliation-required
   :message "An operation has persisted state but no verified receipt; reconcile state and history before retrying"
   :details (assoc marker :transaction-id id :requires-reconciliation true)})

(defn- receipt-marker [receipt]
  (select-keys receipt [:preview-id :preview-digest :seq]))

(defn- remember-pending-receipt [root state receipt]
  ;; A marker is installed in the same state-file rename as the domain write.
  ;; Retain unresolved markers across later writes; discard only those with a
  ;; matching readable receipt. This does not repair a missing log or receipt.
  (let [pending (into {}
                      (remove (fn [[id marker]]
                                (let [saved (read-receipt root id)]
                                  (and (= id (:transaction-id saved))
                                       (= :committed (:status saved))
                                       (= marker (receipt-marker saved))))))
                      (:pending-receipts state))]
    (assoc state :pending-receipts (assoc pending (:transaction-id receipt) (receipt-marker receipt)))))

(defn create-preview [cfg space request subject]
  (if-let [root (spaces/space-root cfg space)]
    (let [vocab (vocabulary cfg space)
          ops (:ops request)
          base-vocab (:vocabulary request)]
      (cond
        (not (vector? ops)) {:ok false :status 400 :code :invalid-request :message " :ops must be a vector"}
        (empty? ops) {:ok false :status 400 :code :invalid-request :message ":ops must not be empty"}
        (> (count ops) 200) {:ok false :status 413 :code :limit-exceeded :message "too many ops"}
        (and base-vocab (:digest base-vocab) (not= (:digest base-vocab) (get-in vocab [:vocabulary :digest])))
        {:ok false :status 409 :code :vocabulary-changed :message "vocabulary digest changed"}
        :else
        (let [current (state cfg space)
              validations (validate-preview-ops current vocab ops)
              invalid (first (keep-indexed (fn [index result]
                                             (when-not (:ok result) (operation-error result index)))
                                           validations))]
          (if invalid
            invalid
            (let [id (uuid)
                  expires (.toISOString (js/Date. (+ (.getTime (now)) preview-ttl-ms)))
                  preview {:preview-id id
                           :digest (sha256-string (canonical-edn request))
                           :request request
                           :created-at (now)
                           :expires-at expires
                           :prepared-by subject
                           :items (preview-items ops validations)
                           :warnings []}
                  response (assoc preview
                                  :vocabulary (:vocabulary vocab)
                                  :base-seq (:head-seq current)
                                  :missing-blobs (missing-blobs root request))]
              (write-edn! (preview-path root id) preview)
              {:ok true :status 201 :body response})))))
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

(defn- link-present? [links from relation to]
  (boolean (some #(= [from relation to] %) links)))

(defn- add-link [links link]
  (if (link-present? links (nth link 0) (nth link 1) (nth link 2))
    links
    (conj links link)))

(defn- remove-link [links from relation to]
  (vec (remove #(= [from relation to] %) links)))

(defn- active-version [seq transaction-id]
  {:state :active :seq seq :committed-at (now) :transaction-id transaction-id})

(defn- apply-create [state op temp-map seq transaction-id]
  (let [temp-id (:temp-id op)
        record (:record op)
        ref (record-ref (:space-id state) (str "r-" (uuid)))
        revision (str "rev:" (uuid))
        fields (or (:fields record) {})
        entry {:record (merge record
                              {:ref ref
                               :revision revision
                               :recorded-at (or (:recorded-at record) (now))
                               :fields fields})
               :meta (or (:meta op) {})
               :version (active-version seq transaction-id)
               :links []}]
    {:state (assoc-in state [:records (entry-key ref)] entry)
     :temp-map (assoc temp-map temp-id ref)
     :item {:status :new :temp-id temp-id :ref ref :revision revision}
     :changed true}))

(defn- apply-generic-op [state op temp-map seq]
  (let [op-ref (resolve-op-ref temp-map (:ref op))]
    (case (:op op)
      :record/create (apply-create state op temp-map seq nil)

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

(defn- apply-task-op [state vocab op temp-map seq transaction-id]
  (let [{:keys [ok descriptor] :as plan} (task-plan state vocab op)]
    (cond
      (not ok) {:error plan}

      (= :task/derive (:op op))
      (let [created (apply-create state (assoc plan :temp-id (:temp-id op)) temp-map seq transaction-id)
            ref (get-in created [:item :ref])]
        (-> created
            (assoc-in [:state :records (entry-key ref) :links] [[ref :derived-from (:source descriptor)]])
            (update :item merge descriptor)))

      :else
      (let [ref (:ref op)
            revision (str "rev:" (uuid))
            entry (-> (:entry plan)
                      (assoc-in [:record :revision] revision)
                      (assoc :version (active-version seq transaction-id)))]
        {:state (assoc-in state [:records (entry-key ref)] entry)
         :temp-map temp-map
         :item (assoc descriptor :status :changed :ref ref :revision revision)
         :changed true}))))

(defn- apply-op [state vocab op temp-map seq transaction-id]
  (if (task/task-op? (:op op))
    (apply-task-op state vocab op temp-map seq transaction-id)
    (if-let [blocked (generic-task-problem state temp-map #{} op)]
      {:error blocked}
      (let [result (apply-generic-op state op temp-map seq)]
        (cond-> result
          (:error result) (assoc-in [:error :code] :validation-failed))))))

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

(defn- apply-ops [state vocab ops seq transaction-id]
  (reduce (fn [{:keys [state temp-map items changed]} op]
            (let [result (apply-op state vocab op temp-map seq transaction-id)]
              (if-let [error (:error result)]
                (reduced {:error (operation-error error (count items))})
                {:state (:state result)
                 :temp-map (:temp-map result)
                 :items (conj items (assoc (:item result) :op-index (count items)))
                 :changed (or changed (:changed result))})))
          {:state state :temp-map {} :items [] :changed false}
          ops))

(defn- durable-change [item]
  (when (:ref item)
    (assoc (select-keys item [:ref :revision :action :before :after :source :source-revision]) :state :active)))

(defn- persist-commit! [root vocab next-seq preview request transaction-id subject {:keys [state items changed]}]
  (let [committed-at (now)
        items (mapv (fn [item]
                      (cond-> item
                        (:ref item) (update :ref #(parse-ref (:space-id state) %))))
                    items)
        receipt {:transaction-id transaction-id
                 :preview-id (:preview-id request)
                 :preview-digest (:preview-digest request)
                 :vocabulary (:vocabulary vocab)
                 :status (if changed :committed :unchanged)
                 :prepared-by (:prepared-by preview)
                 :committed-by subject
                 :completed-at committed-at
                 :committed-at (when changed committed-at)
                 :seq (when changed next-seq)
                 :items items}]
    (when changed
      (let [next-state (remember-pending-receipt root (assoc state :head-seq next-seq) receipt)]
        (write-edn! (state-file root) next-state)
        (append-edn! (commits-file root)
                     {:seq next-seq
                      :committed-at committed-at
                      :transaction-id transaction-id
                      :changed (into [] (keep durable-change) items)
                      :entries (into [] (keep #(when-let [ref (:ref %)] (record-entry next-state ref))) items)})))
    (write-edn! (transaction-path root transaction-id) receipt)
    {:ok true :status 201 :body receipt}))

(defn- commit-ops [cfg space root transaction-id request subject preview]
  (let [current (state cfg space)
        ops (:ops (:request preview))
        missing (missing-blobs root (:request preview))
        vocab (vocabulary cfg space)
        invalid-patch (some #(invalid-patch-op current vocab %) ops)
        base (base-map (:request preview))
        invalid-base (first (remove #(base-ok? current base %) ops))]
    (cond
      (seq missing)
      {:ok false :status 409 :code :missing-blob :message "preview references missing blobs" :details {:blobs missing}}

      invalid-patch
      {:ok false :status 422 :code :validation-failed :message (str "missing required fields: " (str/join ", " (sort (map name (:missing invalid-patch))))) :details {:ref (:ref invalid-patch)}}

      invalid-base
      {:ok false :status 409 :code :revision-conflict :message "base revision conflict" :details {:ref (:ref invalid-base)}}

      :else
      (let [next-seq (inc (or (:head-seq current) 0))
            applied (apply-ops current vocab ops next-seq transaction-id)]
        (or (:error applied)
            (persist-commit! root vocab next-seq preview request transaction-id subject applied))))))

(defn commit-preview [cfg space transaction-id request subject]
  (if-let [root (spaces/space-root cfg space)]
    (if-let [existing (read-receipt root transaction-id)]
      (if (and (= (:preview-id existing) (:preview-id request))
               (= (:preview-digest existing) (:preview-digest request)))
        {:ok true :status 200 :body existing}
        {:ok false :status 409 :code :operation-id-reused :message "operation id reused"})
      (if-let [marker (pending-receipt root transaction-id)]
        (reconciliation-required transaction-id marker)
        (if-let [preview (read-edn-file (preview-path root (:preview-id request)))]
          (cond
            (not= (:preview-digest request) (:digest preview))
            {:ok false :status 409 :code :preview-expired :message "preview digest mismatch"}

            (> (.getTime (now)) (.getTime (js/Date. (:expires-at preview))))
            {:ok false :status 410 :code :preview-expired :message "preview expired"}

            :else (commit-ops cfg space root transaction-id request subject preview))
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
    (if-let [receipt (read-receipt root transaction-id)]
      {:ok true :body receipt}
      (if-let [marker (pending-receipt root transaction-id)]
        (reconciliation-required transaction-id marker)
        {:ok false :status 404 :code :not-found :message "transaction not found"}))
    {:ok false :status 404 :code :not-found :message "unknown space"}))

(defn object-model [cfg space]
  (let [model (model-page cfg space)]
    {:space/id (space-id cfg space)
     :model model
     :model-path "Library/Objects.md"
     :vocabulary (select-keys (vocabulary cfg space) [:vocabulary])
     :pages (or (spaces/pages cfg space) [])}))
