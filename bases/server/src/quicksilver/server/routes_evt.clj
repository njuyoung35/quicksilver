(ns quicksilver.server.routes-evt
  (:require [clojure.string :as str]
            [quicksilver.server.schema :as schema]
            [quicksilver.store.api :as store]))

(def ^:private uuid-shape
  #"(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

(def ^:private rfc3339-shape
  #"(?i)[0-9]{4}-[0-9]{2}-[0-9]{2}t(?:[01][0-9]|2[0-3]):[0-9]{2}:[0-9]{2}(?:\.[0-9]+)?(?:z|[+-][0-9]{2}:[0-9]{2})")

(defn- coerce-uuid [value]
  (if (and (string? value) (re-matches uuid-shape value))
    (parse-uuid value)
    value))

(defn- coerce-instant [parse-instant value]
  (if (and (string? value) (not (re-matches rfc3339-shape value)))
    value
    (or (parse-instant value) value)))

(defn- coerce-uuid-set [value]
  (if (or (set? value) (sequential? value))
    (into #{} (map coerce-uuid) value)
    value))

(defn- coerce-evt-input [parse-instant input]
  (if (map? input)
    (cond-> input
      (string? (:evt/id input)) (update :evt/id coerce-uuid)
      (contains? input :evt/at) (update :evt/at (partial coerce-instant parse-instant))
      (string? (:evt/kind input))
      (update :evt/kind #(keyword (str/replace ^String % #"^:" "")))
      (contains? input :evt/refs) (update :evt/refs coerce-uuid-set)
      (string? (:evt/run input)) (update :evt/run coerce-uuid))
    input))

(defn- coerce-evt-inputs [parse-instant input]
  (if (sequential? input)
    (mapv (partial coerce-evt-input parse-instant) input)
    input))

(defn- validate! [input invalid! input-errors message]
  (if-let [errors (input-errors input)]
    (invalid! message {:validation errors})
    input))

(defn- parse-evt-query [request {:keys [query-param parse-boolean-param parse-limit
                                        parse-instant invalid! value->keyword]}]
  (let [kind-raw (query-param request "kind")
        kind-ns-raw (query-param request "kind-ns")
        source-raw (query-param request "source")
        ref-raw (query-param request "ref")
        run-raw (query-param request "run")
        pinned-raw (query-param request "pinned")
        from-raw (query-param request "from")
        to-raw (query-param request "to")
        limit-raw (query-param request "limit")
        options (cond-> {}
                  (some? kind-raw) (assoc :kind (value->keyword kind-raw))
                  (some? kind-ns-raw) (assoc :kind-ns (value->keyword kind-ns-raw))
                  (some? source-raw) (assoc :source source-raw)
                  (some? ref-raw) (assoc :ref (coerce-uuid ref-raw))
                  (some? run-raw) (assoc :run (coerce-uuid run-raw))
                  (some? pinned-raw) (assoc :pinned? (parse-boolean-param pinned-raw "pinned"))
                  (some? from-raw) (assoc :from (coerce-instant parse-instant from-raw))
                  (some? to-raw) (assoc :to (coerce-instant parse-instant to-raw))
                  (some? limit-raw) (assoc :limit (parse-limit limit-raw "limit")))]
    (validate! options invalid! schema/evt-query-errors "Invalid EVT query")))

(defn- list-handler [conn helpers request]
  (let [options (parse-evt-query request helpers)
        events (store/query-evts conn options)]
    ((:respond-ok helpers) {:events events :count (count events)})))

(defn- detail-handler [conn {:keys [invalid! respond-ok error-response]} request]
  (let [raw-id (get-in request [:path-params :id])
        id (coerce-uuid raw-id)]
    (when-not (uuid? id)
      (invalid! "Invalid event id" {:parameter "id" :value raw-id}))
    (if-let [event (store/get-evt conn id)]
      (respond-ok event)
      (error-response 404 :qs/not-found "Event not found" {:evt/id id}))))

(defn- append-handler [conn helpers route-key]
  (fn [request]
    (let [input (coerce-evt-input (:parse-instant helpers) (:body-params request))
          input (validate! input (:invalid! helpers)
                           (if (= route-key :batch)
                             schema/evt-append-batch-errors
                             schema/evt-append-body-errors)
                           (if (= route-key :batch)
                             "Invalid event batch"
                             "Invalid event"))
          result (if (= route-key :batch)
                   (store/append-evts! conn (coerce-evt-inputs
                                             (:parse-instant helpers) input))
                   (store/append-evt! conn input))]
      ((:append-result helpers) result))))

(defn- pin-handler [conn {:keys [invalid! command-result]} request]
  (let [body (:body-params request)
        input (if (map? body)
                (cond-> body
                  (string? (:evt/id body)) (update :evt/id coerce-uuid))
                body)
        input (validate! input invalid! schema/evt-pin-errors "Invalid event pin input")]
    (command-result (store/set-evt-pinned! conn (:evt/id input) (:pinned? input)))))

(defn- gc-handler [conn {:keys [invalid! parse-instant respond-ok]} request]
  (let [body (get request :body-params (when-not (:body request) {}))
        body (if (nil? body) {} body)
        input (cond-> body
                (contains? body :as-of)
                (update :as-of (partial coerce-instant parse-instant)))
        input (validate! input invalid! schema/evt-gc-errors "Invalid EVT GC input")
        options (-> (merge {:dry-run? true :allow-purge-archived? false}
                           (dissoc input :as-of))
                    (cond-> (:as-of input) (assoc :now (:as-of input))))]
    (respond-ok (store/run-evt-gc! conn options))))

(defn routes
  "Build the Aux EVT read, immutable append, pin, and GC endpoints."
  [conn endpoint helpers]
  [["/q/evts" {:get (endpoint :read (partial list-handler conn helpers))}]
   ["/q/evts/:id" {:get (endpoint :read (partial detail-handler conn helpers))}]
   ["/cmd/evt" {:post (endpoint :append (append-handler conn helpers :single))}]
   ["/cmd/evts" {:post (endpoint :append (append-handler conn helpers :batch))}]
   ["/cmd/evt/pin" {:post (endpoint :admin (partial pin-handler conn helpers))}]
   ["/sys/evt/gc" {:post (endpoint :admin (partial gc-handler conn helpers))}]])
