(ns qs.ui.hiccup
  "Late binding for the declared part and instance markers. The input tree
   stays inspectable data; only the result may contain executable values."
  (:require [qs.ui.catalog :as catalog]
            [qs.ui.props :as props]
            [qs.ui.zag :as zag]))

(defn id-label [id] (subs (str id) 1))

(defn bind-view [runtime tree]
  (letfn [(walk [node owner]
            (cond
              (and (vector? node) (keyword? (first node)))
              (let [[tag second & tail] node
                    attrs (if (map? second) second {})
                    children (if (map? second) tail (rest node))
                    id (:qs/instance attrs)
                    scope (if id (zag/binding-for runtime id) owner)
                    part (:qs/part attrs)
                    args (:qs/args attrs [])
                    attrs (dissoc attrs :qs/part :qs/instance :qs/args)]
                (when (and (or id part) (not scope))
                  (catalog/reject! :missing-part-scope {:id id :part part}))
                (let [attrs (if part (props/merge-part attrs (zag/part-attrs scope part args)) attrs)
                      attrs (if id
                              (let [generation (:generation scope)]
                                (assoc attrs :replicant/key [id generation]
                                       :data-qs-instance (id-label id)
                                       :replicant/on-mount [:runtime/mount id generation]
                                       :replicant/on-unmount [:runtime/unmount id generation]))
                              attrs)]
                  (into [tag attrs] (map #(walk % scope)) children)))
              (sequential? node) (apply list (map #(walk % owner) node))
              :else node))]
    (walk tree nil)))
