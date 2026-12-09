(ns qs.auth
  "Bearer auth for the v1 API.

  `QS_API_TOKEN` is the single-operator token. A space/server can also use
  `<root>/auth.edn` with multiple tokens and scopes. When no token is
  configured, loopback callers are treated as the local owner so development
  and the embedded UI keep working; remote callers are rejected."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [qs.http :as http]
            [qs.fs :as fs]
            ["node:fs" :as node-fs]
            ["node:path" :as path]))

(def all-scopes #{:space/read :space/prepare :space/commit})

(defn- auth-file [cfg]
  (path/join (:root cfg) "auth.edn"))

(defn- configured-tokens [cfg]
  (let [env-token (some-> (aget js/process.env "QS_API_TOKEN") str/trim not-empty)]
    (cond-> []
      env-token (conj {:token env-token :subject "env-owner" :scopes all-scopes})
      (fs/exists? (auth-file cfg))
      (into (let [value (try (edn/read-string (node-fs/readFileSync (auth-file cfg) "utf8"))
                             (catch :default _ nil))]
              (if (map? value) (:tokens value) []))))))

(defn- bearer [req]
  (let [header (aget (.-headers req) "authorization")
        match (when (string? header) (re-matches #"(?i)Bearer\s+(.+)" (str/trim header)))]
    (when match (str/trim (nth match 1)))))

(defn- loopback? [req]
  (contains? #{"127.0.0.1" "::1" "::ffff:127.0.0.1"}
             (str (.-remoteAddress (.-socket req)))))

(defn- scopes-for [token tokens]
  (when-let [entry (some #(when (= token (:token %)) %) tokens)]
    (set (or (:scopes entry) all-scopes))))

(defn authorize
  "Returns {:ok true :subject ...} or {:ok false :response ...}."
  [cfg req required-scope]
  (let [tokens (configured-tokens cfg)
        token (bearer req)
        scopes (scopes-for token tokens)]
    (cond
      (and (seq scopes) (contains? scopes required-scope))
      {:ok true :subject (or (:subject (some #(when (= token (:token %)) %) tokens)) "api")}

      (and (empty? tokens) (loopback? req))
      {:ok true :subject "local-owner" :local true}

      (and token (seq scopes))
      {:ok false :response (http/edn-error 403 :forbidden
                                           (str "token lacks " required-scope)
                                           {:required-scope required-scope})}

      token
      {:ok false :response (http/edn-error 401 :authentication-required "invalid bearer token" nil)}

      :else
      {:ok false :response (http/edn-error 401 :authentication-required
                                           "Authorization: Bearer <token> is required" nil)})))
