---
author: deepseek
status: current branch inventory
date: 2026-12-09
human_read_pct: null
---
# Current inventory

Baseline: `97be4df` (verified `main` at branch creation). The branch has one product Workbench. There is no `legacy`, `declarative`, or `headless` user UI mode; `headless` is only a host profile, no `ui-mode.mjs`, no `.qs-ui-mode`, and no `client/` or `ui-runtime/` directory.

## Runtime topology

```text
DSH index.js / apps/qs/dev.mjs
  → apps/qs/boot.mjs
      → packages/qs-core, qs-runtime, qs-host, qs-pim
      → apps/qs/server.bundle.edn + profiles/web.edn, headless.edn
  → product UI: apps/qs/public + packages/qs-ui + Nexus adapter
  → PIM/spaces: packages/qs-pim + v1 files under the configured root
  → CLI/MCP: packages/qs → /v1 EDN
```

## Ownership

| Location | Role |
| --- | --- |
| `packages/qs-core/src/qs/core/` | Pure registry/definition contracts |
| `packages/qs-runtime/src/qs/runtime/` | Application lifecycle, command invocation, runtime port; `nexus.cljs` adapter |
| `packages/qs-base/src/qs/` | Generic space/page model and standard command metadata |
| `packages/qs-host/src/qs/` | Node HTTP/fs/auth/config/discovery/compatibility manifests |
| `packages/qs-ui/src/qs/ui/` | Compiler, renderer adapters, design resources |
| `packages/qs-pim/src/qs/` | PIM records, preview/commit, managed Task domain |
| `apps/qs/` | Single product app: host, browser build, lab dev surface, browser tests |
| `profiles/` | Host profiles (`web`, `headless`) |
| `apps/qs/workbench.bundle.edn` | Surface composition manifest |
| `apps/qs/lab/lab.bundle.edn` | Experimental composition manifest |
| `bundles/qs-{base,pim,ui,objects}/` | Bundle manifests and provider/feature maps |
| `bundles/qs-runtime-nexus/` | Active Nexus adapter manifest |
| `bundles/qs-runtime-reframe2/` | Pinned candidate manifest; not active |
| `plugins/qs-workbench/` | Product Workbench plugin: `features/`, `src/` palette engine |
| `plugins/qs-objects/` | Objects domain plugin |
| `packages/qs/` | Public CLI/MCP package (separate distribution) |
| `assets/brand/qs/` | Supplied icon masters and native/platform variants; `public/pwa` is the served web subset |

## Verification (current branch)

| Command | Result |
| --- | --- |
| `npm run test:contracts` | 10/10 pass |
| `node test/integration/server-smoke.mjs` | 80 checks pass (including PWA manifest/sw/icons) |
| `npm --prefix apps/qs test` | 21 tests / 185 assertions |
| `npm --prefix apps/qs run test:browser:built` | 27 browser tests pass; PWA service worker registers; command palette rows show namespace/name and runtime keybindings; Ctrl+Enter keybinding capture works; titlebar command-palette button works; mobile QS toggle, floating command nav, drawer-footer space/settings, objects/page sheets and real-touch edge swipes are covered; product artifact has no lab markers |
| `npm --prefix packages/qs test` | 11/11 unit tests |
| `node --test packages/qs/test/journal-v1.mjs` | 1 real loopback v1 integration pass |
| clean package boot | pass: 156-file tarball; headless UI 404; web index/JS/API, manifest/sw, favicons and light/dark PWA icons 200 |

See the [code-verified namespace inventory](platform-api.md) for the API boundaries. The single-app/profile migration is complete; the PIM package-to-flat-plugin migration remains (see [composition model](composition-model.md)). The browser bundle uses Nexus `2026.08.1` for declarative action dispatch. re-frame2 remains a pinned source candidate (`a76a8945…`, `0.0.1.alpha`) and is not an active dependency.

## Preserved contracts

- `/api` command IDs/effects, `/v1` EDN API, `spaces.edn`, Markdown page paths, PIM state/commit/receipt formats, and CLI/MCP package boundaries.
- The [human-owned UX body](../approved/ux.md) and approvals are unchanged. [Desktop/mobile reading sheets](../ui/ux/components.md) are descriptive.
- Operational vaults and the DSH profile were not used or modified.
