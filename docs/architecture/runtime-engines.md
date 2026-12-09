---
author: deepseek
status: adapter decision
date: 2026-12-09
---
# Runtime engines and UI dispatch

`qs-runtime` owns the application port. Engines are adapters; the product bundle chooses one. This is a package/bundle choice, not a per-page UI mode.

## Nexus

`no.cjohansen/nexus` is an MIT, zero-dependency Clojure/ClojureScript action dispatch library designed for Replicant. It is a candidate for the UI-local event/action/effect layer. It fits the existing Replicant event data and should be introduced behind a small runtime adapter so the DOM renderer and the product command boundary remain independent.

Current status: **adapter candidate**, not yet a production dependency. Before adoption, the bundle must demonstrate one dispatch, one render, nested effects, teardown and a two-context isolation test on the actual browser host.

## re-frame2

`day8/re-frame2` is a pre-alpha framework whose source is public but whose coordinated Maven set is not yet published as a stable Clojars release. The source declares `0.0.1.alpha` and publishes twelve coordinates as one lockstep set. It cannot be silently added as if it were a stable package.

Current status: **candidate bundle, deferred**. The QS repository must not vendor a pre-alpha framework or depend on an unpublished artifact merely to make the tree look complete. A future re-frame2 bundle must pin the exact coordinated version/source, verify the nbb/browser host, and pass lifecycle, two-frame, late-callback and cleanup tests. If those gates fail, the current runtime port remains authoritative.

## Adapter contract

```clojure
{:runtime/start   (fn [system dispatch-data] ...)
 :runtime/dispatch (fn [app actions] ...)
 :runtime/snapshot (fn [app] ...)
 :runtime/stop    (fn [app] ...)}
```

The product bundle binds one adapter. UI widgets may own DOM-local state; a widget engine may not become a second canonical store for PIM/Task data. Nexus and re-frame2 must not both own the same application state.
