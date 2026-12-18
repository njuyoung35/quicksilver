---
author: deepseek
status: branch decision ledger
date: 2026-12-09
human_read_pct: null
---
# Substrate v1 decisions

This is a current summary, not a replacement for the [ADR ledger and status legend](../adr.md). ADR-0022–0027 record the structural changes.

| Decision | Status | Evidence / scope |
| --- | --- | --- |
| **Single product UI** | accepted | The branch has no `legacy`/`declarative`/`headless` UI mode, no `ui-mode.mjs`/`.qs-ui-mode`, and no `client/` or `ui-runtime/`. The product Workbench is the user surface; `headless` is a host profile for data/API use; `server` is its compatibility alias. |
| **Packages** | accepted | `packages/qs-core`, `qs-runtime`, `qs-base`, `qs-host`, `qs-ui`, `qs-pim` have separate manifests and source ownership. The old `core/`, `runtime/`, `hosts/`, `plugins/pim`, and `plugins/ui` paths were removed. |
| **Bundles** | superseded by ADR-0027 | `bundles/qs-{base,pim,ui,objects}` are composition fragments; the single-app/profile model now targets `apps/qs` and `profiles/`. App source now lives in `apps/qs`; `apps/qs/server.bundle.edn`, `apps/qs/workbench.bundle.edn` and `apps/qs/lab/lab.bundle.edn` are manifests inside the single app. |
| **Workbench feature layout** | adopted (ADR-0026) | `qs-workbench` remains one plugin with shell/explorer/editor/dock/palette and other features. Existing IDs and placement order remain. Further split is a proposal to validate per feature. |
| **Nexus adapter** | active | `no.cjohansen/nexus` `2026.08.1` is used behind `qs.runtime.nexus` for Replicant action dispatch. Product browser tests pass. |
| **re-frame2** | candidate, not active | Source is `day8/re-frame2` at `a76a8945…` with version `0.0.1.alpha`; coordinated Maven coordinates are not a public stable release. No vendoring and no default dependency. |
| **PIM authority** | unchanged | PIM files remain canonical. Task operations use existing preview/commit/receipt semantics; state→commit→receipt is not claimed to be multi-file ACID. |
| **UI resources** | accepted | Product/lab builds are separate. `packages/qs-ui` owns shared compiler/design inputs; `apps/qs` owns the product shell and lab fixtures; bundle manifests select surfaces. |
| **Security** | constrained | v1 scopes and browser host boundary remain. Browser does not receive Bearer credentials; a 401/403 path is shown. Only shipped trusted modules are bound. |

## Open follow-ups

1. Re-run clean package install/boot for product and server profiles after the final layout.
2. Add crash/failure injection at the PIM write/receipt boundary.
3. Prove Nexus lifecycle/teardown and decide the exact adapter boundary; keep re-frame2 inactive until a public pinned release satisfies the same tests.
4. Add subject-to-space authorization; feature selection is not a grant.
5. Decide whether legacy `plugins/hello` and old compatibility `.mod.cljc` syntax should be removed after the manifest migration.
