(ns qs.contributions
  "Pure projections of explicitly bound legacy module definitions.")

(defn feature [value owner]
  (let [{:keys [manifest commands]} value]
    (when-not (and (or (= 1 (:qs/module manifest)) (= 1 (:qs/feature manifest)))
                   (string? (:id manifest)) (seq (:id manifest))
                   (string? (:version manifest)) (seq (:version manifest))
                   (integer? (:api manifest))
                   (or (nil? commands) (vector? commands)))
      (throw (ex-info "invalid code module definition" {:owner owner})))
    {:manifest manifest
     :commands (mapv #(assoc % :owner owner) commands)}))

(defn devices [manifests]
  (reduce merge {} (keep :devices manifests)))

(defn input-prefixes [manifests]
  (vec (mapcat :input-prefixes manifests)))

(defn module
  "Deprecated alias for feature."
  [value owner]
  (feature value owner))
