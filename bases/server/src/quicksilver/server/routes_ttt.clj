(ns quicksilver.server.routes-ttt
  (:require [clojure.set :as set]
            [quicksilver.horizon.api :as horizon]
            [quicksilver.server.schema :as schema]
            [quicksilver.store.api :as store])
  (:import [java.util Date]))

(def ^:private uuid-shape
  #"(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

(def ^:private rfc3339-shape
  #"(?i)[0-9]{4}-[0-9]{2}-[0-9]{2}t(?:[01][0-9]|2[0-3]):[0-9]{2}:[0-9]{2}(?:\.[0-9]+)?(?:z|[+-][0-9]{2}:[0-9]{2})")

(defn- coerce-uuid [value]
  ;; Java's UUID parser also accepts abbreviated groups, unlike this API.
  (if (and (string? value) (re-matches uuid-shape value))
    (parse-uuid value)
    value))

(defn- coerce-instant [parse-instant value]
  ;; The legacy parser allows ISO forms without seconds or a full offset.
  (if (and (string? value) (not (re-matches rfc3339-shape value)))
    value
    (or (parse-instant value) value)))

(defn- coerce-fields [input coercers]
  (if (map? input)
    (reduce-kv (fn [body field coerce]
                 (cond-> body (contains? body field) (update field coerce)))
               input coercers)
    input))

(defn- validate! [input invalid! input-errors message]
  (if-let [errors (input-errors input)]
    (invalid! message {:validation errors})
    input))

(defn- query-as-of [{:keys [query-param parse-instant]} request]
  (if-some [value (query-param request "as-of")]
    (coerce-instant parse-instant value)
    (Date.)))

(defn- query-boolean [{:keys [query-param parse-boolean-param]} request parameter default]
  (if-some [value (query-param request parameter)]
    (parse-boolean-param value parameter)
    default))

(defn- horizon-handler [conn {:keys [query-param invalid! respond-ok] :as helpers} request]
  (let [{:keys [lens as-of include-hidden? include-archived?]}
        (validate! {:lens (or (query-param request "lens") "work")
                    :as-of (query-as-of helpers request)
                    :include-hidden? (query-boolean helpers request "include-hidden" false)
                    :include-archived? (query-boolean helpers request "include-archived" true)}
                   invalid! schema/horizon-query-errors "Invalid horizon query")
        policy (get horizon/default-lenses (keyword "lens" lens))
        facts (store/collect-entity-facts conn {:now as-of :include-archived? include-archived?})
        view (horizon/project-horizon facts as-of policy {:include-hidden? include-hidden?})]
    (respond-ok (assoc view :lens (select-keys policy [:lens/id :lens/desc]) :as-of as-of))))

(defn- queue-handler [conn {:keys [query-param parse-limit invalid! respond-ok] :as helpers} request]
  (let [limit (query-param request "limit")
        options (-> (cond-> {:as-of (query-as-of helpers request)}
                      (some? limit) (assoc :limit (parse-limit limit "limit")))
                    (validate! invalid! schema/ttt-queue-query-errors "Invalid TTT queue query"))
        items (store/query-ttt-queue conn options)]
    (respond-ok {:as-of (:as-of options) :items items :count (count items)})))

(defn- detail-handler [conn {:keys [invalid! respond-ok error-response]} request]
  (let [raw-id (get-in request [:path-params :id])
        id (coerce-uuid raw-id)]
    (when-not (uuid? id)
      (invalid! "Invalid TTT target id" {:parameter "id" :value raw-id}))
    (if-let [record (store/get-ttt conn id)]
      (respond-ok record)
      (error-response 404 :qs/not-found "TTT record not found" {:ttt/target id}))))

(defn- set-handler [conn {:keys [invalid! value->keyword parse-instant command-result]} request]
  (let [input (-> (:body-params request)
                  (coerce-fields {:ttt/target coerce-uuid
                                  :ttt/state value->keyword
                                  :ttt/rule value->keyword
                                  :ttt/until (partial coerce-instant parse-instant)})
                  (validate! invalid! schema/ttt-set-body-errors "Invalid TTT set input"))
        options (-> (merge {:ttt/rule :rule/effort} (dissoc input :ttt/target))
                    (set/rename-keys {:ttt/state :state :ttt/rule :rule
                                      :ttt/until :until :ttt/props :props}))]
    (command-result (store/set-ttt! conn (:ttt/target input) options))))

(defn- transition-handler [conn {:keys [invalid! value->keyword parse-instant command-result]} request]
  (let [input (-> (:body-params request)
                  (coerce-fields {:ttt/target coerce-uuid
                                  :to value->keyword
                                  :rule value->keyword
                                  :until (partial coerce-instant parse-instant)})
                  (validate! invalid! schema/ttt-transition-body-errors "Invalid TTT transition input"))]
    (command-result (store/transition-ttt! conn (:ttt/target input) (dissoc input :ttt/target)))))

(defn- touch-handler [conn {:keys [invalid! command-result]} request]
  (let [input (-> (:body-params request)
                  (coerce-fields {:ttt/target coerce-uuid})
                  (validate! invalid! schema/ttt-touch-body-errors "Invalid TTT touch input"))]
    (command-result (store/touch-ttt! conn (:ttt/target input)))))

(defn- tick-handler [conn {:keys [invalid! parse-instant respond-ok]} request]
  ;; Muuntaja leaves :body-params absent for decoded nil as well as for an absent body.
  (let [body (get request :body-params (when-not (:body request) {}))
        input (-> body
                  (coerce-fields {:as-of (partial coerce-instant parse-instant)})
                  (validate! invalid! schema/ttt-tick-body-errors "Invalid TTT tick input"))
        options (-> (merge {:dry-run? true} input)
                    (set/rename-keys {:as-of :now}))]
    (respond-ok (store/run-ttt-tick! conn options))))

(defn- recompute-handler [conn {:keys [respond-ok]} _request]
  (respond-ok (store/recompute-due-at! conn {})))

(defn routes
  "Build Horizon and TTT endpoints using the server's shared HTTP helpers."
  [conn endpoint helpers]
  [["/q/horizon" {:get (endpoint :read (partial horizon-handler conn helpers))}]
   ;; Reitit resolves this intentional overlap in order: the literal queue takes precedence.
   ["/q/ttt/queue" {:conflicting true :get (endpoint :read (partial queue-handler conn helpers))}]
   ["/q/ttt/:id" {:conflicting true :get (endpoint :read (partial detail-handler conn helpers))}]
   ["/cmd/ttt/set" {:post (endpoint :admin (partial set-handler conn helpers))}]
   ["/cmd/ttt/transition" {:post (endpoint :admin (partial transition-handler conn helpers))}]
   ["/cmd/ttt/touch" {:post (endpoint :admin (partial touch-handler conn helpers))}]
   ["/sys/ttt/tick" {:post (endpoint :admin (partial tick-handler conn helpers))}]
   ["/sys/ttt/recompute" {:post (endpoint :admin (partial recompute-handler conn helpers))}]])
