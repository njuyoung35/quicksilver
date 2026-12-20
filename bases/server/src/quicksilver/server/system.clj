(ns quicksilver.server.system
  (:require [integrant.core :as ig]
            [malli.core :as m]
            [org.httpkit.server :as http]
            [quicksilver.server.routes :as routes]
            [quicksilver.server.schema :as schema]
            [quicksilver.store.api :as store]))

(defn- parse-port [value]
  (try
    (Long/parseLong (str value))
    (catch NumberFormatException _
      (throw (ex-info "QS_PORT must be an integer"
                      {:type :qs/invalid-input
                       :details {:env "QS_PORT" :value value}})))))

(defn- invalid-config! [message details]
  (throw (ex-info message {:type :qs/invalid-input :details details})))

(m/=> build-config
      [:function
       [:=> [:cat] schema/server-config]
       [:=> [:cat schema/config-overrides] schema/server-config]])
(defn build-config
  "Build server configuration from QS_* environment variables and optional overrides."
  ([] (build-config {}))
  ([overrides]
   (when-not (schema/valid-config-overrides? overrides)
     (invalid-config! "Invalid server config overrides"
                      {:validation (schema/explain-config-overrides overrides)}))
   (let [env-port (System/getenv "QS_PORT")
         port (cond
                (contains? overrides :port) (:port overrides)
                (some? env-port) (parse-port env-port)
                :else 8080)
         config {:db-path (or (:db-path overrides) (System/getenv "QS_DB_PATH") "data/dev")
                 :host (or (:host overrides) (System/getenv "QS_HOST") "127.0.0.1")
                 :port port}]
     (if (schema/valid-server-config? config)
       config
       (invalid-config! "Invalid server config"
                        {:validation (schema/explain-server-config config)})))))

(m/=> integrant-config [:=> [:cat schema/server-config] schema/integrant-config])
(defn integrant-config
  "Build the Integrant system configuration from server configuration."
  [{:keys [db-path host port]}]
  {:qs.server/store {:db-path db-path}
   :qs.server/handler {:conn (ig/ref :qs.server/store)}
   :qs.server/http {:handler (ig/ref :qs.server/handler)
                    :host host
                    :port port}})

(defmethod ig/init-key :qs.server/store [_ {:keys [db-path]}]
  (store/open-conn db-path))

(defmethod ig/halt-key! :qs.server/store [_ conn]
  (store/close-conn conn))

(defmethod ig/init-key :qs.server/handler [_ {:keys [conn]}]
  (routes/ring-handler conn))

(defmethod ig/halt-key! :qs.server/handler [_ _handler]
  nil)

(defmethod ig/init-key :qs.server/http [_ {:keys [handler host port]}]
  (let [server (http/run-server handler {:ip host
                                         :port port
                                         :legacy-return-value? false})]
    {:server server
     :host host
     :port (http/server-port server)}))

(defmethod ig/halt-key! :qs.server/http [_ {:keys [server]}]
  (when server
    (some-> (http/server-stop! server {:timeout 100}) deref))
  nil)

(m/=> start! [:=> [:cat schema/server-config] schema/system-handle])
(defn start!
  "Start the store, Ring handler, and HTTP server as one Integrant system."
  [config]
  (if (schema/valid-server-config? config)
    (ig/init (integrant-config config))
    (invalid-config! "Invalid server config"
                     {:validation (schema/explain-server-config config)})))

(m/=> stop! [:=> [:cat schema/system-handle] :nil])
(defn stop!
  "Stop the Integrant system gracefully."
  [system]
  (ig/halt! system)
  nil)

(m/=> bound-port [:=> [:cat schema/system-handle] [:int {:min 0 :max 65535}]])
(defn bound-port
  "Return the actual HTTP port bound by the running system."
  [system]
  (get-in system [:qs.server/http :port]))
