(ns qs.ui.design.resources
  "Owns the checked-in design inputs shared by the workbench and the lab."
  (:require [cljs.reader :as edn]
            [clojure.string :as str]
            [shadow.resource :as resource]))

(defn read-v01
  "The source uses :space/1–3, which the pinned CLJS reader rejects. Translate
   only those v0.1 tokens, not strings/comments, to constructed keywords."
  [text]
  (edn/read-string
   {:readers {'qs/v01-space (fn [step]
                             (when-not (contains? #{"1" "2" "3"} step)
                               (throw (ex-info "Invalid v0.1 spacing step" {:step step})))
                             (keyword "space" step))}}
   (str/replace text #"\"(?:[^\"\\]|\\[\s\S])*\"|;[^\r\n]*|(?<![^\s,\[\]{}()]):space/[123](?=$|[\s,\[\]{}()])"
                (fn [token]
                  (if (contains? #{":space/1" ":space/2" ":space/3"} token)
                    (str "#qs/v01-space " (pr-str (subs token 7)))
                    token)))))

(def tokens (read-v01 (resource/inline "qs/ui/design/v0.1/tokens.edn")))
(def recipes (read-v01 (resource/inline "qs/ui/design/v0.1/recipes.edn")))
(def theme (edn/read-string (resource/inline "qs/ui/design/themes/qs-provisional.edn")))
