(ns revision-contract
  "M0/M1 contract for the Git-backed revision store, run by nbb."
  (:require [clojure.string :as str]
            [promesa.core :as p]
            [qs.host.revision.scan :as scan]
            [qs.host.revision.store :as store]
            [qs.revision.ids :as ids]
            [qs.revision.message :as message]
            [qs.revision.plan :as plan]
            ["node:fs/promises" :as fs]
            ["node:os" :as os]
            ["node:path" :as path]))

(def failures (atom 0))

(defn fail! [label detail]
  (swap! failures inc)
  (js/console.error (str "FAIL " label ": " detail)))

(defn check! [label value]
  (when-not value (fail! label "expected truthy")))

(defn check= [label expected actual]
  (when-not (= expected actual)
    (fail! label (str "expected " (pr-str expected) ", got " (pr-str actual)))))

(defn check-bytes= [label expected actual]
  (when-not (and (some? actual) (.equals expected actual))
    (fail! label "byte sequences differ")))

(defn- unwrap-error [error]
  (loop [current error depth 0]
    (if (and (< depth 8)
             (= :sci/error (:type (ex-data current)))
             (ex-cause current))
      (recur (ex-cause current) (inc depth))
      current)))

(defn expect-code!
  [label code thunk]
  (-> (try
        (thunk)
        (catch :default error
          (p/rejected error)))
      (.then (fn [_] (fail! label "did not reject")))
      (.catch (fn [wrapped]
                (let [error (unwrap-error wrapped)
                      actual (:code (ex-data error))]
                  (when-not (= code actual)
                    (fail! label (str "expected " code ", got " actual ": " (ex-message error)))))))))

