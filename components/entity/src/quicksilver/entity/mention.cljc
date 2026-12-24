(ns quicksilver.entity.mention
  (:require [clojure.string :as str]
            [quicksilver.entity.normalize :as normalize]))

(def ^:private url-pattern
  #"[a-zA-Z][a-zA-Z0-9+.-]*://\S+")

(def ^:private handle-pattern
  #"(?:^|[^A-Za-z0-9._%+-])@([A-Za-z0-9][A-Za-z0-9._-]{0,62})")

(def ^:private code-pattern
  #"(?:^|[^A-Za-z0-9_/-])([A-Z][A-Z0-9]*(?:[-_][A-Z0-9]+)*)(?![A-Za-z0-9_-])")

(def ^:private trailing-handle-separators #"[.-]+$")

(defn- handle-mentions [text]
  (into #{}
        (keep (fn [[_ candidate]]
                (when-let [norm (normalize/normalize-sign
                                 :handle
                                 (str/replace candidate trailing-handle-separators ""))]
                  (str "handle:" norm))))
        (re-seq handle-pattern text)))

(defn- code-mentions [text]
  (into #{}
        (keep (fn [[_ candidate]]
                (when-let [norm (normalize/normalize-sign :code candidate)]
                  (str "code:" norm))))
        (re-seq code-pattern text)))

(defn extract-mentions
  "Return a set of canonical mention keys found in body text.

  URLs are masked before scanning. Handles use the existing :handle normalization,
  and codes use the existing flexible :code normalization and UUID rejection."
  [body]
  (let [masked (str/replace body url-pattern " ")]
    (into (handle-mentions masked) (code-mentions masked))))
