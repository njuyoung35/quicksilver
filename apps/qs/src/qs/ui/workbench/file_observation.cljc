(ns qs.ui.workbench.file-observation
  "Pure state and display comparison for the Workbench file observation pilot."
  (:require [clojure.string :as str]
            [qs.ui.workbench.model :as model]))

(defn- locator [{:keys [space currentPath workbench]}]
  (when (and (true? (:file-observation workbench))
             (string? space) (seq space)
             (string? currentPath) (seq currentPath))
    {:space space :path currentPath}))

(defn context [state]
  (when-not (:loading state)
    (when-let [file (locator state)]
      (if (:mobile? state)
        (when (and (get-in state [:layout :right-drawer])
                   (contains? (model/right-drawer-containers state) "rhs"))
          (assoc file :view :drawer))
        (when (get-in state [:layout :right?])
          (assoc file :view :sidebar))))))

(defn keep-current [state]
  (if-let [session (:file-inspector state)]
    (cond
      ;; Clear on the context transition, not just on response, so returning
      ;; to the same locator cannot revive a previous visit's request.
      (not= (:locator session) (locator state)) (dissoc state :file-inspector)
      (and (:pending session) (not= (get-in session [:pending :context]) (context state)))
      (update state :file-inspector dissoc :pending)
      :else state)
    state))

(defn digest [observation]
  (get-in observation [:representation :blob :sha256]))

(defn valid-response? [file observation]
  (let [sha (digest observation)
        observed-at (:observed-at observation)
        format (get-in observation [:representation :format])
        preview (:preview-text observation)]
    (and (= 1 (:observation/version observation))
         (= file (:locator observation))
         (= :file (:authority observation))
         (= :single-file (:coverage observation))
         (string? observed-at) (seq observed-at)
         (string? format) (seq format)
         (nat-int? (get-in observation [:representation :blob :bytes]))
         (string? sha) (re-matches #"sha256:[0-9a-f]{64}" sha)
         (case (:preview-status observation)
           :available (and (= "text/markdown" format) (string? preview) (<= (count preview) 32768))
           (:too-large :invalid-text :unsupported-format) true
           false))))

(defn- markdown-lines [text]
  ;; This is a line-content view. Digest comparison separately sees any BOM,
  ;; separator style, and final line terminator in the exact file bytes.
  (let [text (str/replace-first text #"^\uFEFF" "")
        lines (str/split text #"\r\n|\r|\n" -1)]
    (if (= "" (peek lines)) (pop lines) lines)))

(defn- matching-edge [a b prefix? limit]
  (let [na (count a)
        nb (count b)]
    (loop [n 0]
      (if (and (< n limit)
               (= (nth a (if prefix? n (- na n 1)))
                  (nth b (if prefix? n (- nb n 1)))))
        (recur (inc n))
        n))))

(def ^:private max-lines 6)
(def ^:private max-line-length 200)

(defn- span-side [lines start end]
  (let [shown (subvec lines start (min end (+ start max-lines)))
        long? #(> (count %) max-line-length)]
    {:line-start (inc start)
     :line-count (- end start)
     :lines (mapv #(if (long? %) (str (subs % 0 max-line-length) "…") %) shown)
     :omitted? (< (count shown) (- end start))
     :shortened? (boolean (some long? shown))}))

(defn compare-observations [baseline latest]
  (cond
    (= (digest baseline) (digest latest)) {:result :same-bytes}
    (not= :available (:preview-status baseline) (:preview-status latest)) {:result :digest-only}
    :else
    (let [a (markdown-lines (:preview-text baseline))
          b (markdown-lines (:preview-text latest))]
      (if (= a b)
        {:result :same-line-content}
        (let [limit (min (count a) (count b))
              prefix (matching-edge a b true limit)
              suffix (matching-edge a b false (- limit prefix))]
          {:result :changed-span
           :before (span-side a prefix (- (count a) suffix))
           :after (span-side b prefix (- (count b) suffix))})))))
