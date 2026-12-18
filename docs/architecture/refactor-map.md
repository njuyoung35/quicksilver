---
author: deepseek
status: migration ledger
date: 2026-12-09
human_read_pct: null
---
# Substrate v1 refactor map

The branch starts from `97be4df`. It is a branch-level replacement of the product UI and composition, not a runtime UI-mode system. See [packages](packages.md), [bundles](bundles.md) and [runtime engines](../runtime/engines.md).

| Gate | Status | Evidence / remaining scope |
| --- | --- | --- |
| **R0** baseline | pass | Existing legacy/UI tests were reproduced at the baseline before removal. |
| **A1** Journal | pass | CLI Journal writes one PIM capture, preserves source/time/zone, reads/export, and checks receipts on restart. Existing Time Inbox remains separate. |
| **B1** headless composition | pass | `profile=headless` boots from bundle manifests without browser source/assets; `headless.test.mjs` exercises v1/restart. |
| **B2** resources/definitions | pass | Workbench product and lab are separate bundles; lab markers are absent from product output; declarations are validated before binding. |
| **A2** Task + Inspector | pass | Managed Task derive/complete, source lineage, stale/forged rejection, receipt/reconciliation and browser Inspector are covered. |
| **B3** execution/lifecycle | partial | App-owned command runtime, cancellation, reverse cleanup and two-context test exist. Engine-specific crash/dynamic unload recovery remains open. |
| **B4** extension | partial | Explicit bundle/feature selection, data-only plugin reading, trusted module binding and feature-off absence are tested. Dynamic third-party code loading is intentionally absent. |
| **B5** engines/UI | decided | Nexus is active behind `qs.runtime.nexus`. re-frame2 remains a pinned candidate because its coordinated Maven release is not public; no vendoring. See ADR-0024. |
| **R1** package/profile | pass | Clean tarball (156 files) installed in a temporary directory; `headless` served no UI (404); `web` served index/JS/workbench API, manifest, service worker and icons (200). Product assets are included from a built tree; the lab is not packaged. |

## File and data boundaries

- The single app is `apps/qs`; `apps/qs/server.bundle.edn`, `apps/qs/workbench.bundle.edn` and `apps/qs/lab/lab.bundle.edn` are composition manifests, not app source.
- `client/` and `ui-runtime/` are removed. Product and lab sources live under `apps/qs`; their bundle manifests are app-level data.
- The workbench split plugins are consolidated into `plugins/qs-workbench` with shell/explorer/editor/dock/palette/page-picker/form/input-prefixes/mobile features (ADR-0026).
- `module` is no longer a public selection term. Compatibility `.mod.cljc` inputs remain only while existing manifests are migrated.
- User PIM files and the operational monospace vault are not migration targets. No data conversion has been performed.

## Next gates

1. Rebuild and pack the product from a clean tarball after the final path layout.
2. Add a real crash/failure injection around PIM state→commit-log→receipt; choose a WAL/DB only if production data requires it.
3. Verify Nexus adapter lifecycle and teardown in the browser; decide whether re-frame2 has a publishable pinned set before any future bundle activation.
4. Establish subject/space authorization beyond the current v1 verb scopes and host browser boundary.
