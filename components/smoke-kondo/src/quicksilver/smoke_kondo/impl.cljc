(ns quicksilver.smoke-kondo.impl
  (:require [clojure.string :as str]))

(defn normalize-label [label]
  (-> label str/trim str/lower-case))
