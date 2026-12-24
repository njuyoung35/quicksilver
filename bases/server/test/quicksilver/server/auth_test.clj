(ns quicksilver.server.auth-test
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [integrant.core :as ig]
            [malli.instrument :as mi]
            [matcher-combinators.test :refer [match?]]
            [muuntaja.core :as muuntaja]
            [quicksilver.server.auth :as auth]
            [quicksilver.server.system :as system])
  (:import [java.net URI URLEncoder]
           [java.net.http HttpClient HttpClient$Builder HttpHeaders HttpRequest
            HttpRequest$BodyPublishers HttpRequest$Builder HttpResponse
            HttpResponse$BodyHandlers]
           [java.nio.charset StandardCharsets]
           [java.nio.file Files]
           [java.nio.file.attribute FileAttribute]
           [java.security MessageDigest]
           [java.time Duration]
           [java.util Optional]))

(use-fixtures :once
  (fn [run-tests]
    (let [options {:filters [(mi/-filter-ns 'quicksilver.server.auth)
                             (mi/-filter-ns 'quicksilver.server.routes)
                             (mi/-filter-ns 'quicksilver.server.system)
                             (mi/-filter-ns 'quicksilver.store.api)
                             (mi/-filter-ns 'quicksilver.log.api)]}]
      (try
        (mi/instrument! options)
        (run-tests)
        (finally
          (mi/unstrument! options))))))

(def ^:private read-token
  "read-token-0123456789")

(def ^:private append-token
  "append-token-0123456789")

(def ^:private admin-token
  "admin-token-0123456789")

(defn- sha256-hex [^String value]
  (let [digest (MessageDigest/getInstance "SHA-256")
        digest-bytes (MessageDigest/.digest digest (String/.getBytes value StandardCharsets/UTF_8))]
    (str/join (map #(format "%02x" (bit-and (int %) 0xff)) digest-bytes))))

(def ^:private append-token-sha256
  (sha256-hex append-token))

(defn- token-config []
  [{:token/id "read"
    :token/role :read
    :token/secret read-token}
   {:token/id "append"
    :token/role :append
    :token/sha256 append-token-sha256}
   {:token/id "admin"
    :token/role :admin
    :token/secret admin-token}])

(defn- temp-dir []
  (Files/createTempDirectory "quicksilver-auth-test" (into-array FileAttribute [])))

(defn- delete-tree! [dir]
  (doseq [file (reverse (file-seq (io/file (str dir))))]
    (io/delete-file file true)))

(defn- with-temp-dir [f]
  (let [dir (temp-dir)]
    (try
      (f dir)
      (finally
        (delete-tree! dir)))))

(def ^:dynamic *base-url* nil)

(defn- with-server [auth-config f]
  (let [dir (temp-dir)]
    (try
      (let [started (system/start! {:db-path (str dir)
                                    :host "127.0.0.1"
                                    :port 0
                                    :auth auth-config})]
        (try
          (binding [*base-url* (str "http://127.0.0.1:" (system/bound-port started))]
            (f))
          (finally
            (system/stop! started))))
      (finally
        (delete-tree! dir)))))

(def ^:private http-client
  (-> (HttpClient/newBuilder)
      (HttpClient$Builder/.connectTimeout (Duration/ofSeconds 5))
      (HttpClient$Builder/.build)))

(defn- request
  ([method path] (request method path {}))
  ([method path {:keys [accept content-type body authorization]}]
   (let [builder (HttpRequest/newBuilder (URI/create (str *base-url* path)))]
     (HttpRequest$Builder/.timeout builder (Duration/ofSeconds 15))
     (when accept (HttpRequest$Builder/.header builder "Accept" accept))
     (when content-type (HttpRequest$Builder/.header builder "Content-Type" content-type))
     (when authorization (HttpRequest$Builder/.header builder "Authorization" authorization))
     (HttpRequest$Builder/.method builder method
                                  (if body
                                    (HttpRequest$BodyPublishers/ofString ^String body)
                                    (HttpRequest$BodyPublishers/noBody)))
     (let [http-request (HttpRequest$Builder/.build builder)
           response (HttpClient/.send http-client http-request (HttpResponse$BodyHandlers/ofString))
           headers (HttpResponse/.headers response)]
       {:status (HttpResponse/.statusCode response)
        :content-type (Optional/.orElse (HttpHeaders/.firstValue headers "content-type") nil)
        :www-authenticate (Optional/.orElse (HttpHeaders/.firstValue headers "www-authenticate") nil)
        :body (HttpResponse/.body response)}))))

(defn- parse-edn [response]
  (when (seq (:body response))
    (edn/read-string (:body response))))

(defn- parse-json [response]
  (when (seq (:body response))
    (muuntaja/decode "application/json" (:body response))))

(defn- parse-transit [response]
  (when (seq (:body response))
    (muuntaja/decode "application/transit+json" (:body response))))

(defn- bearer [token]
  (str "Bearer " token))

(defn- get-edn [path authorization]
  (request "GET" path {:accept "application/edn"
                       :authorization authorization}))

(defn- post-edn [path data authorization]
  (request "POST" path {:accept "application/edn"
                        :content-type "application/edn"
                        :authorization authorization
                        :body (pr-str data)}))

(defn- call-endpoint [{:keys [method path body]} authorization]
  (if (= "POST" method)
    (post-edn path body authorization)
    (get-edn path authorization)))

(defn- token-leak? [text]
  (some #(str/includes? (str text) %)
        [read-token append-token admin-token append-token-sha256]))

(defn- assert-unauthorized [response reason]
  (let [body (parse-edn response)]
    (is (= 401 (:status response)))
    (is (= "Bearer realm=\"quicksilver\"" (:www-authenticate response)))
    (is (match? {:ok false
                 :error {:code :qs/unauthorized
                         :message string?
                         :details {:reason reason}}}
                body))
    (is (not (token-leak? (:body response))))))

(defn- assert-forbidden [response required-role current-role]
  (let [body (parse-edn response)]
    (is (= 403 (:status response)))
    (is (nil? (:www-authenticate response)))
    (is (match? {:ok false
                 :error {:code :qs/unauthorized
                         :message string?
                         :details {:reason :insufficient-role
                                   :required-role required-role
                                   :current-role current-role}}}
                body))
    (is (not (token-leak? (:body response))))))

(defn- write-token-file [dir file-name value]
  (let [path (str dir "/" file-name)]
    (spit path (if (string? value) value (pr-str value)))
    path))

(defn- auth-error-message [env]
  (try
    (auth/resolve-runtime env nil)
    nil
    (catch Exception exception
      (when (auth/auth-config-error? exception)
        (ex-message exception)))))

(deftest token-source-resolution-test
  (testing "disabled mode is derived from absent configuration, never injected"
    (is (= auth/disabled-runtime (auth/resolve-runtime {} nil)))
    (doseq [env [{} {"QS_AUTH_TOKENS_EDN" (pr-str (token-config))}]]
      (is (thrown-with-msg? clojure.lang.ExceptionInfo #"must be enabled"
                            (auth/resolve-runtime env auth/disabled-runtime)))))
  (testing "inline EDN and direct injection enable authentication"
    (let [inline (auth/resolve-runtime
                  {"QS_AUTH_TOKENS_EDN" (str (pr-str (token-config)) "\n;; end\n")}
                  nil)
          direct (auth/resolve-runtime {} (token-config))
          wrapped (auth/resolve-runtime {} {:tokens (token-config)})]
      (is (= :enabled (:auth/mode inline)))
      (is (= :enabled (:auth/mode direct)))
      (is (= :enabled (:auth/mode wrapped)))
      (is (= 3 (count (:auth/entries inline))))
      (is (not-any? #(contains? % :token/secret) (:auth/entries inline)))))
  (testing "token file takes priority over inline EDN and never falls back"
    (with-temp-dir
      (fn [dir]
        (let [path (write-token-file dir "tokens.edn" (token-config))]
          (is (= :enabled
                 (:auth/mode (auth/resolve-runtime
                              {"QS_AUTH_TOKENS_FILE" path
                               "QS_AUTH_TOKENS_EDN" "{:not-valid"}
                              nil)))))
        (let [error (try
                      (auth/resolve-runtime
                       {"QS_AUTH_TOKENS_FILE" (str dir "/missing.edn")
                        "QS_AUTH_TOKENS_EDN" (pr-str (token-config))}
                       nil)
                      nil
                      (catch Exception exception exception))]
          (is (auth/auth-config-error? error))))))
  (testing "configured sources fail closed"
    (with-temp-dir
      (fn [dir]
        (let [cases [(str dir "/missing.edn")
                     (write-token-file dir "corrupt.edn"
                                       (str "[{:token/secret \"" read-token "\""))
                     (write-token-file dir "empty.edn" [])
                     (write-token-file dir "duplicate.edn"
                                       [{:token/id "read"
                                         :token/role :read
                                         :token/secret read-token}
                                        {:token/id "read"
                                         :token/role :append
                                         :token/secret "other-secret"}])
                     (write-token-file dir "both.edn"
                                       [{:token/id "both"
                                         :token/role :read
                                         :token/secret read-token
                                         :token/sha256 append-token-sha256}])]]
          (doseq [path cases]
            (let [message (auth-error-message {"QS_AUTH_TOKENS_FILE" path})]
              (is (string? message))
              (is (not (token-leak? message))))))))
    (is (string? (auth-error-message {"QS_AUTH_TOKENS_FILE" ""})))
    (is (string? (auth-error-message {"QS_AUTH_TOKENS_EDN" ""})))
    (doseq [suffix ["\n{}" "\n{"]]
      (let [message (auth-error-message
                     {"QS_AUTH_TOKENS_EDN" (str (pr-str (token-config)) suffix)})]
        (is (some-> message (str/includes? "not valid EDN")))
        (is (not (token-leak? message)))))))

(deftest fail-closed-startup-test
  (with-temp-dir
    (fn [dir]
      (let [cases [(str dir "/missing.edn")
                   (str dir)
                   (write-token-file dir "corrupt.edn" "{:token/id")
                   (write-token-file dir "trailing-garbage.edn"
                                     (str (pr-str (token-config)) "\n{"))
                   (write-token-file dir "bad-digest.edn"
                                     [(update (second (token-config)) :token/sha256 str "\n")])
                   (write-token-file dir "empty.edn" [])
                   (write-token-file dir "duplicate.edn"
                                     [{:token/id "read"
                                       :token/role :read
                                       :token/secret read-token}
                                      {:token/id "read"
                                       :token/role :append
                                       :token/secret "other-secret"}])
                   (write-token-file dir "both.edn"
                                     [{:token/id "both"
                                       :token/role :read
                                       :token/secret read-token
                                       :token/sha256 append-token-sha256}])]]
        (doseq [path cases]
          (let [outcome (try
                          {:started (system/start! {:db-path (str dir "/db")
                                                    :host "127.0.0.1"
                                                    :port 0
                                                    :auth {:tokens-file path}})}
                          (catch Exception exception
                            {:error exception}))]
            (when-let [started (:started outcome)]
              (system/stop! started))
            (is (not (java.io.File/.exists (io/file (str dir) "db"))))
            (is (auth/auth-config-error? (:error outcome)))))))))

(defn- protected-endpoints []
  [["GET" "/sys/whoami" nil]
   ["GET" "/sys/stats" nil]
   ["GET" "/sys/export" nil]
   ["GET" "/q/today" nil]
   ["GET" "/q/day/2026-12-21" nil]
   ["GET" "/q/logs" nil]
   ["GET" "/q/props" nil]
   ["GET" "/q/resolve?sign=@no-auth" nil]
   ["GET" "/q/anchors" nil]
   ["GET" "/q/anchors/0193b6f0-0000-7000-8000-000000000099" nil]
   ["GET" "/q/refs?sign=@no-auth" nil]
   ["GET" "/q/evts" nil]
   ["GET" "/q/evts/0193b6f0-0000-7000-8000-000000000099" nil]
   ["POST" "/cmd/evt"
    {:evt/kind :sim/no-auth :evt/source "tests" :evt/summary "no auth"}]
   ["POST" "/cmd/evts"
    [{:evt/kind :sim/no-auth :evt/source "tests" :evt/summary "no auth"}]]
   ["POST" "/cmd/evt/pin"
    {:evt/id #uuid "0193b6f0-0000-7000-8000-000000000099" :pinned? true}]
   ["POST" "/sys/evt/gc" {}]
   ["POST" "/cmd/log" {:log/body "no auth"}]
   ["POST" "/cmd/logs" [{:log/body "no auth"}]]
   ["POST" "/cmd/day-focus" {:day/key "2026-12-21" :day/focus "no auth"}]
   ["POST" "/cmd/anchor" {}]
   ["POST" "/cmd/anchor/archive"
    {:anchor/id #uuid "0193b6f0-0000-7000-8000-000000000099"}]
   ["POST" "/cmd/anchor/unarchive"
    {:anchor/id #uuid "0193b6f0-0000-7000-8000-000000000099"}]
   ["POST" "/cmd/anchor/merge"
    {:source-id #uuid "0193b6f0-0000-7000-8000-000000000099"
     :target-id #uuid "0193b6f0-0000-7000-8000-00000000009a"}]
   ["POST" "/cmd/desig"
    {:desig/target #uuid "0193b6f0-0000-7000-8000-000000000099"
     :desig/scheme :handle
     :desig/value "@no-auth"}]
   ["POST" "/cmd/desig/retire"
    {:desig/id #uuid "0193b6f0-0000-7000-8000-000000000099"}]
   ["POST" "/cmd/desig/primary"
    {:desig/id #uuid "0193b6f0-0000-7000-8000-000000000099"}]
   ["POST" "/sys/rebuild-mentions" {}]])

(deftest enabled-role-matrix-test
  (with-server (token-config)
    (fn []
      (testing "health is public and reports enabled mode"
        (let [response (get-edn "/sys/health" nil)]
          (is (= 200 (:status response)))
          (is (match? {:ok true
                       :data {:status :ok :auth/mode :enabled}
                       :meta {:tx-id int?}}
                      (parse-edn response)))))
      (testing "health ignores invalid credentials"
        (is (= 200 (:status (get-edn "/sys/health" (bearer "wrong-token"))))))
      (testing "all protected endpoints reject a missing token with 401"
        (doseq [{:keys [method path body]} (map (fn [[method path body]]
                                                  {:method method :path path :body body})
                                                (protected-endpoints))]
          (assert-unauthorized (call-endpoint {:method method :path path :body body} nil)
                               :missing-token)))
      (testing "query parameter tokens are never accepted"
        (let [path (str "/sys/whoami?token=" (URLEncoder/encode read-token "UTF-8"))]
          (assert-unauthorized (get-edn path nil) :missing-token)))
      (testing "Bearer scheme spelling is case-insensitive"
        (let [response (get-edn "/sys/whoami" (str "bEaReR " read-token))]
          (is (= 200 (:status response)))
          (is (match? {:ok true
                       :data {:auth/mode :enabled
                              :token/id "read"
                              :token/role :read}}
                      (parse-edn response)))))
      (testing "an invalid bearer token is 401"
        (assert-unauthorized (get-edn "/sys/whoami" (bearer "wrong-token"))
                             :invalid-token)
        (assert-unauthorized (get-edn "/sys/whoami" "Basic abcdef")
                             :invalid-token))
      (testing "append can whoami and write immutable logs but not admin state"
        (let [whoami (get-edn "/sys/whoami" (bearer append-token))
              append-response (post-edn "/cmd/log"
                                        {:log/body "append 토큰 기록"
                                         :log/tz "Asia/Seoul"}
                                        (bearer append-token))
              batch-response (post-edn "/cmd/logs"
                                       [{:log/body "append 배치 기록"
                                         :log/tz "Asia/Seoul"}]
                                       (bearer append-token))]
          (is (= 200 (:status whoami)))
          (is (match? {:ok true
                       :data {:auth/mode :enabled
                              :token/id "append"
                              :token/role :append}}
                      (parse-edn whoami)))
          (is (not (token-leak? (:body whoami))))
          (is (= 201 (:status append-response)))
          (is (match? {:ok true :data {:inserted 1 :skipped 0}}
                      (parse-edn append-response)))
          (is (= 201 (:status batch-response)))
          (doseq [[path body] [["/sys/stats" nil]
                               ["/q/today" nil]
                               ["/q/day/2026-12-21" nil]
                               ["/q/logs" nil]
                               ["/q/props" nil]]]
            (assert-forbidden (if body
                                (post-edn path body (bearer append-token))
                                (get-edn path (bearer append-token)))
                              :read :append))
          (assert-forbidden (post-edn "/cmd/day-focus"
                                      {:day/key "2026-12-21" :day/focus "거부"}
                                      (bearer append-token))
                            :admin :append)))
      (testing "read can query and see the append token's record but cannot write"
        (let [whoami (get-edn "/sys/whoami" (bearer read-token))
              logs (get-edn "/q/logs" (bearer read-token))]
          (is (= 200 (:status whoami)))
          (is (match? {:ok true
                       :data {:auth/mode :enabled
                              :token/id "read"
                              :token/role :read}}
                      (parse-edn whoami)))
          (is (not (token-leak? (:body whoami))))
          (is (= 200 (:status (get-edn "/sys/stats" (bearer read-token)))))
          (doseq [path ["/q/today" "/q/day/2026-12-21" "/q/props"]]
            (is (= 200 (:status (get-edn path (bearer read-token))))))
          (is (= 200 (:status logs)))
          (is (some #(= "append 토큰 기록" (:log/body %))
                    (:data (parse-edn logs))))
          (assert-forbidden (post-edn "/cmd/log"
                                      {:log/body "read 거부"}
                                      (bearer read-token))
                            :append :read)
          (assert-forbidden (post-edn "/cmd/logs"
                                      [{:log/body "read 거부"}]
                                      (bearer read-token))
                            :append :read)
          (assert-forbidden (post-edn "/cmd/day-focus"
                                      {:day/key "2026-12-21" :day/focus "거부"}
                                      (bearer read-token))
                            :admin :read)))
      (testing "admin can access every endpoint"
        (let [whoami (get-edn "/sys/whoami" (bearer admin-token))]
          (is (= 200 (:status whoami)))
          (is (match? {:ok true
                       :data {:auth/mode :enabled
                              :token/id "admin"
                              :token/role :admin}}
                      (parse-edn whoami)))
          (is (not (token-leak? (:body whoami)))))
        (doseq [path ["/sys/health" "/sys/stats" "/q/today"
                      "/q/day/2026-12-21" "/q/logs" "/q/props"]]
          (is (= 200 (:status (get-edn path (bearer admin-token))))))
        (is (= 201 (:status (post-edn "/cmd/log"
                                      {:log/body "admin 기록"}
                                      (bearer admin-token)))))
        (is (= 201 (:status (post-edn "/cmd/logs"
                                      [{:log/body "admin 배치 기록"}]
                                      (bearer admin-token)))))
        (is (= 200 (:status (post-edn "/cmd/day-focus"
                                      {:day/key "2026-12-21"
                                       :day/focus "admin 확인"}
                                      (bearer admin-token)))))))))

(deftest export-is-admin-only-test
  (with-server (token-config)
    (fn []
      (assert-forbidden (get-edn "/sys/export" (bearer read-token)) :admin :read)
      (assert-forbidden (get-edn "/sys/export" (bearer append-token)) :admin :append)
      (let [response (get-edn "/sys/export" (bearer admin-token))]
        (is (= 200 (:status response)))
        (is (match? {:ok true
                     :data {:version 1 :exported-at inst? :logs [] :days []}
                     :meta {:tx-id int?}}
                    (parse-edn response)))))))

(deftest anchor-endpoint-role-matrix-test
  (with-server (token-config)
    (fn []
      (let [create (fn [body]
                     (let [response (post-edn "/cmd/anchor" body (bearer admin-token))
                           parsed (parse-edn response)]
                       (is (= 201 (:status response)))
                       {:id (get-in parsed [:data :anchor/id])}))
            anchor (create {:desigs [{:desig/scheme "handle"
                                      :desig/value "@role-anchor"}]})
            merge-target (create {:desigs [{:desig/scheme "handle"
                                            :desig/value "@role-merge"}]})
            source (create {:desigs [{:desig/scheme "handle"
                                      :desig/value "@role-source"}
                                     {:desig/scheme "handle"
                                      :desig/value "@role-source-2"}]})
            source-desigs (-> (get-edn (str "/q/anchors/" (:id source))
                                       (bearer admin-token))
                              parse-edn
                              :data
                              :desigs)
            retire-id (:desig/id (first source-desigs))
            primary-id (:desig/id (second source-desigs))]
        (is (= 2 (count source-desigs)))
        (testing "read and admin can query new read endpoints; append cannot"
          (doseq [path ["/q/resolve?sign=@role-anchor"
                        "/q/anchors"
                        (str "/q/anchors/" (:id anchor))
                        "/q/refs?sign=@role-anchor"]]
            (is (= 200 (:status (get-edn path (bearer read-token)))) path)
            (is (= 200 (:status (get-edn path (bearer admin-token)))) path)
            (assert-forbidden (get-edn path (bearer append-token))
                              :read :append)))
        (testing "admin commands reject read and append tokens"
          (doseq [[path body] [["/cmd/anchor"
                                {:desigs [{:desig/scheme "handle"
                                           :desig/value "@role-forbidden"}]}]
                               ["/cmd/anchor/archive" {:anchor/id (:id anchor)}]
                               ["/cmd/anchor/unarchive" {:anchor/id (:id anchor)}]
                               ["/cmd/anchor/merge" {:source-id (:id source)
                                                     :target-id (:id merge-target)}]
                               ["/cmd/desig" {:desig/target (:id anchor)
                                              :desig/scheme "handle"
                                              :desig/value "@role-added"}]
                               ["/cmd/desig/retire" {:desig/id retire-id}]
                               ["/cmd/desig/primary" {:desig/id primary-id}]
                               ["/sys/rebuild-mentions" {}]]]
            (assert-forbidden (post-edn path body (bearer read-token))
                              :admin :read)
            (assert-forbidden (post-edn path body (bearer append-token))
                              :admin :append)))
        (testing "admin can execute every admin command"
          (let [add-response (post-edn "/cmd/desig"
                                       {:desig/target (:id source)
                                        :desig/scheme "handle"
                                        :desig/value "@role-added"}
                                       (bearer admin-token))]
            (is (= 201 (:status add-response)))
            (is (= 200 (:status (post-edn "/cmd/desig/primary"
                                          {:desig/id primary-id}
                                          (bearer admin-token)))))
            (is (= 200 (:status (post-edn "/cmd/desig/retire"
                                          {:desig/id retire-id}
                                          (bearer admin-token)))))
            (is (= 200 (:status (post-edn "/cmd/anchor/archive"
                                          {:anchor/id (:id source)}
                                          (bearer admin-token)))))
            (is (= 200 (:status (post-edn "/cmd/anchor/unarchive"
                                          {:anchor/id (:id source)}
                                          (bearer admin-token)))))
            (is (= 200 (:status (post-edn "/cmd/anchor/merge"
                                          {:source-id (:id source)
                                           :target-id (:id merge-target)}
                                          (bearer admin-token)))))
            (is (match? {:ok true
                         :data {:scanned nat-int? :updated nat-int?}
                         :meta {:tx-id int?}}
                        (parse-edn (post-edn "/sys/rebuild-mentions"
                                             {}
                                             (bearer admin-token)))))))
        (testing "admin can create an anchor through the command route"
          (let [response (post-edn "/cmd/anchor" {} (bearer admin-token))]
            (is (= 201 (:status response)))
            (is (uuid? (get-in (parse-edn response) [:data :anchor/id])))))))))

(deftest ttt-endpoint-role-matrix-test
  (with-server (token-config)
    (fn []
      (let [admin (bearer admin-token)
            read-only (bearer read-token)
            append-only (bearer append-token)
            invalid (bearer "wrong-token")
            anchor (post-edn "/cmd/anchor" {} admin)
            target (get-in (parse-edn anchor) [:data :anchor/id])
            commands [["/cmd/ttt/set" {:ttt/target target :ttt/state :active}]
                      ["/cmd/ttt/transition" {:ttt/target target :to :inbox}]
                      ["/cmd/ttt/touch" {:ttt/target target}]
                      ["/sys/ttt/tick" {:dry-run? false :as-of #inst "2020-01-01T00:00:00Z"}]
                      ["/sys/ttt/recompute" {}]]]
        (is (= 201 (:status anchor)))
        (doseq [[path body] commands]
          (testing path
            (assert-unauthorized (post-edn path body nil) :missing-token)
            (assert-unauthorized (post-edn path body invalid) :invalid-token)
            (assert-forbidden (post-edn path body read-only) :admin :read)
            (assert-forbidden (post-edn path body append-only) :admin :append)
            (let [response (post-edn path body admin)]
              (is (= 200 (:status response)))
              (is (true? (:ok (parse-edn response)))))))
        (doseq [path ["/q/horizon" "/q/ttt/queue" (str "/q/ttt/" target)]]
          (testing path
            (assert-unauthorized (get-edn path nil) :missing-token)
            (assert-unauthorized (get-edn path invalid) :invalid-token)
            (assert-forbidden (get-edn path append-only) :read :append)
            (doseq [token [read-only admin]]
              (let [response (get-edn path token)]
                (is (= 200 (:status response)))
                (is (true? (:ok (parse-edn response))))))))
        (testing "the shared middleware authorizes before decoding or validating TTT commands"
          (let [options {:accept "application/json" :content-type "application/json" :body "{"}]
            (doseq [[token status code] [[append-only 403 "qs/unauthorized"]
                                         [admin 400 "qs/invalid-input"]]]
              (let [response (request "POST" "/sys/ttt/tick" (assoc options :authorization token))]
                (is (= status (:status response)))
                (is (str/starts-with? (:content-type response) "application/json"))
                (is (match? {:ok false :error {:code code :details map?}} (parse-json response)))))))))))

(deftest evt-endpoint-role-matrix-test
  (with-server (token-config)
    (fn []
      (let [admin (bearer admin-token)
            read-only (bearer read-token)
            append-only (bearer append-token)
            event-body (fn [summary]
                         {:evt/kind :sim/role-matrix
                          :evt/source "tests"
                          :evt/summary summary})
            created (post-edn "/cmd/evt" (event-body "admin-created") admin)
            event-id (get-in (parse-edn created) [:data :events 0 :evt/id])]
        (is (= 201 (:status created)))
        (is (uuid? event-id))
        (testing "read can list and show events; append is forbidden"
          (doseq [path ["/q/evts" (str "/q/evts/" event-id)]]
            (doseq [token [read-only admin]]
              (is (= 200 (:status (get-edn path token))) path))
            (assert-forbidden (get-edn path append-only) :read :append)))
        (testing "append can append immutable events but cannot pin or GC"
          (doseq [[path body] [["/cmd/evt" (event-body "append-created")]
                               ["/cmd/evts" [(event-body "append-created-batch")]]]]
            (assert-forbidden (post-edn path body read-only) :append :read)
            (let [response (post-edn path body append-only)]
              (is (= 201 (:status response)) path)))
          (doseq [[path body] [["/cmd/evt/pin" {:evt/id event-id :pinned? true}]
                               ["/sys/evt/gc" {}]]]
            (assert-forbidden (post-edn path body read-only) :admin :read)
            (assert-forbidden (post-edn path body append-only) :admin :append)))
        (testing "admin can pin and GC, with fail-safe defaults"
          (let [pinned (post-edn "/cmd/evt/pin" {:evt/id event-id :pinned? true} admin)
                unpinned (post-edn "/cmd/evt/pin" {:evt/id event-id :pinned? false} admin)
                preview (post-edn "/sys/evt/gc" {} admin)]
            (is (= 200 (:status pinned)))
            (is (true? (get-in (parse-edn pinned) [:data :evt/pinned?])))
            (is (= 200 (:status unpinned)))
            (is (false? (get-in (parse-edn unpinned) [:data :evt/pinned?])))
            (is (= 200 (:status preview)))
            (is (= :dry-run (get-in (parse-edn preview) [:data :mode])))))))))

(deftest error-format-test
  (with-server (token-config)
    (fn []
      (testing "authentication and authorization run before decoding the body"
        (let [options {:accept "application/edn"
                       :content-type "application/json"
                       :body "{"}
              post (fn [authorization]
                     (request "POST" "/cmd/log" (assoc options :authorization authorization)))]
          (assert-unauthorized (post nil) :missing-token)
          (assert-unauthorized (post (bearer "wrong-token")) :invalid-token)
          (assert-forbidden (post (bearer read-token)) :append :read)
          (let [response (post (bearer append-token))]
            (is (= 400 (:status response)))
            (is (= :qs/invalid-input (get-in (parse-edn response) [:error :code]))))))
      (testing "401 is an EDN error envelope with WWW-Authenticate"
        (let [response (get-edn "/sys/whoami" nil)]
          (assert-unauthorized response :missing-token)))
      (testing "401 is an error envelope in JSON"
        (let [response (request "GET" "/sys/whoami" {:accept "application/json"})
              body (parse-json response)]
          (is (= 401 (:status response)))
          (is (str/starts-with? (str (:content-type response)) "application/json"))
          (is (= "Bearer realm=\"quicksilver\"" (:www-authenticate response)))
          (is (false? (:ok body)))
          (is (map? (:error body)))
          (is (map? (get-in body [:error :details])))
          (is (not (token-leak? (:body response))))))
      (testing "401 is an error envelope in Transit+JSON"
        (let [response (request "GET" "/sys/whoami"
                                {:accept "application/transit+json"})
              body (parse-transit response)]
          (is (= 401 (:status response)))
          (is (str/starts-with? (str (:content-type response))
                                "application/transit+json"))
          (is (= "Bearer realm=\"quicksilver\"" (:www-authenticate response)))
          (is (false? (:ok body)))
          (is (map? (:error body)))
          (is (not (token-leak? (:body response)))))))))

(deftest integrant-auth-injection-test
  (with-temp-dir
    (fn [dir]
      (let [config (system/integrant-config {:db-path (str dir)
                                             :host "127.0.0.1"
                                             :port 0
                                             :auth (token-config)})
            override {:tokens-edn (pr-str [(first (token-config))])}
            started (ig/init (assoc-in config [:qs.server/handler :auth] override))]
        (try
          (binding [*base-url* (str "http://127.0.0.1:" (system/bound-port started))]
            (let [whoami (get-edn "/sys/whoami" (bearer read-token))]
              (is (= 200 (:status whoami)))
              (is (= {:auth/mode :enabled :token/id "read" :token/role :read}
                     (:data (parse-edn whoami)))))
            (assert-unauthorized (get-edn "/sys/whoami" (bearer admin-token)) :invalid-token))
          (finally
            (system/stop! started)))))))

(deftest disabled-whoami-test
  (with-server nil
    (fn []
      (testing "disabled development mode remains unauthenticated"
        (let [health (get-edn "/sys/health" nil)
              whoami (get-edn "/sys/whoami" nil)
              append (post-edn "/cmd/log" {:log/body "disabled 기록"} nil)]
          (is (= 200 (:status health)))
          (is (match? {:ok true :data {:status :ok :auth/mode :disabled}}
                      (parse-edn health)))
          (is (= 200 (:status whoami)))
          (is (match? {:ok true
                       :data {:auth/mode :disabled
                              :token/id nil
                              :token/role nil}}
                      (parse-edn whoami)))
          (is (= 201 (:status append)))
          (is (= 200 (:status (get-edn "/sys/stats" nil)))))))))

(deftest token-generation-test
  (testing "generated secrets are 256-bit URL-safe opaque tokens"
    (let [secrets (repeatedly 64 auth/generate-token-secret)]
      (is (every? #(re-matches #"qs_[A-Za-z0-9_-]{43}" %) secrets))
      (is (= 64 (count (set secrets))))))
  (testing "hashed entries authenticate with their raw secret"
    (let [{secret :token/secret entry :entry}
          (auth/make-hashed-token-entry "generated-admin" :admin)
          runtime (auth/resolve-runtime {} [entry])
          handler ((auth/wrap-role runtime :admin) (fn [_] {:status 200}))]
      (is (re-matches #"^qs_[A-Za-z0-9_-]{43}$" secret))
      (is (= #{:token/id :token/role :token/sha256} (set (keys entry))))
      (is (= "generated-admin" (:token/id entry)))
      (is (= :admin (:token/role entry)))
      (is (re-matches #"^[0-9a-f]{64}$" (:token/sha256 entry)))
      (is (= 200 (:status (handler {:headers {"authorization" (str "Bearer " secret)}}))))
      (is (= 401 (:status (handler {:headers {"authorization" (str "Bearer "
                                                                   (auth/generate-token-secret))}}))))))
  (testing "id, role, and supplied secret are validated"
    (is (= (sha256-hex "supplied-secret")
           (:token/sha256 (:entry (auth/make-hashed-token-entry "fixed" :read "supplied-secret")))))
    (doseq [args [[" " :read] ["id" :write] ["id" :read " "]]]
      (is (thrown-with-msg? clojure.lang.ExceptionInfo #"valid"
                            (apply auth/make-hashed-token-entry args))))))

(deftest system-stop-is-idempotent-test
  (with-temp-dir
    (fn [dir]
      (let [config {:db-path (str dir)
                    :host "127.0.0.1"
                    :port 0}
            started (system/start! config)]
        (try
          (is (nil? (system/stop! started)))
          (is (nil? (system/stop! started)))
          (let [reopened (system/start! config)]
            (try
              (is (pos? (system/bound-port reopened)))
              (finally
                (system/stop! reopened))))
          (finally
            (system/stop! started)))))))
