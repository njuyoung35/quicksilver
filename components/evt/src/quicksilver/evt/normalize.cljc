(ns quicksilver.evt.normalize
  (:require [quicksilver.evt.schema :as schema]
            [quicksilver.id.api :as id]
            [quicksilver.proto.api :as proto]))

(def dedupe-namespace-uuid
  "Stable UUIDv5 namespace for deterministic event deduplication. Do not change it."
  #uuid "3bbf0279-cfc9-5719-b82f-e57e9525af21")

(def ^:private max-v7-ms 0xffffffffffff)

(defn- invalid-input [message details]
  (proto/err :qs/invalid-input message details))

(defn- resolve-new-id [new-id]
  (cond
    (nil? new-id) {}

    (uuid? new-id) {:id new-id}

    (fn? new-id)
    (let [value (new-id)]
      (if (uuid? value)
        {:id value}
        {:error "Invalid new-id generator result"
         :details {:field :new-id :reason "must return a UUID"}}))

    :else
    {:error "Invalid new-id option"
     :details {:field :new-id :reason "must be a UUID or function"}}))

(defn- resolve-id [{:evt/keys [id kind source dedupe-key]} now new-id]
  (cond
    id {:id id}

    dedupe-key
    {:id (id/uuid-v5 dedupe-namespace-uuid
                     (str (namespace kind) "/" (name kind) "|" source "|" dedupe-key))}

    :else
    (let [resolved (resolve-new-id new-id)]
      (cond
        (:error resolved) resolved
        (uuid? (:id resolved)) {:id (:id resolved)}
        (<= 0 (inst-ms now) max-v7-ms) {:id (id/uuid-v7 (inst-ms now))}
        :else
        {:error "Normalization time is outside the UUIDv7 timestamp range"
         :details {:field :now}}))))

(defn normalize-evt
  "Validate raw event input and produce a normalized Evt at the injected instant.
   The store uses this for input events; archived Evts keep their verified sys-at."
  [input options]
  (if-let [validation (schema/evt-input-errors input)]
    (invalid-input "Invalid event input" {:validation validation})
    (let [options (if (map? options) options {})
          {:keys [now new-id]} options]
      (if-not (proto/valid-instant? now)
        (invalid-input "Invalid normalization time" {:field :now})
        (let [resolved (resolve-id input now new-id)]
          (if-let [message (:error resolved)]
            (invalid-input message (:details resolved))
            (let [event (-> input
                            (dissoc :evt/dedupe-key)
                            (assoc :evt/id (:id resolved)
                                   :evt/at (proto/->date (or (:evt/at input) now))
                                   :evt/sys-at (proto/->date now)))]
              (proto/ok (if (seq (:evt/refs input))
                          event
                          (dissoc event :evt/refs))))))))))

(defn sort-events
  "Sort events by at, then sys-at, then the string form of the id."
  [events]
  (vec (sort-by (fn [event]
                  [(inst-ms (:evt/at event))
                   (inst-ms (:evt/sys-at event))
                   (str (:evt/id event))])
                events)))
