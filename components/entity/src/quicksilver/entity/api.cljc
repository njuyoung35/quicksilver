(ns quicksilver.entity.api
  (:require [malli.core :as m]
            [quicksilver.entity.mention :as mention]
            [quicksilver.entity.normalize :as normalize]
            [quicksilver.entity.resolve :as resolve]
            [quicksilver.entity.schema :as schema]
            [quicksilver.proto.api :as proto]))

(def anchor-id schema/anchor-id)
(def anchor-status schema/anchor-status)
(def anchor schema/anchor)
(def anchor-input schema/anchor-input)
(def desig-scheme schema/desig-scheme)
(def desig schema/desig)
(def desig-input schema/desig-input)
(def resolve-result schema/resolve-result)

;; Raw input and injected time must report validation failures in the envelope.
(m/=> normalize-anchor [:=> [:cat :any :any] schema/anchor-normalization])
(defn normalize-anchor
  "Validate a creation payload and initialize an active anchor at the supplied instant."
  [input now]
  (if-let [validation (schema/anchor-input-errors input)]
    (proto/err :qs/invalid-input "Invalid anchor input" {:validation validation})
    (normalize/anchor input now)))

;; Raw input and injected time must report validation failures in the envelope.
(m/=> normalize-desig [:=> [:cat :any :any] schema/desig-normalization])
(defn normalize-desig
  "Validate a designation creation payload, keeping its original value alongside its norm."
  [input now]
  (if-let [validation (schema/desig-input-errors input)]
    (proto/err :qs/invalid-input "Invalid designation input" {:validation validation})
    (normalize/desig input now)))

(m/=> normalize-sign [:=> [:cat schema/desig-scheme :string] [:maybe schema/canonical-sign]])
(defn normalize-sign
  "Return the canonical text for a designation scheme, or nil if invalid."
  [scheme value]
  (normalize/normalize-sign scheme value))

(m/=> unique-key [:=> [:cat schema/unique-key-input] [:maybe schema/canonical-sign]])
(defn unique-key
  "Return the derived uniqueness key, if this designation is subject to one."
  [designation]
  (normalize/unique-key designation))

(m/=> infer-sign [:=> [:cat schema/sign] schema/sign-candidates])
(defn infer-sign
  "Return lookup candidates in precedence order, with canonical lookup values."
  [sign]
  (resolve/infer-sign sign))

(m/=> select-desig [:=> [:cat schema/desig-candidates] schema/desig-selection])
(defn select-desig
  "Select among matches for one scheme and norm, preferring the active tier."
  [candidates]
  (resolve/select-desig candidates))

(m/=> follow-merge-chain [:=> [:cat schema/anchor-lookup :uuid] schema/merge-chain-result])
(defn follow-merge-chain
  "Find the canonical anchor using an ID lookup, keeping both ends of the redirect chain."
  [get-anchor id]
  (resolve/follow-merge-chain get-anchor id))

(m/=> resolve-sign [:=> [:cat schema/anchor-lookup schema/desig-lookup schema/sign] schema/resolve-outcome])
(defn resolve-sign
  "Resolve using injected ID and (scheme, norm) lookups. Only corrupt references return an error envelope."
  [get-anchor find-desigs sign]
  (resolve/resolve-sign get-anchor find-desigs sign))

(m/=> extract-mentions [:=> [:cat :string] [:set schema/canonical-sign]])
(defn extract-mentions
  "Extract canonical @handle and original-uppercase :code mentions from body text."
  [body]
  (mention/extract-mentions body))
