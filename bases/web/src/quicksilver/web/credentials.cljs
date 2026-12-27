(ns quicksilver.web.credentials
  "Tab-memory credentials. Never persisted, logged, or placed in workbench state."
  (:require [clojure.string :as str]))

(defonce ^:private tokens (atom {:read-token nil :append-token nil}))

(defn configure! [{:keys [read-token append-token]}]
  (swap! tokens
         (fn [current]
           (cond-> current
             (and (string? read-token) (not (str/blank? read-token)))
             (assoc :read-token read-token)

             (and (string? append-token) (not (str/blank? append-token)))
             (assoc :append-token append-token)))))

(defn clear! []
  (reset! tokens {:read-token nil :append-token nil}))

(defn read-token []
  (:read-token @tokens))

(defn append-token []
  (:append-token @tokens))

(defn present? []
  (boolean (or (read-token) (append-token))))
