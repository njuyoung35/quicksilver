(ns qs.host.revision.scan
  "Markdown scanner for the revision layer. It never follows links and never
  reads file bodies; Git hashes the selected bytes later."
  (:require [clojure.string :as str]
            [promesa.core :as p]
            [qs.revision.ids :as ids]
            ["node:fs/promises" :as fs]
            ["node:path" :as path]))

(def max-file-bytes (* 8 1024 1024))
(def max-files 10000)
(def skipped-directories #{".git" ".qs" "node_modules" ".trash"})

(defn- skipped-directory? [name]
  (or (contains? skipped-directories name)
      (str/starts-with? name ".")))

(defn- relative-posix [root file]
  (-> (path/relative root file)
      (str/replace #"\\" "/")))

(defn- file-entry [root file]
  (p/let [stat (fs/lstat file)]
    (when-not (.isFile stat)
      (throw (ex-info "revision scan found a non-regular file"
                      {:code :unsupported-file :path (relative-posix root file)})))
    (when (> (js/Number (.-size stat)) max-file-bytes)
      (throw (ex-info "revision scan file exceeds the limit"
                      {:code :limit-exceeded
                       :path (relative-posix root file)
                       :bytes (js/Number (.-size stat))})))
    (let [rel (relative-posix root file)]
      (when-not (ids/valid-path? rel)
        (throw (ex-info "revision scan found an invalid path"
                        {:code :invalid-path :path rel})))
      {:path rel :size (js/Number (.-size stat))})))

(defn- walk [root directory]
  (p/let [entries (fs/readdir directory #js {:withFileTypes true})]
    (-> (js/Promise.all
         (clj->js
          (for [entry (array-seq entries)
                :let [name (.-name entry)
                      full (path/join directory name)]]
            (cond
              (and (.isDirectory entry) (skipped-directory? name)) (p/resolved [])
              (.isDirectory entry) (walk root full)
              (and (.isFile entry) (ids/markdown-path? name)) (p/let [entry (file-entry root full)] [entry])
              :else (p/resolved [])))))
        (.then (fn [groups] (vec (mapcat identity groups)))))))

(defn scan
  "Returns sorted {:path :size} maps for visible Markdown files under root."
  [root]
  (-> (walk root root)
      (.then (fn [entries]
               (let [entries (vec (sort-by :path entries))]
                 (when (> (count entries) max-files)
                   (throw (ex-info "revision scan found too many files"
                                   {:code :limit-exceeded
                                    :files (count entries)
                                    :max-files max-files})))
                 entries)))))
