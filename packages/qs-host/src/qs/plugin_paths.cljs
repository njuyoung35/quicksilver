(ns qs.plugin-paths
  "Filesystem discovery for the legacy manifest reader."
  (:require [clojure.string :as str]
            ["node:fs" :as fs]
            ["node:path" :as path]))

(defn directories [dir]
  (if (and dir (fs/existsSync dir))
    (->> (.readdirSync fs dir #js {:withFileTypes true})
         (filter #(.isDirectory %))
         (map #(.-name %))
         (remove #(or (str/starts-with? % ".")
                      (str/starts-with? % "_")
                      (fs/existsSync (path/join dir % ".qs-source-group"))))
         sort)
    []))
