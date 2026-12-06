(ns format-edn-blocks
  "Format and lint fenced EDN blocks in Markdown files.

  Usage:
    nbb scripts/format-edn-blocks.cljs [--write] [--check] file.md ...

  Without --write the formatted text and findings are printed only."
  (:require [cljs.pprint :as pp]
            [clojure.edn :as edn]
            [clojure.string :as str]
            ["node:fs" :as fs]))

(def fence-re #"(?s)```edn\s*\n(.*?)\n```")

(defn- blocks [text]
  (map (fn [match] (second (re-find fence-re (if (string? match) match (first match))))) (re-seq fence-re text)))

(defn- format-edn [text]
  (let [value (edn/read-string text)]
    (str/trimr (with-out-str (pp/pprint value)))))

(defn- duplicate-values [values]
  (->> values frequencies (filter (fn [[_ n]] (> n 1))) keys vec))

(defn- type-set [value]
  (cond
    (= value :any) #{:any}
    (set? value) value
    (keyword? value) #{value}
    :else #{}))

(defn- lint-pim [value]
  (let [types (:pim/types value)
        fields (:pim/fields value)
        field-names (set (map name (keys fields)))
        required (mapcat (fn [[_ type]] (map name (:required type))) types)
        missing-required (remove field-names required)
        ids (concat (map :pim/id (vals types))
                    (map :pim/id (vals (:pim/relations value)))
                    (map :pim/id (vals (:pim/views value))))
        duplicate-ids (duplicate-values (keep identity ids))
        views (:pim/views value)
        view-types (mapcat (fn [[_ view]] (map name (:types view))) views)
        unknown-view-types (remove (set (map name (keys types))) view-types)
        relation-types (mapcat (fn [[_ relation]]
                                 (concat (type-set (:from relation)) (type-set (:to relation))))
                               (:pim/relations value))
        unknown-relation-types (remove #(or (= :any %) (contains? (set (map name (keys types))) (name %))) relation-types)]
    (cond-> []
      (seq missing-required) (conj (str "types require unknown fields: " (str/join ", " (distinct missing-required))))
      (seq duplicate-ids) (conj (str "duplicate PIM ids: " (str/join ", " duplicate-ids)))
      (seq unknown-view-types) (conj (str "views reference unknown types: " (str/join ", " (distinct unknown-view-types))))
      (seq unknown-relation-types) (conj (str "relations reference unknown types: " (str/join ", " (distinct (map name unknown-relation-types))))))))

(defn- lint-objects [value pim]
  (let [taxa (:taxa value)
        pim-types (set (map name (keys (:pim/types pim))))
        taxa-names (set (map name (keys taxa)))
        missing-types (remove pim-types taxa-names)
        extra-types (remove taxa-names pim-types)
        handles (concat (map :handle (vals taxa)) (map :handle (vals (:frames value))))
        duplicate-handles (duplicate-values (keep identity handles))
        relations (:relations value)
        relation-types (mapcat (fn [[_ relation]]
                                 (concat (type-set (:from relation)) (type-set (:to relation))))
                               relations)
        unknown-relation-types (remove #(or (= :any %) (contains? taxa-names (name %))) relation-types)]
    (cond-> []
      (seq missing-types) (conj (str "taxa not in PIM vocabulary: " (str/join ", " missing-types)))
      (seq extra-types) (conj (str "PIM types missing from taxa: " (str/join ", " extra-types)))
      (seq duplicate-handles) (conj (str "duplicate handles: " (str/join ", " duplicate-handles)))
      (seq unknown-relation-types) (conj (str "relations reference unknown taxa: " (str/join ", " (distinct (map name unknown-relation-types))))))))

(defn- main [args]
  (let [write? (some #{"--write"} args)
        check? (some #{"--check"} args)
        files (remove #(str/starts-with? % "--") args)
        results
        (mapv (fn [file]
                (let [text (fs/readFileSync file "utf8")
                      parsed (mapv (fn [block]
                                     (try {:ok true :value (edn/read-string block)}
                                          (catch :default error
                                            {:ok false :error (ex-message error) :block block})))
                                   (blocks text))
                      errors (keep #(when-not (:ok %) (:error %)) parsed)
                      values (keep #(when (:ok %) (:value %)) parsed)
                      formatted (str/replace text fence-re
                                             (fn [match]
                                               (let [match (if (string? match) match (first match))
                                                       block (second (re-find fence-re match))]
                                                 (try
                                                   (str "```edn\n" (format-edn block) "\n```")
                                                   (catch :default _ match)))))
                      pim-first (first (filter #(contains? % :pim/types) values))
                      object-first (first (filter #(contains? % :taxa) values))
                      findings (cond-> errors
                                 (and pim-first object-first) (into (lint-objects object-first pim-first))
                                 pim-first (into (lint-pim pim-first)))]
                  {:file file :errors errors :findings (vec findings) :formatted formatted :changed? (not= formatted text)}))
          files)]
    (doseq [{:keys [file findings formatted changed?]} results]
      (println (str "==" file " =="))
      (if (seq findings)
        (doseq [finding findings] (println "  ! " finding))
        (println "  ok  EDN syntax/structure"))
      (when (and write? changed?)
        (fs/writeFileSync file formatted)
        (println "  wrote formatted EDN")))
    (when check?
      (js/process.exit (if (or (some #(or (seq (:findings %)) (:changed? %)) results)) 1 0)))))

(main *command-line-args*)
