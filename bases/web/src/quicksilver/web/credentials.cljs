(ns quicksilver.web.credentials
  "In-memory web adapter secret. Only the per-session CSRF token is retained;
  M4 bearer tokens never cross into this namespace, state, URL, or storage."
  (:require [clojure.string :as str]))

(defonce ^:private csrf (atom nil))

(defn set-csrf-token! [token]
  (reset! csrf (when (and (string? token) (not (str/blank? token))) token)))

(defn csrf-token []
  @csrf)

(defn clear! []
  (reset! csrf nil))
