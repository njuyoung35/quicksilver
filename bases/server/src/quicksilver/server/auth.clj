(ns quicksilver.server.auth
  "Multi-token bearer authentication and role enforcement."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [malli.core :as m]
            [quicksilver.server.schema :as schema])
  (:import [java.io PushbackReader StringReader]
           [java.nio.charset StandardCharsets]
           [java.security MessageDigest SecureRandom]
           [java.util Base64 Base64$Encoder HexFormat]))

(def token-file-env "QS_AUTH_TOKENS_FILE")
(def token-edn-env "QS_AUTH_TOKENS_EDN")

(def disabled-runtime
  "The explicit unauthenticated development runtime."
  {:auth/mode :disabled
   :auth/entries []})

(defn auth-config-error [message]
  (throw (ex-info message {:type ::auth-config-error})))

(defn auth-config-error? [exception]
  (= ::auth-config-error (:type (ex-data exception))))

(defn- sha256-bytes [^String value]
  (let [digest (MessageDigest/getInstance "SHA-256")]
    (MessageDigest/.digest digest (String/.getBytes value StandardCharsets/UTF_8))))

(defn- hex->bytes [^String value]
  (byte-array
   (map (fn [index]
          (unchecked-byte (Integer/parseInt (subs value index (+ index 2)) 16)))
        (range 0 (count value) 2))))

(defn- bytes->hex [^bytes value]
  (HexFormat/.formatHex (HexFormat/of) value))

(defn generate-token-secret
  "Generate a 256-bit opaque token with the local qs_ prefix."
  []
  (let [token-bytes (byte-array 32)]
    (SecureRandom/.nextBytes (SecureRandom.) token-bytes)
    (str "qs_" (Base64$Encoder/.encodeToString
                (Base64$Encoder/.withoutPadding (Base64/getUrlEncoder))
                token-bytes))))

