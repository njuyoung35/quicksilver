---
author: deepseek
title: Development
date: 2026-12-09
---
# Development

## Requirements

Node 22+ and npm for the server/CLI. The product Workbench build also needs JDK 21 and Playwright Chromium for browser tests. No JVM Clojure runtime is needed for the server; it runs on nbb.

## Install

```sh
npm install
cd bundles/qs-workbench && npm install
```

The workbench bundle owns its Shadow/Playwright lockfile. The root package owns `nbb` and `markdown-it` and the DSH packaging envelope. npm cache can be workspace-local:

```sh
npm_config_cache="$PWD/.cache/npm" npm install
```

## Build and run

```sh
# product UI
cd bundles/qs-workbench
npm run build:workbench

# product server (default)
cd ../..
node bundles/qs-server/dev.mjs

# or host the built product bundle against a persistent root/manifest
QS_ROOT=/workspace/quicksilver/dev/qs-root \
QS_SPACES=/workspace/quicksilver/spaces.edn \
just host

# data/API server profile (no browser assets)
QS_PROFILE=server QS_ROOT="$PWD/dev/qs-root" node bundles/qs-server/dev.mjs
```

The product server serves `bundles/qs-workbench/public` at `/` and its assets under `/js`, `/ui-base.css`, `/workbench.css`. There is no legacy/declarative UI switch and no `?surface=lab` route. The lab is a separate static bundle:

```sh
cd bundles/qs-workbench
npm run build:lab
npm run preview:lab   # 127.0.0.1:8766
```

## Tests

```sh
npm run test:contracts                    # pure contracts + synthetic server/API
node test/integration/server-smoke.mjs    # real product server/API smoke
npm --prefix bundles/qs-workbench test    # CLJC/CLJS unit tests
npm --prefix bundles/qs-workbench run test:browser:built
npm --prefix packages/qs test             # CLI transport tests
node --test packages/qs/test/journal-v1.mjs
```

`test:browser:built` requires both product and lab releases; run `npm run build` in the bundle first. Product artifact scanning rejects lab-only fixtures.

## Space and root

`spaces.edn` declares spaces for the product server. The server root holds `spaces.json`, `server.json`, `users.json`, `update-check.json`, spaces and search indexes. The default production root is `/var/lib/qs`; development uses `dev/qs-root`. Do not use the personal monospace vault in tests.

## Naming

Use the [glossary](../foundations/glossary.md). Do not introduce `module` as a new user-visible selection unit; add a plugin contribution or bundle feature. Packages own implementation; bundles own composition/profiles; plugins own identity/contributions.
