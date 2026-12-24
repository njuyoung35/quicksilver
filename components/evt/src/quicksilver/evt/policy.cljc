(ns quicksilver.evt.policy)

(def default-policy
  {:ops/* {:archive :zst :retain-days 365}
   :sim/* {:archive :zst :retain-days nil}
   :ingest/* {:archive :none :retain-days 180}
   :diag/* {:archive :none :retain-days 30}
   :default {:archive :none :retain-days 90}})

(defn resolve-policy
  "Resolve a kind by exact key, namespace wildcard, then :default."
  [evt-kind policy-table]
  (let [wildcard (when-let [kind-namespace (namespace evt-kind)]
                   (keyword kind-namespace "*"))]
    (or (get policy-table evt-kind)
        (when wildcard (get policy-table wildcard))
        (get policy-table :default))))
