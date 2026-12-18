(ns quicksilver.smoke-kondo.api
  (:require [quicksilver.smoke-kondo.impl :as impl]))

(defn normalize-label [label]
  (impl/normalize-label label))
