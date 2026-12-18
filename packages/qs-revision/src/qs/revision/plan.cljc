(ns qs.revision.plan
  "Pure validation for a manual or managed snapshot."
  (:require [qs.revision.ids :as ids]
            [qs.revision.message :as message]))

(defn snapshot-plan
  [{:keys [mode expected-head paths operation-id message]}]
  (cond
    (not (contains? #{:manual :managed} mode))
    {:ok false :code :revision-disabled :message "revisions are disabled for this space"}

    (and expected-head (not (ids/full-rev? expected-head)))
    {:ok false :code :invalid-revision :message "expected-head must be a full commit id"}

    (and operation-id (not (ids/operation-id? operation-id)))
    {:ok false :code :invalid-operation-id :message "operation-id must be a UUID"}

    (and message (not (message/valid-message? message)))
    {:ok false :code :invalid-message :message "message is blank, too long or contains NUL"}

    (and paths (not (every? ids/valid-path? paths)))
    {:ok false :code :invalid-path :message "paths must be visible Space-relative Markdown paths"}

    :else
    {:ok true
     :plan {:expected-head expected-head
            :paths (vec paths)
            :operation-id operation-id
            :message message}}))
