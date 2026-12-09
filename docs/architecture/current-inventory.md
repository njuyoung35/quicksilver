---
author: deepseek
status: current branch inventory
date: 2026-12-09
---
# Current inventory

Baseline: `97be4df` (verified `main` at branch creation). The branch has one product Workbench. There is no `legacy`, `declarative`, or `headless` user UI mode, no `ui-mode.mjs`, no `.qs-ui-mode`, and no `client/` or `ui-runtime/` directory.

## Runtime topology

```text
DSH index.js / bundles/qs-server/dev.mjs
  → bundles/qs-server/boot.mjs
      → packages/qs-core, qs-runtime, qs-host, qs-pim
      → bundles/qs-server/bundle.edn (server/workbench profiles)
  → product UI: bundles/qs-workbench/public + packages/qs-ui + Nexus adapter
  → PIM/spaces: packages/qs-pim + v1 files under the configured root
  → CLI/MCP: packages/qs → /v1 EDN
```

## Ownership

| Location | Role |
| --- | --- |
| `packages/qs-core/src/qs/core/` | Pure registry/definition contracts |
| `packages/qs-runtime/src/qs/runtime/` | Application lifecycle, command invocation, runtime port; `nexus.cljs` adapter |
| `packages/qs-base/src/qs/command/` | Standard command metadata |
| `packages/qs-host/src/qs/` | Node HTTP/fs/auth/config/discovery/compatibility manifests |
| `packages/qs-ui/src/qs/ui/` | Compiler, renderer adapters, design resources |
| `packages/qs-pim/src/qs/` | Spaces, PIM, preview/commit, Task domain |
| `bundles/qs-server/` | Composition root, server profile and product profile |
| `bundles/qs-workbench/` | Product UI build, server-side workbench composition, browser tests |
| `bundles/qs-lab/` | Independent experimental UI bundle |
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
| `npm --prefix bundles/qs-workbench test` | 21 tests / 185 assertions |
| `npm --prefix bundles/qs-workbench run test:browser:built` | 27 browser tests pass; PWA service worker registers; command palette rows show namespace/name and runtime keybindings; Ctrl+Enter keybinding capture works; titlebar command-palette button works; mobile QS toggle, floating command nav, drawer-footer space/settings, objects/page sheets and real-touch edge swipes are covered; product artifact has no lab markers |
| `npm --prefix packages/qs test` | 11/11 unit tests |
| `node --test packages/qs/test/journal-v1.mjs` | 1 real loopback v1 integration pass |
| clean package boot | pass: 146-file tarball; server UI 404; workbench index/JS/API, manifest/sw, favicons and light/dark PWA icons 200 |

The composition model in [composition-model.md](composition-model.md) is the target; app/profile/PIM migration is not complete yet. The browser bundle uses Nexus `2026.08.1` for declarative action dispatch. re-frame2 remains a pinned source candidate (`a76a8945…`, `0.0.1.alpha`) and is not an active dependency.

## Preserved contracts

- `/api` command IDs/effects, `/v1` EDN API, `spaces.edn`, Markdown page paths, PIM state/commit/receipt formats, and CLI/MCP package boundaries.
- `docs/approved/ux.md` is human-owned and unchanged.
- Operational vaults and the DSH profile were not used or modified.
