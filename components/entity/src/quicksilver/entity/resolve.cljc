(ns quicksilver.entity.resolve
  (:require [clojure.string :as str]
            [quicksilver.entity.normalize :as normalize]
            [quicksilver.entity.schema :as schema]
            [quicksilver.proto.api :as proto]))

(defn- desig-candidates [value schemes]
  (into [] (keep (fn [scheme]
                   (when-some [norm (normalize/normalize-sign scheme value)]
                     {:scheme scheme :value norm})))
        schemes))

(defn infer-sign [sign]
  (cond
    (uuid? sign) [{:scheme :id :value sign}]
    (string? sign)
    (let [value (normalize/trim-sign sign)]
      (cond
        (normalize/uuid-string? value) [{:scheme :id :value #?(:clj (parse-uuid value) :cljs (uuid value))}]
        (str/starts-with? value "@") (desig-candidates value [:handle])
        (normalize/uri-sign? value) (desig-candidates value [:uri])
        (or (re-find #"[-_]" value) (re-matches #"[A-Za-z]+[0-9]+" value))
        (desig-candidates value [:code :handle :label :nick])
        :else (desig-candidates value [:handle :code :label :nick])))
    :else []))

(defn- select-only [desigs]
  (if (next desigs)
    {:status :ambiguous}
    {:status :selected :desig (first desigs)}))

(defn- retired-ms [desig]
  (inst-ms (:desig/retired-at desig)))

(defn- select-latest [desigs]
  (let [[latest runner-up] (sort-by retired-ms > desigs)]
    (if (and runner-up (= (retired-ms latest) (retired-ms runner-up)))
      {:status :ambiguous}
      {:status :selected :desig latest})))

(defn select-desig [candidates]
  (let [{active true retired false} (group-by (comp nil? :desig/retired-at) candidates)]
    (cond
      (seq active) (select-only active)
      (empty? retired) {:status :not-found}
      (#{:label :nick} (:desig/scheme (first retired))) (select-only retired)
      :else (select-latest retired))))

(defn- chain-error [message chain id]
  (proto/err :qs/internal message {:redirect-chain chain :anchor/id id}))

(defn follow-merge-chain [get-anchor id]
  (loop [current id, chain [], visited #{}]
    (if (contains? visited current)
      (chain-error "Anchor merge chain contains a cycle" chain current)
      (if-let [anchor (get-anchor current)]
        (let [path (conj chain current)
              target (:anchor/merged-into anchor)]
          (if (not= current (:anchor/id anchor))
            (chain-error "Anchor lookup returned a different ID" path current)
            (case (:anchor/status anchor)
              (:active :archived) (proto/ok {:anchor anchor :redirect-chain path})
              :merged (cond
                        (> (count path) schema/max-merge-hops)
                        (chain-error "Anchor merge chain exceeds the hop limit" path current)

                        (not (schema/anchor-id? target))
                        (chain-error "Merged anchor has an invalid target" path current)

                        :else (recur target path (conj visited current)))
              (chain-error "Anchor merge chain contains an invalid anchor status" path current))))
        (if (empty? chain)
          (proto/err :qs/not-found "Anchor not found" {:anchor/id current})
          (chain-error "Anchor merge target not found" chain current))))))

(defn- unresolved [status]
  {:status status :anchor nil :matched-desig nil :redirect-chain [] :via nil})

(defn- resolve-target [get-anchor id desig]
  (let [{:keys [ok data error] :as result} (follow-merge-chain get-anchor id)]
    (if ok
      (let [{:keys [anchor redirect-chain]} data
            merged? (some? (next redirect-chain))
            retired? (some? (:desig/retired-at desig))]
        {:status (if (or merged? retired?) :redirected :resolved)
         :anchor anchor
         :matched-desig desig
         :redirect-chain redirect-chain
         :via (cond
                retired? :retired-desig
                merged? :merged-anchor
                desig :active
                :else :direct-id)})
      (if (= :qs/not-found (:code error))
        (if desig
          (proto/err :qs/internal "Designation target not found" {:desig/id (:desig/id desig) :anchor/id id})
          (unresolved :not-found))
        result))))

(defn resolve-sign [get-anchor find-desigs sign]
  (loop [candidates (seq (infer-sign sign))]
    (if-let [{:keys [scheme value]} (first candidates)]
      (if (= :id scheme)
        (resolve-target get-anchor value nil)
        (let [{:keys [status desig]} (select-desig (find-desigs scheme value))]
          (case status
            :selected (resolve-target get-anchor (:desig/target desig) desig)
            :ambiguous (unresolved :ambiguous)
            :not-found (recur (next candidates)))))
      (unresolved :not-found))))
