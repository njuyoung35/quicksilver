(ns quicksilver.entity.api-test
  (:require [clojure.string :as str]
            #?(:clj [clojure.test :refer [deftest is testing use-fixtures]]
               :cljs [cljs.test :refer-macros [deftest is testing]])
            #?(:clj [clojure.test.check.clojure-test :refer [defspec]]
               :cljs [clojure.test.check.clojure-test :refer-macros [defspec]])
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [malli.core :as m]
            #?(:clj [malli.instrument :as mi])
            [quicksilver.entity.api :as entity]
            [quicksilver.proto.api :as proto]))

#?(:clj
   (use-fixtures :once
     (fn [run-tests]
       (let [options {:filters [(mi/-filter-ns 'quicksilver.entity.api)]}]
         (try
           (mi/instrument! options)
           (run-tests)
           (finally
             (mi/unstrument! options)))))))

(def ^:private now #inst "2026-12-24T00:00:00Z")
(def ^:private older #inst "2026-12-25T00:00:00Z")
(def ^:private newer #inst "2026-12-26T00:00:00Z")
(def ^:private valid-id? (m/validator entity/anchor-id))
(def ^:private valid-anchor? (m/validator entity/anchor))
(def ^:private valid-anchor-input? (m/validator entity/anchor-input))
(def ^:private valid-desig? (m/validator entity/desig))
(def ^:private valid-desig-input? (m/validator entity/desig-input))
(def ^:private valid-resolution? (m/validator entity/resolve-result))
(def ^:private error-envelope? (m/validator proto/error-envelope))

(defn- fixture-id [index]
  (let [text (str "00000000-0000-7000-8000-0000000000" (quot index 10) (rem index 10))]
    #?(:clj (parse-uuid text) :cljs (uuid text))))

(def ^:private a (fixture-id 1))
(def ^:private b (fixture-id 2))
(def ^:private c (fixture-id 3))

(defn- anchor [anchor-id]
  (:data (entity/normalize-anchor {:anchor/id anchor-id} now)))

(defn- desig [index target scheme value]
  (:data (entity/normalize-desig {:desig/id (fixture-id index) :desig/target target
                                  :desig/scheme scheme :desig/value value} now)))

(defn- error-code [result]
  (when (error-envelope? result) (get-in result [:error :code])))

(deftest anchor-creation-validates-domain-input-and-uuid-version
  (let [input {:anchor/id a :anchor/tags #{:story} :anchor/props {:kind :project}}
        {:keys [ok data]} (entity/normalize-anchor input now)
        epoch #inst "1970-01-01T00:00:00.001Z"
        generated (:data (entity/normalize-anchor {} epoch))]
    (is ok)
    (is (valid-anchor-input? input))
    (is (valid-anchor? data))
    (is (= input (select-keys data (keys input))))
    (is (= :active (:anchor/status data)))
    (is (= (inst-ms now) (inst-ms (:anchor/created-at data)) (inst-ms (:anchor/updated-at data))))
    (is (valid-id? (:anchor/id generated)))
    (is (= "00000000-0001" (subs (str (:anchor/id generated)) 0 13))))
  (testing "explicit IDs must be typed UUIDv7 with the RFC variant"
    (doseq [invalid [#uuid "00000000-0000-4000-8000-000000000001"
                     #uuid "00000000-0000-7000-c000-000000000001" (str a) nil]]
      (is (not (valid-id? invalid)))
      (is (= :qs/invalid-input (error-code (entity/normalize-anchor {:anchor/id invalid} now)))))
    (doseq [variant [#uuid "00000000-0000-7000-9000-000000000001"
                     #uuid "00000000-0000-7000-a000-000000000001"
                     #uuid "00000000-0000-7000-b000-000000000001"]]
      (is (valid-id? variant))))
  (doseq [invalid [nil [] {:anchor/status :archived} {:anchor/kind :project} {:desigs []}
                   {:anchor/tags [:story]} {:anchor/props {"kind" :project}}]]
    (is (= :qs/invalid-input (error-code (entity/normalize-anchor invalid now)))))
  (doseq [invalid-time [nil "2026-12-24" #inst "1969-12-31T23:59:59Z"]]
    (is (= :qs/invalid-input (error-code (entity/normalize-anchor {} invalid-time)))))
  #?(:clj
     (let [input-time (java.time.Instant/parse "2026-12-24T00:00:00.123456Z")
           result (:data (entity/normalize-anchor {:anchor/id a} input-time))]
       (is (instance? java.util.Date (:anchor/created-at result)))
       (is (instance? java.util.Date (:anchor/updated-at result)))
       (is (= #inst "2026-12-24T00:00:00.123Z" (:anchor/created-at result))))))

(deftest designation-creation-preserves-original-text-and-defaults
  (let [input {:desig/id b :desig/target a :desig/scheme :handle :desig/value "  @MiXeD.Org  "
               :desig/props {:source :manual}}
        {:keys [ok data]} (entity/normalize-desig input now)
        epoch #inst "1970-01-01T00:00:00.001Z"
        generated (:data (entity/normalize-desig (dissoc input :desig/id) epoch))]
    (is ok)
    (is (valid-desig-input? input))
    (is (valid-desig? data))
    (is (= input (select-keys data (keys input))))
    (is (= "mixed.org" (:desig/norm data)))
    (is (false? (:desig/primary? data)))
    (is (true? (get-in (entity/normalize-desig (assoc input :desig/primary? true) now) [:data :desig/primary?])))
    (is (= (inst-ms now) (inst-ms (:desig/valid-from data))))
    (is (valid-id? (:desig/id generated)))
    (is (= "00000000-0001" (subs (str (:desig/id generated)) 0 13)))
    (doseq [invalid [nil (dissoc input :desig/target) (dissoc input :desig/value)
                     (assoc input :desig/target "a") (assoc input :desig/primary? nil)
                     (assoc input :desig/scheme :other) (assoc input :desig/value "@@two")
                     (assoc input :desig/norm "mixed.org") (assoc input :desig/retired-at now)]]
      (is (= :qs/invalid-input (error-code (entity/normalize-desig invalid now)))))
    (is (= :qs/invalid-input (error-code (entity/normalize-desig input nil))))))

(deftest persisted-records-enforce-closed-and-cross-field-schemas
  (let [active (anchor a)
        merged (assoc active :anchor/status :merged :anchor/merged-into b)
        active-desig (desig 40 a :code "qs-1")
        retired (assoc active-desig :desig/retired-at older)]
    (is (valid-anchor? active))
    (is (valid-anchor? (assoc active :anchor/status :archived)))
    (is (valid-anchor? merged))
    (doseq [invalid [(assoc active :anchor/merged-into b) (dissoc merged :anchor/merged-into)
                     (assoc merged :anchor/merged-into a) (assoc merged :anchor/merged-into nil)
                     (assoc active :anchor/kind :project) (dissoc active :anchor/updated-at)]]
      (is (not (valid-anchor? invalid))))
    (is (valid-desig? active-desig))
    (is (valid-desig? (assoc active-desig :desig/primary? true)))
    (is (valid-desig? retired))
    (doseq [invalid [(assoc retired :desig/primary? true) (assoc active-desig :desig/retired-at nil)
                     (assoc active-desig :desig/norm "qs-1") (assoc active-desig :desig/value "aidlab")
                     (assoc active-desig :desig/unique-key "code:QS-1")
                     (dissoc active-desig :desig/valid-from)]]
      (is (not (valid-desig? invalid))))))

(deftest flexible-code-grammar
  (let [long-code (str "A1" (str/join (repeat 62 "X")))]
    (doseq [[text expected] [[" AL-0014 " "AL-0014"] ["qs-1" "QS-1"] ["ROBO-2027-A1" "ROBO-2027-A1"]
                             ["q42" "Q42"] ["P101" "P101"] ["AID_01" "AID_01"] ["qs-core" "QS-CORE"]
                             ["A1" "A1"] [long-code long-code]]]
      (is (= expected (entity/normalize-sign :code text))))
    (doseq [text ["A" "aidlab" "a b1" "  " "1A" "_A1" "A1-" "A--B" "A_-B" "A.1" (str long-code "X")
                  "A0000000-0000-7000-8000-000000000001" "00000000-0000-7000-8000-000000000001"]]
      (is (nil? (entity/normalize-sign :code text)) text))))

(deftest normalize-handle-uri-label-and-nick
  (is (= "a.b_c-42" (entity/normalize-sign :handle "\t@A.B_C-42 ")))
  (is (= (str/join (repeat 63 "a")) (entity/normalize-sign :handle (str/join (repeat 63 "A")))))
  (doseq [text ["@@second" "@ two" "-start" "has space" "@" (str/join (repeat 64 "a"))]]
    (is (nil? (entity/normalize-sign :handle text))))
  (is (= "https://Case%40User:Secret@mixed.example:00443/Path%2fX?Name=Value@Home#Top"
         (entity/normalize-sign :uri "  HtTpS://Case%40User:Secret@MiXeD.Example:00443/Path%2fX?Name=Value@Home#Top\n")))
  (is (= "ssh://User@[2001:db8::1]:0022/Path" (entity/normalize-sign :uri "SSH://User@[2001:DB8::1]:0022/Path")))
  (is (= "file:///My/Document" (entity/normalize-sign :uri "FILE:///My/Document")))
  (doseq [text ["http://" "http:Example.org" "mailto:Case@Example.org" "1http://Reference" "http://H/a b"]]
    (is (nil? (entity/normalize-sign :uri text))))
  (doseq [scheme [:label :nick]]
    (is (= "café au lait" (entity/normalize-sign scheme " \tCAFÉ\nAU\u00a0lait  ")))
    (is (nil? (entity/normalize-sign scheme " \t\u00a0\n")))))

(deftest unique-keys-by-scheme-and-retirement
  (doseq [[scheme text active-key retired-key]
          [[:code " qs-1 " "code:QS-1" "code:QS-1"]
           [:handle "@MIxEd" "handle:mixed" nil]
           [:uri "HTTPS://Example.org/Path" "uri:https://example.org/Path" nil]
           [:label "A Label" nil nil]
           [:nick "Nick" nil nil]]]
    (let [active (desig 40 a scheme text)
          retired (assoc active :desig/retired-at older)]
      (is (= active-key (entity/unique-key active)))
      (is (= retired-key (entity/unique-key retired))))))

(deftest infer-sign-distinguishes-explicit-forms-and-fallbacks
  (is (= [{:scheme :id :value a}] (entity/infer-sign a) (entity/infer-sign (str " " a " "))))
  (is (= [{:scheme :id :value #uuid "a0000000-0000-7000-8000-000000000001"}]
         (entity/infer-sign "A0000000-0000-7000-8000-000000000001")))
  (is (= [{:scheme :handle :value "qs-1"}] (entity/infer-sign " @QS-1 ")))
  (is (= [{:scheme :uri :value "https://example.org/MyPath"}] (entity/infer-sign "HTTPS://EXAMPLE.ORG/MyPath")))
  (is (= [] (entity/infer-sign "@@invalid") (entity/infer-sign "https://") (entity/infer-sign "\t ")))
  (doseq [[text code] [["QS-CORE" "QS-CORE"] ["aid_01" "AID_01"] ["p101" "P101"]]]
    (let [candidates (entity/infer-sign text)]
      (is (= [:code :handle :label :nick] (mapv :scheme candidates)))
      (is (= code (:value (first candidates))))))
  (is (= [:handle :code :label :nick] (mapv :scheme (entity/infer-sign "Q42A"))))
  (is (= [{:scheme :handle :value "aidlab"} {:scheme :label :value "aidlab"} {:scheme :nick :value "aidlab"}]
         (entity/infer-sign "AidLab")))
  (is (= [{:scheme :label :value "two words"} {:scheme :nick :value "two words"}]
         (entity/infer-sign " Two\t Words "))))

(deftest select-desig-prefers-active-and-detects-retired-ties
  (is (= {:status :not-found} (entity/select-desig []) (entity/select-desig nil)))
  (doseq [[scheme text] [[:handle "@alias"] [:uri "https://Example.org/Path"] [:code "R1"]]]
    (let [original (assoc (desig 40 a scheme text) :desig/retired-at older)
          recent (assoc (desig 41 b scheme text) :desig/retired-at newer)
          active (desig 42 c scheme text)]
      (is (= {:status :selected :desig active} (entity/select-desig [recent active original])))
      (is (= {:status :selected :desig recent} (entity/select-desig [recent original])
             (entity/select-desig [original recent])))
      (is (= {:status :ambiguous} (entity/select-desig [recent (assoc original :desig/retired-at newer)])))))
  (doseq [scheme [:label :nick]]
    (let [one (desig 40 a scheme "Name")
          two (desig 41 b scheme "Name")
          old-one (assoc one :desig/retired-at older)
          old-two (assoc two :desig/retired-at newer)]
      (is (= {:status :ambiguous} (entity/select-desig [(assoc one :desig/primary? true) two])))
      (is (= {:status :ambiguous} (entity/select-desig [old-one old-two])))
      (is (= {:status :selected :desig two} (entity/select-desig [old-one two]))))))

(defn- find-in [desigs]
  (fn [scheme norm]
    (filter #(and (= scheme (:desig/scheme %)) (= norm (:desig/norm %))) desigs)))

(defn- lookup [anchors]
  (fn [anchor-id] (get anchors anchor-id)))

(defn- merge-into [record target]
  (assoc record :anchor/status :merged :anchor/merged-into target))

(deftest resolved-and-redirected-signs
  (let [archived (assoc (anchor c) :anchor/status :archived)
        get-anchor (lookup {a (merge-into (anchor a) b) b (merge-into (anchor b) c) c archived})
        retired (assoc (desig 40 a :code "qs-1") :desig/retired-at newer)
        active-handle (desig 41 c :handle "QS-1")
        active-merged (desig 42 b :nick "Old Nick")
        retired-handle (assoc (desig 43 c :handle "Alias") :desig/retired-at older)
        find-desigs (find-in [retired active-handle active-merged retired-handle])]
    (is (= {:status :resolved :anchor archived :matched-desig nil :redirect-chain [c] :via :direct-id}
           (entity/resolve-sign get-anchor find-desigs c)))
    (is (= {:status :redirected :anchor archived :matched-desig nil :redirect-chain [a b c] :via :merged-anchor}
           (entity/resolve-sign get-anchor find-desigs (str a))))
    (is (= {:status :redirected :anchor archived :matched-desig retired :redirect-chain [a b c] :via :retired-desig}
           (entity/resolve-sign get-anchor find-desigs "Qs-1")))
    (is (= {:status :resolved :anchor archived :matched-desig active-handle :redirect-chain [c] :via :active}
           (entity/resolve-sign get-anchor find-desigs "@QS-1")
           (entity/resolve-sign get-anchor (find-in [active-handle]) "QS-1")))
    (is (= {:status :redirected :anchor archived :matched-desig active-merged :redirect-chain [b c] :via :merged-anchor}
           (entity/resolve-sign get-anchor find-desigs "Old Nick")))
    (is (= {:status :redirected :anchor archived :matched-desig retired-handle :redirect-chain [c] :via :retired-desig}
           (entity/resolve-sign get-anchor find-desigs "@Alias")))))

(deftest ambiguous-and-missing-lookup-results
  (let [get-anchor (lookup {a (anchor a) b (anchor b)})
        find-desigs (find-in [(desig 40 a :label "Same Name") (desig 41 b :label "Same Name")
                              (desig 42 b :nick "Same Name")])
        blank-result {:anchor nil :matched-desig nil :redirect-chain [] :via nil}]
    (is (= (assoc blank-result :status :ambiguous)
           (entity/resolve-sign get-anchor find-desigs "Same Name")))
    (doseq [sign [c "" "unknown" "@unknown" #uuid "00000000-0000-4000-8000-000000000001"]]
      (let [result (entity/resolve-sign get-anchor find-desigs sign)]
        (is (valid-resolution? result))
        (is (= (assoc blank-result :status :not-found) result))))))

(deftest merge-chains-return-endpoints-or-guarded-errors
  (let [terminal (anchor c)
        merged-a (merge-into (anchor a) b)
        merged-b (merge-into (anchor b) c)
        get-anchor (lookup {a merged-a b merged-b c terminal})]
    (is (= {:ok true :data {:anchor terminal :redirect-chain [a b c]}}
           (entity/follow-merge-chain get-anchor a)))
    (is (= {:ok true :data {:anchor terminal :redirect-chain [c]}}
           (entity/follow-merge-chain get-anchor c)))
    (is (= :qs/not-found (error-code (entity/follow-merge-chain get-anchor (fixture-id 4)))))
    (doseq [broken [{a merged-a b merged-b}
                    {a merged-a b (merge-into (anchor b) a)}
                    {a (merge-into (anchor a) a)}
                    {a (dissoc merged-a :anchor/merged-into)}]]
      (let [get-broken (lookup broken)]
        (is (= :qs/internal (error-code (entity/follow-merge-chain get-broken a))))
        (is (= :qs/internal (error-code (entity/resolve-sign get-broken (find-in []) a))))))
    (is (= :qs/internal (error-code (entity/resolve-sign (lookup {}) (find-in [(desig 40 a :handle "alias")]) "@alias")))))
  (let [path (mapv fixture-id (range 60 77))
        terminal (anchor (peek path))
        anchors (into {(:anchor/id terminal) terminal}
                      (map (fn [[from to]] [from (merge-into (anchor from) to)]))
                      (partition 2 1 path))
        additional (fixture-id 77)
        too-long (assoc anchors (peek path) (merge-into terminal additional) additional (anchor additional))]
    (is (= {:ok true :data {:anchor terminal :redirect-chain path}}
           (entity/follow-merge-chain (lookup anchors) (first path))))
    (is (= :qs/internal (error-code (entity/follow-merge-chain (lookup too-long) (first path)))))))

(def ^:private token-gen (gen/fmap str/join (gen/vector gen/char-alphanumeric 1 12)))

(defspec normalized-signs-are-idempotent-across-all-schemes 100
  (prop/for-all [part token-gen
                 other token-gen
                 whitespace (gen/elements [" " "\n\t" "\u00a0" "\u2003"])
                 separator (gen/elements ["-" "_"])]
                (every? (fn [[scheme text]]
                          (let [norm (entity/normalize-sign scheme text)]
                            (and (some? norm) (= norm (entity/normalize-sign scheme norm)))))
                        {:code (str whitespace "Q" part separator other whitespace)
                         :handle (str whitespace "@" part "." other whitespace)
                         :label (str whitespace part whitespace other whitespace)
                         :nick (str whitespace other whitespace part whitespace)
                         :uri (str whitespace "HTTPS://User@" part ".Example:00443/" other "?Q=" part whitespace)})))
