(ns qs.host.file-observation
  "Opt-in v1 observation of one file-authoritative representation. No writes or retained history."
  (:require [clojure.string :as str]
            [promesa.core :as p]
            [qs.auth :as auth]
            [qs.http :as http]
            [qs.spaces :as spaces]
            ["node:crypto" :as crypto]
            ["node:fs" :refer [constants]]
            ["node:fs/promises" :as fs]
            ["node:path" :as path]))

(def ^:private max-bytes (* 2 1024 1024))
(def ^:private max-preview-bytes (* 32 1024))
(def ^:private formats
  {".md" "text/markdown" ".markdown" "text/markdown"
   ".pdf" "application/pdf" ".bin" "application/octet-stream"})

(defn- reject! [status code message]
  (throw (ex-info message {:status status :code code})))

(defn- path-segments [locator]
  (let [segments (when (and (string? locator) (<= 1 (count locator) 1024))
                   (str/split locator #"/" -1))]
    (when-not (and (seq segments) (<= (count segments) 64)
                   (every? #(and (not (str/blank? %))
                                 (<= (js/Buffer.byteLength %) 255)
                                 (not (str/starts-with? % "."))
                                 (not (re-find #"[\\:*?<>|\"\x00-\x1f\x7f-\x9f]|[ .]$" %))
                                 (not (re-matches #"(?i)(?:con|prn|aux|nul|clock\$|conin\$|conout\$|com[1-9¹²³]|lpt[1-9¹²³])"
                                                  (str/trimr (first (str/split % #"\." 2))))))
                           segments))
      (reject! 400 :invalid-request "A visible relative file path is required"))
    segments))

(defn- changed! []
  (reject! 409 :file-changing "File changed while it was being observed; check again"))

(defn- usable-file! [stat]
  (when-not (and (.isFile stat) (= "1" (str (.-nlink stat))))
    (reject! 415 :unsupported-file "Only regular files without hard-link aliases are supported"))
  (when (> (js/Number (.-size stat)) max-bytes)
    (reject! 413 :limit-exceeded "File observation is limited to 2 MiB")))

(defn- stamp [stat]
  (mapv str [(.-dev stat) (.-ino stat) (.-size stat) (.-mtimeNs stat) (.-ctimeNs stat) (.-nlink stat)]))

(defn- read-bounded [handle size]
  ;; An extra byte detects growth. Metadata and the response hash are derived
  ;; from the same exact sequence, not reconstructed from a frontmatter parse.
  (let [buffer (js/Buffer.allocUnsafe (inc size))]
    (letfn [(pull [offset]
              (p/let [result (.read handle buffer offset (- (.-length buffer) offset) offset)
                      n (.-bytesRead result)]
                (cond
                  (zero? n) (if (= offset size) (.subarray buffer 0 size) (changed!))
                  (> (+ offset n) size) (changed!)
                  :else (pull (+ offset n)))))]
      (pull 0))))

(defn- after-first-stat [operation]
  (.catch operation (fn [error]
                       (if (contains? #{"ENOENT" "ENOTDIR"} (.-code error)) (changed!) (throw error)))))

(defn- require-canonical! [file actual]
  (when-not (= file actual)
    (reject! 415 :unsupported-file "Symbolic links are not supported by file observation")))

(defn- observe-bytes [root segments]
  (p/let [base (fs/realpath root)
          file (apply path/join base segments)
          initial-path (fs/realpath file)
          _ (require-canonical! file initial-path)
          initial (fs/lstat file #js {:bigint true})
          _ (usable-file! initial)
          handle (after-first-stat
                  (fs/open file (bit-or (.-O_RDONLY constants)
                                        (or (.-O_NOFOLLOW constants) 0)
                                        (or (.-O_NONBLOCK constants) 0))))]
    (-> (p/let [opened (.stat handle #js {:bigint true})
                _ (when-not (and (.isFile opened) (= (stamp initial) (stamp opened))) (changed!))
                bytes (read-bounded handle (js/Number (.-size opened)))
                closed-over (.stat handle #js {:bigint true})
                current (after-first-stat (fs/lstat file #js {:bigint true}))
                current-path (after-first-stat (fs/realpath file))]
          (require-canonical! file current-path)
          (when-not (and (.isFile current)
                         (= (stamp initial) (stamp closed-over) (stamp current)))
            (changed!))
          bytes)
        (.finally (fn [] (.close handle))))))

(defn- add-preview [observation bytes format]
  (cond
    (not= format "text/markdown") (assoc observation :preview-status :unsupported-format)
    (> (.-length bytes) max-preview-bytes) (assoc observation :preview-status :too-large)
    :else
    (try
      (let [text (.decode (js/TextDecoder. "utf-8" #js {:fatal true :ignoreBOM true}) bytes)]
        (if (str/includes? text "\u0000")
          (assoc observation :preview-status :invalid-text)
          (assoc observation :preview-status :available :preview-text text)))
      (catch :default _ (assoc observation :preview-status :invalid-text)))))

(defn- read-observation [cfg space locator include]
  (let [segments (path-segments locator)
        format (get formats (str/lower-case (path/extname (peek segments))))
        root (spaces/space-root cfg space)]
    (when-not format (reject! 415 :unsupported-file "Only Markdown, PDF and .bin files are supported"))
    (when-not root (reject! 404 :not-found "File observation is not available"))
    (p/let [bytes (observe-bytes root segments)
            digest (str "sha256:" (-> (crypto/createHash "sha256") (.update bytes) (.digest "hex")))
            observation {:observation/version 1
                         :observation-id (crypto/randomUUID)
                         :observed-at (.toISOString (js/Date.))
                         :authority :file
                         :coverage :single-file
                         :artifact-ref nil
                         :revision nil
                         :locator {:space space :path locator}
                         :representation {:role :original :format format :format-basis :extension
                                          :blob {:sha256 digest :bytes (.-length bytes)}}}]
      (case include
        "preview" (add-preview observation bytes format)
        "bytes" (assoc observation :content-base64 (.toString bytes "base64"))
        observation))))

(defn- wire-error [status code message]
  ;; Keep fully qualified keys readable by the existing CLI EDN decoder,
  ;; without changing serialization of any other v1 route.
  (binding [*print-namespace-maps* false]
    (http/edn-error status code message nil)))

(defn- error-response [wrapped]
  ;; nbb may wrap exceptions crossing an asynchronously evaluated form.
  (let [error (loop [current wrapped depth 0]
                (if (and (< depth 8) (= :sci/error (:type (ex-data current))) (ex-cause current))
                  (recur (ex-cause current) (inc depth))
                  current))
        {:keys [status code]} (ex-data error)]
    (cond
      status (wire-error status code (ex-message error))
      (contains? #{"ENOENT" "ENOTDIR"} (.-code error))
      (wire-error 404 :not-found "File not found at the requested location")
      (= "ELOOP" (.-code error))
      (wire-error 415 :unsupported-file "Symbolic links are not supported by file observation")
      :else (wire-error 503 :file-unavailable "File could not be observed"))))

(defn- no-store [response]
  (assoc-in response [:headers "cache-control"] "no-store"))

(defn routes [cfg]
  (when (seq (:file-observation-spaces cfg))
    [["GET" "/v1/spaces/:space/file-observation"
      (fn [req {:keys [space]}]
        (let [check (binding [*print-namespace-maps* false] (auth/authorize cfg req :space/read))
              include (http/query req "include")]
          (cond
            (not (:ok check)) (no-store (:response check))
            (not (contains? (:file-observation-spaces cfg) space))
            (no-store (wire-error 404 :not-found "File observation is not available"))
            (not (contains? #{nil "preview" "bytes"} include))
            (no-store (wire-error 400 :invalid-request "Unsupported file observation include"))
            :else (-> (p/let [observed (read-observation cfg space (http/query req "path") include)]
                        (http/edn observed))
                      (.catch error-response)
                      (.then no-store)))))]]))
