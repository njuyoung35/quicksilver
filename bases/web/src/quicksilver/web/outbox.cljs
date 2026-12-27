(ns quicksilver.web.outbox
  "Durable per-origin Capture outbox in IndexedDB. API responses and credentials
  are never stored. The JS payload passed to POST is the exact EDN serialized at
  enqueue time so retries keep the same UUID, instant, timezone, body, and props."
  (:require [cljs.reader :as edn]
            [quicksilver.log.api :as log]))

(def ^:private db-name "quicksilver-outbox")
(def ^:private store-name "items")

(defn current-server []
  (.-origin js/window.location))

(defn- db-open! []
  (js/Promise.
   (fn [res rej]
     (let [request (.open js/indexedDB db-name 1)]
       (set! (.-onupgradeneeded request)
             (fn [event]
               (let [db (.-result (.-target event))]
                 (when-not (some #(= store-name %) (array-seq (.-objectStoreNames db)))
                   (.createObjectStore db store-name #js {:keyPath "key"})))))
       (set! (.-onsuccess request) (fn [_] (res (.-result request))))
       (set! (.-onerror request) (fn [_] (rej (.-error request))))))))

(defn- transaction-done! [transaction]
  (js/Promise.
   (fn [res rej]
     (set! (.-oncomplete transaction) (fn [_] (res true)))
     (set! (.-onabort transaction) (fn [_] (rej (.-error transaction))))
     (set! (.-onerror transaction) (fn [_] (rej (.-error transaction)))))))

(defn- record->item [record]
  (let [payload (edn/read-string (aget record "payloadEdn"))
        error (when (aget record "errorEdn")
                (edn/read-string (aget record "errorEdn")))]
    {:outbox/id (:log/id payload)
     :outbox/server (aget record "server")
     :outbox/body (aget record "body")
     :outbox/status (keyword (aget record "status"))
     :outbox/attempts (aget record "attempts")
     :outbox/error error
     :outbox/created-at (js/Date. (aget record "createdAt"))
     :outbox/updated-at (js/Date. (aget record "updatedAt"))
     :outbox/next-attempt-at (when (pos? (aget record "nextAttemptAt"))
                               (js/Date. (aget record "nextAttemptAt")))
     :outbox/day (aget record "day")}))

(defn load-items
  "Load the current server's queue metadata for the product state."
  [server]
  (-> (db-open!)
      (.then (fn [db]
               (js/Promise.
                (fn [res rej]
                  (let [transaction (.transaction db store-name "readonly")
                        store (.objectStore transaction store-name)
                        request (.getAll store)]
                    (set! (.-onsuccess request)
                          (fn [_]
                            (let [records (into []
                                                (filter #(= server (aget % "server")))
                                                (array-seq (.-result request)))]
                              (.close db)
                              (res (mapv record->item records)))))
                    (set! (.-onerror request)
                          (fn [_] (rej (.-error request)))))))))))

(defn load-records
  "Load raw records (including exact payload EDN) for sending. Internal to host."
  [server]
  (-> (db-open!)
      (.then (fn [db]
               (js/Promise.
                (fn [res rej]
                  (let [transaction (.transaction db store-name "readonly")
                        store (.objectStore transaction store-name)
                        request (.getAll store)]
                    (set! (.-onsuccess request)
                          (fn [_]
                            (let [records (into []
                                                (filter #(= server (aget % "server")))
                                                (array-seq (.-result request)))]
                              (.close db)
                              (res (vec records)))))
                    (set! (.-onerror request)
                          (fn [_] (rej (.-error request)))))))))))

(defn enqueue!
  "Persist a frozen payload and resolve only after the transaction completes."
  [server payload]
  (let [id (str (:log/id payload))
        now (js/Date.)
        record #js {:key (str server "|" id)
                    :server server
                    :id id
                    :payloadEdn (pr-str payload)
                    :body (:log/body payload)
                    :status "queued"
                    :attempts 0
                    :errorEdn ""
                    :createdAt (.toISOString now)
                    :updatedAt (.toISOString now)
                    :nextAttemptAt 0
                    :day (log/instant->day (:log/at payload) (:log/tz payload))}]
    (-> (db-open!)
        (.then (fn [db]
                 (let [transaction (.transaction db store-name "readwrite")
                       store (.objectStore transaction store-name)]
                   (.put store record)
                   (-> (transaction-done! transaction)
                       (.then (fn [_]
                                (.close db)
                                (record->item record))))))))))

(defn- update-record! [server id f]
  (let [record-key (str server "|" id)]
    (-> (db-open!)
        (.then (fn [db]
                 (let [transaction (.transaction db store-name "readwrite")
                       store (.objectStore transaction store-name)
                       request (.get store record-key)]
                   (set! (.-onsuccess request)
                         (fn [_]
                           (when-let [record (.-result request)]
                             (f record)
                             (.put store record))))
                   (transaction-done! transaction))))
        (.then (fn [_] nil)))))

(defn mark-sending! [server id]
  (update-record! server id
                  (fn [record]
                    (aset record "status" "sending")
                    (aset record "updatedAt" (.toISOString (js/Date.))))))

(defn mark-failed! [server id status error attempts next-attempt-at]
  (update-record! server id
                  (fn [record]
                    (aset record "status" (name status))
                    (aset record "errorEdn" (str (pr-str error)))
                    (aset record "attempts" attempts)
                    (aset record "updatedAt" (.toISOString (js/Date.)))
                    (aset record "nextAttemptAt"
                          (if next-attempt-at (.getTime next-attempt-at) 0)))))

(defn remove! [server id]
  (-> (db-open!)
      (.then (fn [db]
               (let [transaction (.transaction db store-name "readwrite")
                     store (.objectStore transaction store-name)]
                 (.delete store (str server "|" id))
                 (-> (transaction-done! transaction)
                     (.then (fn [_] (.close db) nil))))))))

(def ^:private channel
  (when (exists? js/BroadcastChannel)
    (try (js/BroadcastChannel. "quicksilver-outbox") (catch :default _ nil))))

(defn subscribe! [callback]
  (when channel
    (set! (.-onmessage channel) callback)))

(defn broadcast! [message]
  (when channel
    (try (.postMessage channel (clj->js message)) (catch :default _ nil))))

(defn with-lock! [f]
  (if (and (exists? js/navigator.locks) (some? (.-locks js/navigator)))
    (.request (.-locks js/navigator)
              (str "quicksilver-outbox-" (current-server))
              #js {:ifAvailable true}
              (fn [lock]
                (if lock
                  (f)
                  (js/Promise.resolve nil))))
    (f)))
