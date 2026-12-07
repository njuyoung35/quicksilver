(ns qs.ui.design.value
  "The small typed value vocabulary shared by the QS token and CSS compilers."
  (:require [clojure.string :as str]))

(defn fail! [code message details]
  (throw (ex-info message (assoc details :code code))))

(defn map! [x details]
  (when-not (map? x)
    (fail! :design/invalid-data "Expected a map" (assoc details :value x)))
  x)

(defn known-keys! [m allowed details]
  (let [unknown (into [] (remove allowed) (sort-by str (keys (map! m details))))]
    (when (seq unknown)
      (fail! :design/unsupported-fields "Unsupported design data fields"
             (assoc details :fields unknown))))
  m)

(defn schema! [doc allowed kind]
  (known-keys! doc (conj allowed :schema/version) {:document kind})
  (when-not (= 1 (get doc :schema/version 1))
    (fail! :design/unsupported-version "Unsupported design schema version"
           {:document kind :version (:schema/version doc)})))

(defn segment? [s]
  (and (string? s) (boolean (re-matches #"[a-z0-9]+(?:-[a-z0-9]+)*" s))))

(defn qualified-id? [id]
  (and (keyword? id) (segment? (namespace id)) (segment? (name id))))

(defn slot-id? [id]
  (and (keyword? id) (nil? (namespace id)) (segment? (name id))))

(defn finite-number? [n]
  (and (number? n)
       #?(:clj (Double/isFinite (double n))
          :cljs (js/Number.isFinite n))))

(defn- number-value [n]
  ;; CLJS uses a double for all numbers. Keep integral values as EDN integers
  ;; on the JVM where they are exactly representable in both runtimes.
  (let [n (double n)]
    (if (and (<= -9007199254740991 n 9007199254740991) (== n (long n)))
      (long n)
      n)))

(def ^:private dimension-units #{:px :rem :em :ch :vw :vh :vmin :vmax :%})
(def ^:private generic-fonts
  #{"system-ui" "ui-serif" "ui-sans-serif" "ui-monospace" "ui-rounded"
    "serif" "sans-serif" "monospace" "cursive" "fantasy" "math" "emoji" "fangsong"})

(def typography-fields
  [[:font-family :font-family] [:font-size :dimension]
   [:font-weight :number] [:line-height :number]])

(def types #{:color :dimension :font-family :number :typography})

(defn typography-shape! [raw details]
  (when-not (and (map? raw) (= (set (map first typography-fields)) (set (keys raw))))
    (fail! :design/type-mismatch "Expected all four typography fields"
           (assoc details :expected :typography :value raw))))

(defn normalize
  "Normalize an opaque sRGB hex color, typed length, font stack, finite number,
  or literal typography record. No raw CSS values or executable data."
  [type raw details]
  (let [mismatch #(fail! :design/type-mismatch "Invalid design value for its declared type"
                         (assoc details :expected type :value raw))]
    (case type
      :color
      (if (and (string? raw) (re-matches #"^#(?:[0-9a-fA-F]{6}|[0-9a-fA-F]{3})$" raw))
        (let [hex (str/lower-case raw)]
          (if (= 4 (count hex))
            (apply str "#" (mapcat #(repeat 2 %) (subs hex 1)))
            hex))
        (mismatch))

      :dimension
      (if (and (map? raw) (= #{:value :unit} (set (keys raw)))
               (finite-number? (:value raw)) (dimension-units (:unit raw)))
        (update raw :value number-value)
        (mismatch))

      :font-family
      (let [families (if (string? raw) [raw] raw)]
        (if (and (vector? families) (seq families)
                 (every? #(and (string? %)
                               (re-matches #"[A-Za-z][A-Za-z0-9]*(?:[ -][A-Za-z0-9]+)*" %))
                         families))
          families
          (mismatch)))

      :number
      (if (finite-number? raw) (number-value raw) (mismatch))

      :typography
      (do (typography-shape! raw details)
          (into {} (map (fn [[field field-type]]
                          [field (normalize field-type (get raw field) (assoc details :field field))]))
                typography-fields))

      (fail! :design/unsupported-type "Unsupported design type" (assoc details :type type)))))

(defn css-number [n details]
  ;; A bounded formatter has the same output on JVM and JS, including integers,
  ;; negative zero, and small floating-point artifacts from token derivation.
  (when-not (and (finite-number? n) (<= -1000000000 n 1000000000))
    (fail! :design/css-number-range "CSS token numbers must be within ±1,000,000,000"
           (assoc details :value n)))
  (let [scale 1000000
        n (double n)
        ticks #?(:clj (Math/round (* scale (Math/abs n)))
                 :cljs (js/Math.round (* scale (js/Math.abs n))))
        decimals (rem ticks scale)]
    (str (when (and (neg? n) (pos? ticks)) "-")
         (quot ticks scale)
         (when (pos? decimals)
           (str "." (str/replace (subs (str (+ scale decimals)) 1) #"0+$" ""))))))

(defn css-value
  "Serialize an already-normalized scalar design value. Typography is emitted
  as one variable per field by the stylesheet compiler."
  [type value details]
  (case type
    :color value
    :dimension (str (css-number (:value value) details) (name (:unit value)))
    :number (css-number value details)
    :font-family (str/join ", " (map #(if (generic-fonts %) % (str "\"" % "\"")) value))))
