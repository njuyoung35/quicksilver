(ns qs.http
  "Tiny router on node:http. Each route is [method pattern handler]; a pattern
  segment starting with `:` captures one segment, a final `*path` captures the
  rest, and a handler returns a response map {:status :headers :body}."
  (:require [clojure.string :as str]
            ["node:http" :as http]))

(defn json [body]
  {:status 200
   :headers {"content-type" "application/json; charset=utf-8"}
   :body (js/JSON.stringify (clj->js body))})

(defn json-error [status message]
  {:status status
   :headers {"content-type" "application/json; charset=utf-8"}
   :body (js/JSON.stringify #js {:error message})})

(defn html [body]
  {:status 200
   :headers {"content-type" "text/html; charset=utf-8"}
   :body body})

(defn not-found []
  {:status 404
   :headers {"content-type" "text/plain; charset=utf-8"}
   :body "404 Not Found\n"})

(defn server-error []
  {:status 500
   :headers {"content-type" "text/plain; charset=utf-8"}
   :body "500 Server Error\n"})

(defn- send! [res {:keys [status headers body]}]
  (.writeHead res status (clj->js headers))
  (.end res (or body "")))

(defn- segments [p]
  (->> (str/split p #"/") (remove str/blank?) vec))

(defn- match-segments [pattern path]
  (letfn [(walk [patterns parts params]
            (cond
              (empty? patterns) (when (empty? parts) params)

              (= (first patterns) "*path")
              (assoc params :path (str/join "/" parts))

              (str/starts-with? (first patterns) ":")
              (when (seq parts)
                (walk (rest patterns) (rest parts)
                      (assoc params
                             (keyword (subs (first patterns) 1))
                             (js/decodeURIComponent (first parts)))))

              :else
              (when (and (seq parts) (= (first patterns) (first parts)))
                (walk (rest patterns) (rest parts) params))))]
    (walk (segments pattern) (segments path) {})))

(defn- route-for [routes method pathname]
  (some (fn [[route-method pattern handler]]
          (when (= route-method method)
            (when-let [params (match-segments pattern pathname)]
              [handler params])))
        routes))

(defn- handle [routes req res]
  (let [url (js/URL. (str "http://localhost" (.-url req)))
        pathname (.-pathname url)
        found (route-for routes (.-method req) pathname)]
    (try
      (if found
        (let [[handler params] found]
          (send! res (handler req params)))
        (send! res (not-found)))
      (catch :default error
        (.error js/console error)
        (send! res (server-error))))))

(defn query
  "One query-string parameter from the request, or nil."
  [req key]
  (let [url (js/URL. (str "http://localhost" (.-url req)))]
    (.get (.-searchParams url) key)))

(defn create-server [routes]
  (http/createServer (fn [req res] (handle routes req res))))

(defn stop!
  "Closes the listener; resolves once it is closed."
  [server]
  (js/Promise.
   (fn [resolve]
     (if (.-listening server)
       (.close server (fn [_] (resolve nil)))
       (resolve nil)))))
