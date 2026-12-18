(ns quicksilver.smoke-kondo-base.core
  (:require [quicksilver.smoke-kondo.api :as smoke-kondo]))

(defn normalize-label [label]
  (smoke-kondo/normalize-label label))