(defn- make-space! []
  (p/let [tmp (fs/mkdtemp (path/join (os/tmpdir) "qs-revision-contract-"))
          space (path/join tmp "space")]
    (fs/mkdir (path/join space "sub") #js {:recursive true})
    (fs/mkdir (path/join space "Folder") #js {:recursive true})
    (fs/mkdir (path/join space ".hidden") #js {:recursive true})
    (let [body (js/Buffer.from (str (js/String.fromCharCode 0xfeff)
                                    "---\r\ntitle: exact\r\n---\r\nHello 🌙\r\n")
                               "utf8")
          edited (js/Buffer.from "---\r\ntitle: exact\r\n---\r\nEdited outside\r\n" "utf8")]
      (p/let [_ (fs/writeFile (path/join space "a.md") body)
              _ (fs/writeFile (path/join space "sub/b.md") "# B\n")
              _ (fs/writeFile (path/join space "Folder/한글 note.md") "# 한글\n")
              _ (fs/writeFile (path/join space ".hidden/c.md") "# hidden\n")
              _ (fs/writeFile (path/join space "notes.txt") "not tracked\n")
              entries (scan/scan space)]
        {:tmp tmp :space space :body body :edited edited :entries entries}))))

(defn- pure-checks! []
  (check! "40-char rev" (ids/full-rev? (apply str (repeat 40 "a"))))
  (check! "64-char rev" (ids/full-rev? (apply str (repeat 64 "a"))))
  (check! "short rev refused" (not (ids/full-rev? "abc1234")))
  (check! "rev expression refused" (not (ids/full-rev? "HEAD~1")))
  (check= "range HEAD" :head (ids/range-end "HEAD"))
  (check= "range WORKING" :working (ids/range-end "WORKING"))
  (check! "markdown path" (ids/valid-path? "sub/한글 note.md"))
  (check! "traversal refused" (not (ids/valid-path? "../secret.md")))
  (check! "absolute refused" (not (ids/valid-path? "/secret.md")))
  (check! "backslash refused" (not (ids/valid-path? "sub\\secret.md")))
  (check! "hidden state refused" (not (ids/valid-path? ".qs/state.md")))
  (check! "non-markdown refused" (not (ids/valid-path? "notes.txt")))
  (check= "message summary" "Create 2 pages, Update 1 page"
          (message/summary [{:status :added} {:status :added} {:status :modified}]))
  (check= "operation trailer round-trip"
          "123e4567-e89b-42d3-a456-426614174000"
          (message/operation-id-of
           (message/with-operation-id "x" "123e4567-e89b-42d3-a456-426614174000")))
  (check! "plan refuses disabled"
          (not (:ok (plan/snapshot-plan {:mode :disabled}))))
  (check! "plan accepts manual"
          (:ok (plan/snapshot-plan {:mode :manual :operation-id "123e4567-e89b-42d3-a456-426614174000"}))))

(defn run! []
  (pure-checks!)
  (p/let [{:keys [tmp space body edited entries]} (make-space!)]
    (check= "scan paths" ["Folder/한글 note.md" "a.md" "sub/b.md"] (mapv :path entries))
    (p/let [status0 (store/init! space {:mode :manual})]
      (check= "mode" :manual (:mode status0))
      (check= "no head" nil (:head status0))
      (check= "three uncommitted" 3 (count (:uncommitted status0)))
      (p/let [snap1 (store/snapshot! space {:operation-id "11111111-1111-4111-8111-111111111111"
                                            :message "first"})]
        (check! "first committed" (:committed snap1))
        (check! "full head" (ids/full-rev? (:head snap1)))
        (check= "three changes" 3 (count (:changes snap1)))
        (p/let [bytes (store/show space (:head snap1) "a.md")
                unicode (store/show space (:head snap1) "Folder/한글 note.md")
                _ (check-bytes= "exact BOM/CRLF bytes" body bytes)
                _ (check-bytes= "unicode path bytes" (js/Buffer.from "# 한글\n" "utf8") unicode)
                log (store/log space {:limit 10})
                _ (check= "one commit" 1 (count (:commits log)))
                _ (check= "commit message" "first" (:message (clojure.core/first (:commits log))))
                changes (store/changes space (:head snap1))
                _ (check= "root changes" 3 (count changes))
                again (store/snapshot! space {:operation-id "11111111-1111-4111-8111-111111111111"
                                              :message "first"})
                _ (check= "idempotent receipt" (:head snap1) (:head again))
                noop (store/snapshot! space {:message "nothing changed"})
                _ (check= "no-op" false (:committed noop))
                _ (check= "no-op head" (:head snap1) (:head noop))]
          (p/let [_ (fs/writeFile (path/join space "a.md") edited)
                  working-diff (store/diff space {:from "HEAD" :to "WORKING" :path "a.md"})
                  _ (check! "working diff sees edit" (and working-diff (str/includes? working-diff "+Edited outside")))
                  second (store/snapshot! space {:message "edit"})]
            (check! "edit committed" (:committed second))
            (check= "one modified" 1 (count (:changes second)))
            (p/let [old-bytes (store/show space (:head snap1) "a.md")
                    new-bytes (store/show space (:head second) "a.md")
                    _ (check-bytes= "old revision bytes" body old-bytes)
                    _ (check-bytes= "new revision bytes" edited new-bytes)
                    _ (expect-code! "head mismatch" :revision-head-mismatch
                                    #(store/snapshot! space {:expected-head (:head snap1)
                                                             :message "stale"}))
                    _ (expect-code! "invalid show path" :invalid-path
                                    #(store/show space (:head second) "../secret.md"))
                    _ (expect-code! "invalid before" :invalid-revision
                                    #(store/log space {:before "abc"}))]
              (p/let [file-log (store/log space {:limit 10 :path "a.md"})
                    _ (check= "path log has two commits" 2 (count (:commits file-log)))
                    _ (fs/unlink (path/join space "sub/b.md"))
                      deleted (store/snapshot! space {:message "delete"})
                      _ (check= "one deleted" 1 (count (:changes deleted)))
                      status (store/status space)
                      _ (check= "clean after delete" [] (:uncommitted status))
                      _ (check= "three commits" 3 (:commits status))
                      git-dir (path/join space ".qs" "revisions" "git")
                      git-exists (-> (fs/stat git-dir) (.then (fn [_] true)) (.catch (fn [_] false)))
                      dot-git (-> (fs/stat (path/join space ".git")) (.then (fn [_] true)) (.catch (fn [_] false)))
                      _ (check! "shadow git exists" git-exists)
                      _ (check! "no .git in space" (not dot-git))
                      reopened (store/init! space {:mode :manual})
                      _ (check= "reinit keeps head" (:head deleted) (:head reopened))]
                (js/console.log "revision contract passed")
                (fs/rm tmp #js {:recursive true :force true})))))))))

(-> (run!)
    (.then (fn [_] (js/process.exit (if (zero? @failures) 0 1))))
    (.catch (fn [error]
              (js/console.error (.-stack error))
              (js/process.exit 1))))
