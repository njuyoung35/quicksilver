(ns quicksilver.workbench.api-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [malli.core :as m]
            [quicksilver.workbench.api :as workbench]
            [quicksilver.workbench.schema :as schema]))

(def ^:private state-valid? (m/validator schema/workbench-state))
(def ^:private hiccup-valid? (m/validator workbench/hiccup))

(def ^:private now #inst "2026-12-27T03:00:00Z")
(def ^:private event-id #uuid "019c9000-0000-7000-8000-000000000001")

(defn- apply-patch [state actions]
  (reduce (fn [state action]
            (if (= :state/apply (first action))
              (merge state (second action))
              state))
          state actions))

(defn- effect-actions [actions]
  (remove #(= :state/apply (first %)) actions))

(defn- initial []
  (workbench/initial-state {:mode :capture
                            :theme :dark
                            :zone "Asia/Seoul"
                            :display-zone "Asia/Seoul"
                            :today "2026-12-27"
                            :viewport :desktop
                            :url "http://127.0.0.1:18081"
                            :online? true}))

(deftest initial-state-and-render-are-pure-and-valid-test
  (let [state (initial)
        view (workbench/render state)]
    (is (state-valid? state))
    (is (= 1 (:workbench/version state)))
    (is (= :capture (:mode state)))
    (is (= :dark (:theme state)))
    (is (true? (:ui/sidebar-open? (:ui state))))
    (is (false? (:connection/read-configured? (:connection state))))
    (is (false? (:connection/open? (:connection state))))
    (is (hiccup-valid? view))
    (is (= :div (first view)))
    (is (str/includes? (pr-str view) ":main"))
    (is (str/includes? (pr-str view) "Asia/Seoul"))
    (is (not (str/includes? (pr-str view) "read-token\"")))
    (is (not (str/includes? (pr-str view) "append-token\""))))
  (testing "defaults and desktop/tablet sidebar policy"
    (let [default (workbench/initial-state)
          tablet (workbench/initial-state {:viewport :tablet})
          mobile (workbench/initial-state {:viewport :mobile})]
      (is (= :capture (:mode default)))
      (is (= "UTC" (get-in default [:session :session/zone])))
      (is (false? (get-in tablet [:ui :ui/sidebar-open?])))
      (is (false? (get-in mobile [:ui :ui/sidebar-open?]))))))

(deftest ui-state-actions-preserve-secret-boundary-test
  (let [state (initial)
        configured (workbench/expand state [:connection/configure "read-token-value" "append-token-value"])
        patch (second (first configured))]
    (is (= [:credential/configure
            {:read-token "read-token-value"
             :append-token "append-token-value"}]
           (vec (first (effect-actions configured)))))
    (is (not (str/includes? (pr-str patch) "read-token-value")))
    (is (not (str/includes? (pr-str patch) "append-token-value")))
    (let [checking (apply-patch state configured)
          checked (workbench/expand checking
                                    [:connection/checked
                                     {:connection/health :ok
                                      :connection/auth-mode :enabled
                                      :connection/read-role :read
                                      :connection/append-role :append
                                      :connection/read-configured? true
                                      :connection/append-configured? true
                                      :connection/error nil}])
          ready (apply-patch checking checked)]
      (is (true? (get-in checking [:connection :connection/busy?])))
      (is (false? (get-in ready [:connection :connection/open?])))
      (is (= :read (get-in ready [:connection :connection/read-role])))
      (is (= :append (get-in ready [:connection :connection/append-role])))
      (is (not (str/includes? (pr-str ready) "read-token-value")))
      (is (not (str/includes? (pr-str ready) "append-token-value")))
      (testing "opening and closing the connection dialog only changes UI state"
        (let [opened (apply-patch ready (workbench/expand ready [:ui/open-connection]))]
          (is (true? (get-in opened [:connection :connection/open?])))
          (is (hiccup-valid? (workbench/render opened)))
          (is (str/includes? (pr-str (workbench/render opened)) "event/form.read-token"))))))
  (testing "clear removes memory credential state and requests host clear"
    (let [state (initial)
          actions (workbench/expand state [:connection/clear])]
      (is (= [[:credential/clear]] (vec (effect-actions actions)))))))

(deftest capture-lifecycle-preserves-uuid-draft-and-failure-test
  (let [state (initial)
        typed (apply-patch state (workbench/expand state [:capture/input "first line"]))
        submitting (workbench/expand typed [:capture/submit])
        preparing (apply-patch typed submitting)
        payload {:log/id event-id
                 :log/at now
                 :log/tz "Asia/Seoul"
                 :log/kind :entry
                 :log/body "first line"}
        prepared (workbench/expand preparing [:capture/prepared payload])
        sending (apply-patch preparing prepared)
        acked (apply-patch sending (workbench/expand sending [:capture/ack event-id 1 0]))]
    (is (= [[:capture/prepare {:body "first line"}]] (vec (effect-actions submitting))))
    (is (= :preparing (get-in preparing [:capture :capture/status])))
    (is (= [[:http/append-log payload]] (vec (effect-actions prepared))))
    (is (= payload (get-in sending [:capture :capture/pending])))
    (is (= :sending (get-in sending [:capture :capture/status])))
    (is (= "" (get-in acked [:capture :capture/draft])))
    (is (= :saved (get-in acked [:capture :capture/status])))
    (is (= {:log/id event-id :inserted 1 :skipped 0}
           (get-in acked [:capture :capture/receipt])))
    (testing "editing while pending does not let an older ACK erase the new draft"
      (let [edited (apply-patch sending
                                (workbench/expand sending [:capture/input "new draft"]))
            acked-later (apply-patch edited
                                     (workbench/expand edited [:capture/ack event-id 1 0]))]
        (is (= "new draft" (get-in acked-later [:capture :capture/draft])))
        (is (= :editing (get-in acked-later [:capture :capture/status])))
        (is (nil? (get-in acked-later [:capture :capture/error])))))
    (testing "failure keeps payload and retry reuses the same UUID/at"
      (let [failure {:kind :timeout :message "timeout"}
            failed (apply-patch sending
                                (workbench/expand sending [:capture/fail event-id failure]))
            retried (workbench/expand failed [:capture/retry])]
        (is (= failure (get-in failed [:capture :capture/error])))
        (is (= "first line" (get-in failed [:capture :capture/draft])))
        (is (= payload (get-in failed [:capture :capture/pending])))
        (is (= [[:http/append-log payload]] (vec (effect-actions retried))))
        (is (= :sending (get-in (apply-patch failed retried) [:capture :capture/status])))))
    (testing "a stale ACK is ignored"
      (is (= [] (workbench/expand sending [:capture/ack (random-uuid) 1 0])))
      (is (= [] (workbench/expand sending [:capture/ack event-id 0 0]))))))

(deftest empty-submit-validation-and-busy-submit-are-distinct-test
  (let [state (initial)
        empty-actions (workbench/expand state [:capture/submit])
        blank (apply-patch state empty-actions)
        typed (apply-patch state (workbench/expand state [:capture/input "x"]))
        preparing (apply-patch typed (workbench/expand typed [:capture/submit]))
        busy (workbench/expand preparing [:capture/submit])]
    (is (= 1 (count empty-actions)))
    (is (= [:state/apply] [(ffirst empty-actions)]))
    (is (= :validation (get-in blank [:capture :capture/error :kind])))
    (is (= [] busy))))
