(ns qs.fs
  "Small filesystem helpers: JSON/EDN reads, atomic JSON writes."
  (:require [clojure.edn :as edn]
            ["node:fs" :as fs]))

(defn exists? [file]
  (fs/existsSync file))

(defn ensure-dir! [dir]
  (fs/mkdirSync dir #js {:recursive true}))

(defn read-json [file]
  (js->clj (js/JSON.parse (fs/readFileSync file "utf8")) :keywordize-keys true))

(defn read-edn [file]
  (edn/read-string (fs/readFileSync file "utf8")))

(defn- temp-file [file]
  (str file ".tmp-" (.-pid js/process) "-" (.getTime (js/Date.))))

(defn write-json!
  "Writes JSON through a temporary file so readers never see a partial file."
  [file data]
  (let [tmp (temp-file file)]
    (fs/writeFileSync tmp (js/JSON.stringify (clj->js data) nil 2))
    (fs/renameSync tmp file)))
