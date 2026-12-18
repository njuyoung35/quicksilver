(ns qs.revision.ids
  "Pure identifiers, modes and space-relative paths for the revision layer."
  (:require [clojure.string :as str]))

(def modes #{:disabled :manual :managed})

(defn mode? [value]
  (contains? modes value))

(defn full-rev?
  "A complete Git object id. Short hashes and rev expressions are refused."
  [value]
  (and (string? value)
       (boolean (re-matches #"[0-9a-f]{40}(?:[0-9a-f]{24})?" value))))

(defn range-end
  "HEAD/WORKING or a full commit id. Returns nil for anything else."
  [value]
  (cond
    (not (string? value)) nil
    (= value "HEAD") :head
    (= value "WORKING") :working
    (full-rev? value) value
    :else nil))

(defn operation-id? [value]
  (and (string? value)
       (boolean (re-matches #"[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}" value))))

(defn markdown-path? [value]
  (and (string? value)
       (let [lower (str/lower-case value)]
         (or (str/ends-with? lower ".md")
             (str/ends-with? lower ".markdown")))))

(defn space-path?
  "A visible, relative, POSIX-shaped path inside a Space.
  No normalization happens: . and .. are refused rather than resolved."
  [value]
  (let [parts (when (string? value) (str/split value #"/" -1))]
    (and (string? value)
         (<= 1 (count value) 1024)
         (not (re-find #"[\u0000-\u001f\u007f]" value))
         (not (str/includes? value "\\"))
         (not (str/starts-with? value "/"))
         (seq parts)
         (every? (fn [part]
                   (and (not (str/blank? part))
                        (not (contains? #{"." ".."} part))
                        (<= (count part) 255)))
                 parts)
         (not (contains? #{".qs" ".git"} (first parts))))))

(defn valid-path? [value]
  (and (space-path? value) (markdown-path? value)))

(defn rev-or-head? [value]
  (or (= value "HEAD") (= value "WORKING") (full-rev? value)))
