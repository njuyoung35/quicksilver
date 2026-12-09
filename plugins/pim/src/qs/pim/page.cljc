(ns qs.pim.page
  "Data-facing page operations. The caller supplies a trusted page reader."
  (:require [clojure.string :as str]))

(defn read-one
  "Returns page data or nil, without choosing a transport or presentation."
  [lookup {:keys [space path]}]
  (when (and (string? space) (seq space) (string? path) (seq path))
    (lookup space path)))

(defn parse-frontmatter
  "Splits an optional leading YAML-ish `---` block into simple key/value pairs."
  [text]
  (if-let [matched (re-matches #"(?s)^---\r?\n(.*?)\r?\n---\r?\n?(.*)$" text)]
    (let [head (nth matched 1)
          body (nth matched 2)
          fields (into {}
                       (keep (fn [line]
                               (when-let [kv (re-matches #"^\s*([A-Za-z0-9_-]+)\s*:\s*(.*)$" line)]
                                 [(keyword (nth kv 1)) (nth kv 2)]))
                       (str/split-lines head)))]
      {:frontmatter fields :frontmatter-text head :body body})
    {:frontmatter {} :body text}))
