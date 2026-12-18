(ns qs.ui.workbench.revision
  "Pure context and formatting for the Workbench revision history section."
  (:require [clojure.string :as str]
            [qs.ui.workbench.model :as model]))

(defn context [state]
  (when-not (:loading state)
    (when (and (true? (get-in state [:workbench :revision]))
               (string? (:space state)) (seq (:space state))
               (string? (:currentPath state)) (seq (:currentPath state)))
      (let [file {:space (:space state) :path (:currentPath state)}]
        (if (:mobile? state)
          (when (and (get-in state [:layout :right-drawer])
                     (contains? (model/right-drawer-containers state) "rhs"))
            (assoc file :view :drawer))
          (when (get-in state [:layout :right?])
            (assoc file :view :sidebar)))))))

(defn keep-current [state]
  (if-let [session (:revision-inspector state)]
    (let [current (context state)]
      (cond
        (not= (:context session) current) (dissoc state :revision-inspector)
        (and (:pending session)
             (not= (get-in session [:pending :context]) current))
        (update state :revision-inspector dissoc :pending)
        :else state))
    state))

(defn short-rev [rev]
  (when (string? rev)
    (subs rev 0 (min 10 (count rev)))))

(defn uncommitted-count [status]
  (count (:uncommitted status)))

(defn visible-commits [log limit]
  (vec (take limit (:commits log))))

(defn trim-diff [text]
  (when (string? text)
    (if (> (count text) 6000)
      {:text (subs text 0 6000) :truncated? true}
      {:text text :truncated? false})))

(defn commit-label [commit]
  (let [author (get-in commit [:author :name])
        when-text (:created-at commit)]
    (str (or (:message commit) "(no message)")
         (when (seq author) (str " · " author))
         (when when-text (str " · " when-text)))))
