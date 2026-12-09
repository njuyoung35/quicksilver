(ns qs.static
  "Read-only file serving for the built workbench client."
  (:require [clojure.string :as str]
            ["node:fs" :as fs]
            ["node:path" :as path]))

(def mime
  {".html" "text/html; charset=utf-8"
   ".js" "text/javascript; charset=utf-8"
   ".mjs" "text/javascript; charset=utf-8"
   ".css" "text/css; charset=utf-8"
   ".json" "application/json; charset=utf-8"
   ".webmanifest" "application/manifest+json; charset=utf-8"
   ".map" "application/json; charset=utf-8"
   ".svg" "image/svg+xml"
   ".png" "image/png"
   ".jpg" "image/jpeg"
   ".jpeg" "image/jpeg"
   ".webp" "image/webp"
   ".ico" "image/x-icon"
   ".woff2" "font/woff2"
   ".txt" "text/plain; charset=utf-8"})

(defn- mime-of [file]
  (or (get mime (path/extname file)) "application/octet-stream"))

(defn serve
  "Serves `rel` from `dir`; nil when missing, unreadable, or outside `dir`."
  [dir rel]
  (when (and dir rel)
    (let [root (path/resolve dir)
          target (path/resolve root rel)
          prefix (str root path/sep)]
      (when (and (str/starts-with? target prefix)
                 (fs/existsSync target)
                 (.isFile (fs/statSync target)))
        (let [body (fs/readFileSync target)]
          {:status 200
           :headers {"content-type" (mime-of target)
                     "content-length" (str (.-length body))
                     "cache-control" "no-cache"}
           :body body})))))
