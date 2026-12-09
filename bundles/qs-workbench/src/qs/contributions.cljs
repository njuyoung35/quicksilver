(ns qs.contributions
  "Pure projections of explicitly bound legacy module definitions.")

(defn module [value owner]
  (let [{:keys [manifest commands]} value]
    (when-not (and (= 1 (:qs/module manifest))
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
