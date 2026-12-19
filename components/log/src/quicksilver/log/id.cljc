(ns quicksilver.log.id
  "Synchronous RFC 9562 identifiers for log records."
  #?(:clj (:import [java.nio ByteBuffer]
                   [java.nio.charset StandardCharsets]
                   [java.security MessageDigest SecureRandom]
                   [java.util UUID])
     :cljs (:require [clojure.string :as str])))

#?(:clj (def ^:private secure-rng (SecureRandom.)))
#?(:cljs (def ^:private hex-digits "0123456789abcdef"))

(defn- read-octet [octets index]
  #?(:clj (bit-and (aget ^bytes octets index) 0xff)
     :cljs (aget octets index)))

(defn- write-octet! [octets index value]
  #?(:clj (aset-byte ^bytes octets index (unchecked-byte value))
     :cljs (aset octets index value)))

(defn- uuid->octets [value]
  #?(:clj (let [buffer (ByteBuffer/allocate 16)]
            (.putLong buffer (.getMostSignificantBits ^UUID value))
            (.putLong buffer (.getLeastSignificantBits ^UUID value))
            (.array buffer))
     :cljs (let [hex (str/replace (str value) "-" "")
                 octets (js/Uint8Array. 16)]
             (dotimes [index 16]
               (let [offset (* 2 index)]
                 (aset octets index (js/parseInt (subs hex offset (+ offset 2)) 16))))
             octets)))

(defn- versioned-uuid [octets version]
  (write-octet! octets 6 (bit-or (bit-shift-left version 4)
                                 (bit-and 0x0f (read-octet octets 6))))
  (write-octet! octets 8 (bit-or 0x80 (bit-and 0x3f (read-octet octets 8))))
  ;; Use only the first 16 bytes, including when the input is a 20-byte digest.
  #?(:clj (let [buffer (ByteBuffer/wrap ^bytes octets)]
            (UUID. (.getLong buffer) (.getLong buffer)))
     :cljs (uuid (apply str
                        (for [index (range 16)
                              :let [octet (aget octets index)]]
                          (str (when (#{4 6 8 10} index) "-")
                               (.charAt hex-digits (bit-shift-right octet 4))
                               (.charAt hex-digits (bit-and octet 0x0f))))))))

(defn uuid-v7
  "Generate a UUIDv7 using the current or supplied Unix timestamp in milliseconds.
  Random bits do not impose an order within the same millisecond."
  ([] (uuid-v7 #?(:clj (System/currentTimeMillis) :cljs (js/Date.now))))
  ([timestamp-ms]
   (when-not (and (integer? timestamp-ms) (<= 0 timestamp-ms 0xffffffffffff))
     (throw (ex-info "UUIDv7 timestamp must be an unsigned 48-bit integer"
                     {:timestamp-ms timestamp-ms})))
   (let [octets #?(:clj (byte-array 16) :cljs (js/Uint8Array. 16))]
     #?(:clj (.nextBytes ^SecureRandom secure-rng octets)
        :cljs (js/globalThis.crypto.getRandomValues octets))
     ;; Write the 48-bit timestamp big-endian without JS's 32-bit bitwise coercion.
     (loop [index 5, remaining timestamp-ms]
       (when (>= index 0)
         (write-octet! octets index (rem remaining 256))
         (recur (dec index) (quot remaining 256))))
     (versioned-uuid octets 7))))

(defn- utf16-unit [text index]
  #?(:clj (int (.charAt ^String text index))
     :cljs (.charCodeAt text index)))

(defn- utf8-octets [text]
  ;; Java and TextEncoder replace unpaired surrogates differently. Reject them
  ;; rather than generating different identifiers or conflating distinct names.
  (let [length (count text)]
    (loop [index 0]
      (when (< index length)
        (let [unit (utf16-unit text index)]
          (cond
            (not (<= 0xd800 unit 0xdfff)) (recur (inc index))
            (and (<= unit 0xdbff)
                 (< (inc index) length)
                 (<= 0xdc00 (utf16-unit text (inc index)) 0xdfff)) (recur (+ index 2))
            :else (throw (ex-info "UUIDv5 name contains an unpaired surrogate"
                                  {:index index})))))))
  #?(:clj (.getBytes ^String text StandardCharsets/UTF_8)
     :cljs (.encode (js/TextEncoder.) text)))

#?(:cljs
   (defn- rotate-left-32 [word shift]
     (bit-or (bit-shift-left word shift)
             (unsigned-bit-shift-right word (- 32 shift)))))

