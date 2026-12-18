(ns qs.host.revision.git
  "Narrow, shell-free Git process adapter. All revision commands go through
  here so the store never builds a command string from user input."
  (:require [clojure.string :as str]
            [promesa.core :as p]
            ["node:child_process" :as child]))

(def ^:private max-output-bytes (* 16 1024 1024))
(def ^:private default-timeout-ms 60000)
(def ^:private available (atom nil))
(def ^:private version (atom nil))

(defn- null-device []
  (if (= "win32" (.-platform js/process)) "NUL" "/dev/null"))

(defn- base-env []
  (let [env (js/Object.assign #js {} (.-env js/process))]
    (aset env "GIT_TERMINAL_PROMPT" "0")
    (aset env "GIT_CONFIG_NOSYSTEM" "1")
    (aset env "GIT_CONFIG_GLOBAL" (null-device))
    (aset env "LC_ALL" "C")
    (aset env "LANG" "C")
    env))

(defn run!
  "Runs git. `git-dir` may be nil for commands like `--version` or `init`.
  Returns {:code :stdout Buffer :stderr string}. Rejects on a disallowed exit,
  a timeout, an output overflow, or a spawn error."
  ([git-dir args] (run! git-dir args {}))
  ([git-dir args {:keys [cwd env stdin timeout-ms max-output allow-exit]
                  :or {timeout-ms default-timeout-ms
                       max-output max-output-bytes
                       allow-exit #{0}}}]
   (p/create
    (fn [resolve reject]
      (let [argv (clj->js (into (if git-dir ["--git-dir" git-dir] []) args))
            child-env (js/Object.assign (base-env) (clj->js (or env {})))
            child (child/spawn "git" argv
                               #js {:cwd (or cwd (js/process.cwd))
                                    :env child-env
                                    :stdio #js ["pipe" "pipe" "pipe"]})
            stdout (atom [])
            stderr (atom [])
            total (atom 0)
            settled (atom false)
            finish (fn [f value]
                     (when-not @settled
                       (reset! settled true)
                       (f value)))
            timer (js/setTimeout
                   (fn []
                     (.kill child "SIGKILL")
                     (finish reject (ex-info "git operation timed out"
                                             {:code :git-timeout :timeout-ms timeout-ms})))
                   timeout-ms)]
        (.on child "error"
             (fn [error]
               (js/clearTimeout timer)
               (finish reject error)))
        (.on (.-stdout child) "data"
             (fn [chunk]
               (swap! total + (.-length chunk))
               (if (> @total max-output)
                 (do
                   (.kill child "SIGKILL")
                   (finish reject (ex-info "git output exceeded the limit"
                                           {:code :git-output-limit :max-output max-output})))
                 (swap! stdout conj chunk))))
        (.on (.-stderr child) "data" (fn [chunk] (swap! stderr conj chunk)))
        (.on child "close"
             (fn [code signal]
               (js/clearTimeout timer)
               (let [out (js/Buffer.concat (clj->js @stdout))
                     err (.toString (js/Buffer.concat (clj->js @stderr)) "utf8")]
                 (if (contains? allow-exit code)
                   (finish resolve {:code code :stdout out :stderr err :signal signal})
                   (finish reject (ex-info (str "git failed: " (str/trim err))
                                           {:code :git-failed
                                            :exit code
                                            :signal signal
                                            :stderr err}))))))
        (try
          (if (some? stdin)
            (do (.write (.-stdin child) stdin)
                (.end (.-stdin child)))
            (.end (.-stdin child)))
          (catch :default error
            (.kill child "SIGKILL")
            (finish reject error))))))))

(defn available?
  "Cached probe. The revision layer is disabled, not broken, without Git."
  []
  (if (some? @available)
    (p/resolved @available)
    (-> (run! nil ["--version"] {})
        (.then (fn [result]
                 (reset! version (str/trim (str (:stdout result))))
                 (reset! available true)))
        (.catch (fn [_]
                  (reset! available false))))))

(defn git-version []
  (p/let [_ (available?)]
    @version))

(defn object-format [git-dir]
  (p/let [result (run! git-dir ["rev-parse" "--show-object-format"] {})]
    (str/trim (str (:stdout result)))))

(defn init-bare!
  "Creates a bare SHA-1 shadow repository and points HEAD at refs/heads/main.
  Older Git versions without --object-format fall back to the default repo."
  [git-dir]
  (p/let [_ (-> (run! nil ["init" "--bare" "--object-format=sha1" git-dir] {})
                (.catch (fn [_]
                          (run! nil ["init" "--bare" git-dir] {}))))
          _ (run! git-dir ["symbolic-ref" "HEAD" "refs/heads/main"] {})
          _ (run! git-dir ["config" "gc.auto" "0"] {})]
    git-dir))
