(ns quicksilver.web.pwa
  "PWA installation surfaces. The service worker caches only the static shell;
  all /sys, /q, and /cmd traffic stays network-only and is never cached.")

(defn register!
  "Register the generated service worker on secure contexts and localhost.
  Failures are non-fatal: the workbench remains usable online, but the host
  receives the failure so it can show an explicit notice."
  [& [on-failure]]
  (when (and (exists? js/navigator.serviceWorker)
             (true? (.-isSecureContext js/window)))
    (-> (.register js/navigator.serviceWorker "/sw.js"
                   #js {:scope "/" :updateViaCache "none"})
        (.catch (fn [_]
                  (when (fn? on-failure)
                    (on-failure)))))))
