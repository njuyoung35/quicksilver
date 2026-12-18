(ns qs.host.revision.service
  "Managed revision detection for allowlisted Spaces.

  Polling is the reliable detector; fs.watch is only an accelerator. A quiet
  window (30s default) or a maximum interval (5min) turns pending Markdown
  changes into one snapshot. Server-originated page writes are marked so the
  commit can credit Quicksilver instead of External."
  (:require [qs.host.revision.store :as store]
            [qs.spaces :as spaces]
            ["node:crypto" :as crypto]
            ["node:fs" :as fs]))

(def ^:private services (atom {}))
(def ^:private expected-writes (atom {}))
(def ^:private author-quicksilver
  {:name "Quicksilver" :email "quicksilver@quicksilver.local"})
(def ^:private author-external
  {:name "External" :email "external@quicksilver.local"})

(defn- now [] (js/Date.now))

(defn- expected-window [cfg]
  (max 60000 (* 2 (:revision-quiet-ms cfg))))

(defn record-write!
  "Called by server-side page/file commands after a successful local write."
  [space path]
  (when (and (string? space) (string? path))
    (let [cutoff (- (now) 300000)]
      (swap! expected-writes update space
             (fn [entries]
               (assoc (into {} (filter (fn [[_ at]] (>= at cutoff)) (or entries {})))
                      path (now)))))))

(defn- expected? [space paths cfg]
  (let [entries (get @expected-writes space)
        cutoff (- (now) (expected-window cfg))]
    (and (seq paths)
         (every? (fn [path]
                   (when-let [at (get entries path)]
                     (>= at cutoff)))
                 paths))))

(defn- clear-expected! [space paths before]
  (swap! expected-writes update space
         (fn [entries]
           (into {}
                 (remove (fn [[path at]]
                           (and (contains? (set paths) path) (<= at before))))
                 (or entries {})))))

(defn- author-for [space paths cfg]
  (if (expected? space paths cfg) author-quicksilver author-external))

(declare tick-space!)
(declare stop!)

(defn- stop-space! [space]
  (when-let [{:keys [timer watcher]} (get @services space)]
    (js/clearInterval timer)
    (when watcher
      (try (.close watcher) (catch :default _ nil)))
    (swap! services dissoc space)))

(defn- start-space! [cfg space root]
  (stop-space! space)
  (let [state (atom {:space space
                     :root root
                     :cfg cfg
                     :pending nil
                     :committing? false})
        timer (js/setInterval (fn [] (tick-space! space))
                              (:revision-poll-ms cfg))
        watcher (try
                  (fs/watch root #js {:recursive true}
                            (fn [_ _] (tick-space! space)))
                  (catch :default _ nil))]
    (swap! services assoc space {:state state :timer timer :watcher watcher})
    (tick-space! space)))

(defn ensure-space!
  "Starts managed detection only for a managed store; stops it otherwise."
  [cfg space]
  (let [root (spaces/space-root cfg space)]
    (if-not root
      (stop-space! space)
      (if (= :managed (store/mode root))
        (start-space! cfg space root)
        (stop-space! space)))))

(defn start! [cfg]
  (stop!)
  (doseq [space (:revision-spaces cfg)]
    (ensure-space! cfg space)))

(defn stop! []
  (doseq [space (keys @services)]
    (stop-space! space))
  (reset! services {})
  (reset! expected-writes {}))

(defn- mark-pending [state changes]
  (let [at (now)
        paths (set (map :path changes))
        signature (set (map (juxt :path :status :sha) changes))]
    (swap! state update :pending
           (fn [pending]
             (cond
               (nil? pending)
               {:first at :last at :paths paths :signature signature}

               ;; Polling sees the same working changes every tick. Only an
               ;; actual content change extends the quiet window.
               (= signature (:signature pending))
               pending

               :else
               (-> pending
                   (update :paths into paths)
                   (assoc :last at :signature signature)))))))

(defn- should-commit? [state cfg]
  (let [{:keys [pending]} @state
        at (now)]
    (and pending
         (or (>= (- at (:last pending)) (:revision-quiet-ms cfg))
             (>= (- at (:first pending)) (:revision-max-ms cfg))))))

(defn- commit-space! [space state changes]
  (let [{:keys [root cfg]} @state
        paths (mapv :path changes)
        started (now)]
    (swap! state assoc :committing? true)
    (-> (store/snapshot! root
                         {:author (author-for space paths cfg)
                          :operation-id (str (crypto/randomUUID))})
        (.then (fn [_]
                 (clear-expected! space paths started)
                 (when (contains? @services space)
                   (swap! state assoc :pending nil :committing? false))))
        (.catch (fn [error]
                  (when (contains? @services space)
                    (swap! state assoc :committing? false))
                  (.warn js/console
                         (str "qs: managed revision snapshot failed: "
                              (or (ex-message error) error))))))))

(defn- tick-space! [space]
  (when-let [{:keys [state]} (get @services space)]
    (when-not (:committing? @state)
      (-> (store/working-changes (:root @state))
          (.then (fn [changes]
                   (when (contains? @services space)
                     (if (empty? changes)
                       (swap! state assoc :pending nil)
                       (do
                         (mark-pending state changes)
                         (when (should-commit? state (:cfg @state))
                           (commit-space! space state changes)))))))
          (.catch (fn [error]
                    (.warn js/console
                           (str "qs: managed revision scan failed: "
                                (or (ex-message error) error)))))))))
