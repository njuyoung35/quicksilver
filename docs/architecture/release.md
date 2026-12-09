---
author: deepseek
title: Release and packaging
date: 2026-12-09
---
# Release and packaging

The root package is the DSH adapter and product envelope. It includes the server bundle, product Workbench artifact, packages and compatibility plugins; the CLI/MCP package under `packages/qs` is distributed separately.

## Build

```sh
npm ci
cd bundles/qs-workbench && npm ci && npm run build:workbench
```

`bundles/qs-workbench/public` contains authored `index.html`/`workbench.css`/`manifest.webmanifest`/`pwa` icons and generated `js/`/`ui-base.css`/`sw.js`. Generated files are ignored in git but included when packaging from a built tree. The lab is not included in the product package.

## Verify

```sh
npm run test:contracts
node test/integration/server-smoke.mjs
npm --prefix bundles/qs-workbench test
npm --prefix bundles/qs-workbench run test:browser:built
```

Then pack into a temporary directory, install, and start both `server` and `workbench` profiles. A checkout-only test is not a package test. There is no UI mode/fallback: if the product artifact is missing, packaging fails rather than silently serving an old legacy shell.

## Distribution boundaries

- DSH bundle row: root package.
- Product UI: `bundles/qs-workbench`.
- Server-only composition: `bundles/qs-server` + `profile=server`.
- CLI/MCP: `packages/qs`.
- Experimental UI: `bundles/qs-lab` (dev only).

Remote publication, production data migration and DSH profile changes are separate approvals.