(defn make-hashed-token-entry
  "Return a generated secret and its SHA-256 token entry.
  An existing secret can be supplied as the third argument."
  ([id role] (make-hashed-token-entry id role (generate-token-secret)))
  ([id role secret]
   (when-not (and (string? id)
                  (not (str/blank? id))
                  (contains? #{:read :append :admin} role)
                  (string? secret)
                  (not (str/blank? secret)))
     (auth-config-error "Token id, role, and secret must be valid"))
   (let [entry {:token/id id
                :token/role role
                :token/sha256 (bytes->hex (sha256-bytes secret))}]
     (when-not (schema/valid-auth-token-config? [entry])
       (auth-config-error "Generated token entry is invalid"))
     {:token/secret secret
      :entry entry})))

(defn- token-digest [entry]
  (if (contains? entry :token/secret)
    (sha256-bytes (:token/secret entry))
    (hex->bytes (:token/sha256 entry))))

(defn- invalid-token-config! [label]
  (auth-config-error
   (str "Authentication token configuration"
        (when label (str " in " label))
        " must be a non-empty vector of unique token ids, each with a role "
        "and exactly one of :token/secret or :token/sha256.")))

(defn- validate-token-config! [tokens label]
  (when-not (schema/valid-auth-token-config? tokens)
    (invalid-token-config! label))
  tokens)

(defn- runtime-from-tokens [tokens label]
  (validate-token-config! tokens label)
  {:auth/mode :enabled
   :auth/entries (mapv (fn [entry]
                         {:token/id (:token/id entry)
                          :token/role (:token/role entry)
                          :token/digest (token-digest entry)})
                       tokens)})

(defn- parse-token-edn [content label]
  (let [tokens (try
                 (with-open [reader (PushbackReader. (StringReader. content))]
                   (let [eof (Object.)
                         options {:eof eof}
                         value (edn/read options reader)]
                     (when-not (identical? eof (edn/read options reader))
                       (throw (IllegalArgumentException. "Expected a single EDN form")))
                     value))
                 (catch Exception _
                   (auth-config-error (str "Authentication token configuration is not valid EDN: "
                                           label))))]
    (runtime-from-tokens tokens label)))

(defn- read-token-file [path]
  (when (str/blank? (str path))
    (auth-config-error "QS_AUTH_TOKENS_FILE is set but empty"))
  (let [file (io/file (str path))]
    (when-not (java.io.File/.exists file)
      (auth-config-error (str "Authentication token file does not exist: " path)))
    (let [content (try
                    (slurp file :encoding "UTF-8")
                    (catch Exception _
                      (auth-config-error (str "Could not read authentication token file: " path))))]
      (parse-token-edn content (str "token file " path)))))

(defn- runtime-from-source [source]
  (cond
    (and (map? source) (contains? source :auth/mode))
    (if (and (= :enabled (:auth/mode source)) (schema/valid-auth-runtime? source))
      source
      (auth-config-error "Authentication runtime must be enabled when supplied explicitly"))

    (vector? source)
    (runtime-from-tokens source "explicit auth configuration")

    (map? source)
    (let [source-keys (set (keys source))]
      (cond
        (= source-keys #{:tokens})
        (runtime-from-tokens (:tokens source) "explicit auth configuration")

        (= source-keys #{:tokens-file})
        (read-token-file (:tokens-file source))

        (= source-keys #{:tokens-edn})
        (parse-token-edn (:tokens-edn source) "explicit auth configuration")

        :else
        (auth-config-error "Invalid authentication configuration")))

    :else
    (auth-config-error "Invalid authentication configuration")))

(m/=> resolve-runtime
      [:=> [:cat [:map-of :string :string] [:maybe schema/auth-input]]
       schema/auth-runtime])
(defn resolve-runtime
  "Resolve the authentication runtime.

  `auth-override` is trusted code-level injection (token vector, token source
  map, or resolved enabled runtime). When nil, QS_AUTH_TOKENS_FILE wins over
  QS_AUTH_TOKENS_EDN; when neither is present the explicit disabled runtime is
  returned. Configured but invalid token sources fail closed."
  [env auth-override]
  (cond
    (some? auth-override)
    (runtime-from-source auth-override)

    (some? (get env token-file-env))
    (read-token-file (get env token-file-env))

    (some? (get env token-edn-env))
    (parse-token-edn (get env token-edn-env) token-edn-env)

    :else
    disabled-runtime))

(def ^:private requirements
  {:read #{:read :admin}
   :append #{:append :admin}
   :admin #{:admin}})

(defn- header-value [request header]
  (or (get-in request [:headers header])
      (get-in request [:headers (str/capitalize header)])))

(defn- bearer-token [request]
  (let [header (header-value request "authorization")]
    (cond
      (nil? header)
      {:status :missing}

      (not (string? header))
      {:status :invalid}

      :else
      (let [value (str/trim header)
            [_ token] (re-matches #"(?i)Bearer[ \t]+(.+)" value)
            token (some-> token str/trim)]
        (if (str/blank? token)
          {:status :invalid}
          {:status :present :token token})))))

(defn- find-token [entries presented]
  (let [^bytes presented-digest (sha256-bytes presented)]
    (reduce (fn [matched entry]
              (let [^bytes stored (:token/digest entry)
                    equal? (MessageDigest/isEqual stored presented-digest)]
                (if (and equal? (nil? matched))
                  entry
                  matched)))
            nil
            entries)))

(defn- auth-context [mode entry]
  {:auth/mode mode
   :token/id (:token/id entry)
   :token/role (:token/role entry)})

(defn- role-allowed? [required current]
  (contains? (get requirements required #{}) current))

(defn- failure-outcome [status message details header?]
  {:ok false
   :status status
   :message message
   :details details
   :www-authenticate? header?})

(defn- authorize [auth-runtime required-role request]
  (let [mode (:auth/mode auth-runtime)]
    (cond
      (= :disabled mode)
      {:ok true :context (auth-context :disabled nil)}

      (= :public required-role)
      {:ok true :context (auth-context :enabled nil)}

      :else
      (let [header (bearer-token request)]
        (cond
          (= :missing (:status header))
          (failure-outcome 401 "Authentication required" {:reason :missing-token} true)

          (not= :present (:status header))
          (failure-outcome 401 "Authentication failed" {:reason :invalid-token} true)

          :else
          (let [entry (find-token (:auth/entries auth-runtime) (:token header))]
            (if (nil? entry)
              (failure-outcome 401 "Authentication failed" {:reason :invalid-token} true)
              (let [role (:token/role entry)]
                (if (or (= :authenticated required-role)
                        (role-allowed? required-role role))
                  {:ok true :context (auth-context :enabled entry)}
                  (failure-outcome 403
                                   "Insufficient role"
                                   {:reason :insufficient-role
                                    :required-role required-role
                                    :current-role role}
                                   false))))))))))

(defn- auth-error-response [outcome]
  (let [body {:ok false
              :error {:code :qs/unauthorized
                      :message (:message outcome)
                      :details (:details outcome)}}]
    (when-not (schema/valid-response-envelope? body)
      (throw (ex-info "Invalid authentication error response"
                      {:validation (schema/explain-response-envelope body)})))
    (cond-> {:status (:status outcome)
             :body body}
      (:www-authenticate? outcome)
      (assoc :headers {"WWW-Authenticate" "Bearer realm=\"quicksilver\""}))))

(defn wrap-role
  "Ring middleware that enforces a required role for one route.

  `required-role` is :public, :authenticated, :read, :append, or :admin.
  In disabled mode every route is allowed and the request context carries the
  disabled mode. In enabled mode :public routes never inspect credentials."
  [auth-runtime required-role]
  (when-not (contains? #{:public :authenticated :read :append :admin} required-role)
    (throw (ex-info "Unknown required auth role" {:required-role required-role})))
  (fn [handler]
    (fn [request]
      (let [outcome (authorize auth-runtime required-role request)]
        (if (:ok outcome)
          (handler (assoc request ::context (:context outcome)))
          (auth-error-response outcome))))))

(defn context
  "Return the authentication context attached to a Ring request."
  [request]
  (::context request))