#?(:cljs
   (defn- sha1-compress! [state words view offset]
     ;; SHA-1 words are big-endian. DataView defaults to big-endian order.
     (dotimes [index 16]
       (aset words index (.getInt32 view (+ offset (* 4 index)))))
     (doseq [index (range 16 80)]
       (let [word (bit-xor (bit-xor (aget words (- index 3)) (aget words (- index 8)))
                           (bit-xor (aget words (- index 14)) (aget words (- index 16))))]
         (aset words index (rotate-left-32 word 1))))
     (loop [round 0
            a (aget state 0), b (aget state 1), c (aget state 2)
            d (aget state 3), e (aget state 4)]
       (if (< round 80)
         (let [[mix constant] (cond
                                (< round 20) [(bit-or (bit-and b c) (bit-and (bit-not b) d)) 0x5a827999]
                                (< round 40) [(bit-xor b (bit-xor c d)) 0x6ed9eba1]
                                (< round 60) [(bit-or (bit-and b c) (bit-and (bit-or b c) d)) 0x8f1bbcdc]
                                :else [(bit-xor b (bit-xor c d)) 0xca62c1d6])
               ;; All round additions wrap modulo 2^32.
               new-a (bit-or (+ (rotate-left-32 a 5) mix e constant (aget words round)) 0)]
           (recur (inc round) new-a a (rotate-left-32 b 30) c d))
         (do
           (aset state 0 (+ (aget state 0) a))
           (aset state 1 (+ (aget state 1) b))
           (aset state 2 (+ (aget state 2) c))
           (aset state 3 (+ (aget state 3) d))
           (aset state 4 (+ (aget state 4) e)))))))

(defn- sha1 [namespace-octets name-octets]
  #?(:clj (let [digest (MessageDigest/getInstance "SHA-1")]
            (.update digest ^bytes namespace-octets)
            (.digest digest ^bytes name-octets))
     :cljs (let [namespace-length (.-length namespace-octets)
                 message-length (+ namespace-length (.-length name-octets))
                 bit-length (* 8 message-length)
                 padded-length (* 64 (quot (+ message-length 9 63) 64))
                 padded (js/Uint8Array. padded-length)
                 view (js/DataView. (.-buffer padded))
                 words (js/Int32Array. 80)
                 state (js/Int32Array. #js [0x67452301 0xefcdab89 0x98badcfe 0x10325476 0xc3d2e1f0])]
             ;; SHA-1 appends a one bit, zero padding, and the 64-bit bit length.
             (.set padded namespace-octets)
             (.set padded name-octets namespace-length)
             (aset padded message-length 0x80)
             (.setUint32 view (- padded-length 8) (quot bit-length 0x100000000))
             (.setUint32 view (- padded-length 4) bit-length)
             (doseq [offset (range 0 padded-length 64)]
               (sha1-compress! state words view offset))
             (let [digest (js/Uint8Array. 20)
                   digest-view (js/DataView. (.-buffer digest))]
               (dotimes [index 5]
                 (.setInt32 digest-view (* 4 index) (aget state index)))
               digest))))

(defn uuid-v5
  "Generate a deterministic UUIDv5 from a namespace UUID and a UTF-8 name."
  [namespace-uuid text]
  (when-not (and (uuid? namespace-uuid) (string? text))
    (throw (ex-info "UUIDv5 requires a namespace UUID and a name string" {})))
  (versioned-uuid (sha1 (uuid->octets namespace-uuid) (utf8-octets text)) 5))

(def migration-namespace-uuid
  "Stable UUIDv5 namespace for Quicksilver migration records. Do not change it."
  #uuid "d7d802c6-08a9-4dac-ba4f-07f961bd5c88")

(defn- frame [text]
  ;; Java and JS strings both count UTF-16 code units. Length prefixes make
  ;; embedded separators and even empty fields unambiguous.
  (str (count text) ":" text))

(defn migration-id
  "Generate the stable UUIDv5 for a migration source and its string record key."
  [source source-key]
  (when-not (string? source-key)
    (throw (ex-info "Migration source key must be a string" {})))
  (let [encoded-source (cond
                         (string? source) (str "s" (frame source))
                         (keyword? source) (if-some [qualifier (namespace source)]
                                             (str "q" (frame qualifier) (frame (name source)))
                                             (str "k" (frame (name source))))
                         :else (throw (ex-info "Migration source must be a string or keyword" {})))]
    (uuid-v5 migration-namespace-uuid (str encoded-source (frame source-key)))))
