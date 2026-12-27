(ns quicksilver.ui.tokens
  "Pure color and typography tokens adapted from the 1218deprecate v0.1 theme.
  Values are deliberately small and local: no CSS generation runtime or registry.")

(def ^:private theme-colors
  {:light {:surface "#F3F6FA"
           :surface-raised "#FFFFFF"
           :text "#1B293B"
           :text-muted "#495D73"
           :border "#8B9BAD"
           :accent "#246185"
           :selection "#DCEAF5"
           :hover "#E7EFF7"
           :focus "#246185"
           :on-accent "#FFFFFF"
           :danger "#A62F3A"
           :success "#236B45"}
   :dark {:surface "#151C29"
          :surface-raised "#202B3B"
          :text "#EDF3FA"
          :text-muted "#AAB9CC"
          :border "#47576C"
          :accent "#8CC7F5"
          :selection "#2E4B63"
          :hover "#25384D"
          :focus "#8CC7F5"
          :on-accent "#10202E"
          :danger "#F08A93"
          :success "#8FD9A8"}})

(defn color-values
  "Return the named color role map for the selected theme."
  [mode]
  (or (get theme-colors mode) (throw (ex-info "Unknown theme mode" {:theme mode}))))

(defn- parse-hex [hex]
  (when (and (string? hex) (re-matches #"(?i)#[0-9a-f]{6}" hex))
    (let [digits (subs hex 1)
          parse #?(:clj #(Integer/parseInt % 16) :cljs js/parseInt)]
      (mapv #(parse (subs digits % (+ % 2))) [0 2 4]))))

(defn- linear [channel]
  (let [value (/ channel 255.0)]
    (if (<= value 0.04045)
      (/ value 12.92)
      (#?(:clj java.lang.Math/pow :cljs js/Math.pow)
       (/ (+ value 0.055) 1.055) 2.4))))

(defn relative-luminance [hex]
  (let [[r g b] (mapv linear (parse-hex hex))]
    (+ (* 0.2126 r) (* 0.7152 g) (* 0.0722 b))))

(defn contrast-ratio [left right]
  (let [a (relative-luminance left)
        b (relative-luminance right)
        [high low] (sort > [a b])]
    (/ (+ high 0.05) (+ low 0.05))))

(defn contrast-results
  "Measure the semantic pairs used by the UI. Decorative borders are excluded;
  controls use :text-muted as their 3:1 boundary role."
  [mode]
  (let [colors (color-values mode)
        pair (fn [label fg bg minimum]
               {:pair label
                :foreground fg
                :background bg
                :ratio (contrast-ratio (get colors fg) (get colors bg))
                :minimum minimum})
        results [(pair :text-on-surface :text :surface 4.5)
                 (pair :text-on-raised :text :surface-raised 4.5)
                 (pair :muted-on-surface :text-muted :surface 4.5)
                 (pair :muted-on-raised :text-muted :surface-raised 4.5)
                 (pair :accent-on-surface :accent :surface 3.0)
                 (pair :focus-on-surface :focus :surface 3.0)
                 (pair :control-border-on-surface :text-muted :surface 3.0)
                 (pair :on-accent :on-accent :accent 4.5)]]
    {:mode mode
     :results results
     :pass? (every? (fn [{:keys [ratio minimum]}] (>= ratio minimum)) results)}))
