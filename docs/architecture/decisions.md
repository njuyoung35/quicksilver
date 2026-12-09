---
author: deepseek
status: branch decision ledger
date: 2026-12-09
---
# Substrate v1 decision ledger

This is a branch work record, not a replacement for the approved [ADR](../adr.md) history. `main`'s ADRs remain valid until a change is reviewed and merged. Each item separates observed evidence from the direction proposed here.

| Decision | Status | Evidence / scope |
| --- | --- | --- |
| **R01 branch and profiles** | accepted for branch | Work starts from `97be4df` in a separate worktree. `headless` loads no browser source or assets; `legacy` and `declarative` preserve the current UI routes. The repository default remains `legacy` until a release gate says otherwise. |
| **R02 definition ownership** | accepted for this slice | Legacy `plugin.edn` declarations are read into a validated snapshot. `bundles/server.edn` selects standard plugins/features; `core` owns only contribution-point validation, not a universal plugin registry. A data-only plugin is read but never evaluated. |
| **R03 memory and identity** | partially implemented | PIM files remain the authoritative record store. A committed space ID wins over later model-page IDs; a mismatch is diagnosed as `:space/identity-conflict` without rewriting data. DataScript and index rebuilds are not introduced. |
| **R04 operations** | accepted for this slice | Existing command IDs and `/api` wire effects remain; browser commands now use an application-scoped command runtime. `/v1` preview/commit stays the durable PIM path. Task outcomes are not equated with view effects. |
| **R05 runtime engine** | deferred, not adopted | The current Atom/Replicant dispatcher remains. re-frame2 and Nexus are not dependencies in this branch. Before adoption, run the same synthetic delayed-save/two-context/teardown scenarios on the actual host; the test must show less lifecycle/correlation code and complete cleanup. |
| **R06 statecharts** | direction retained, not adopted | User-defined process machines remain a target for real user processes, but the first Task is a small server-owned transition. Any adapter spike must run in the nbb/Node host, with deterministic guards/transitions, working-memory ownership, restart behavior, and no duplicate durable truth. |
| **R07 resources** | accepted for this slice | Product seed and design inputs moved to `plugins/ui`; lab fixtures moved to `apps/lab`; generated product assets are ignored but included in a built package. Source blobs were checked byte-for-byte during relocation. Operational data was not used. |
| **R08 UI compiler and editor** | retained | `plugins/ui` owns the tested design/compiler and renderer adapters; `apps/workbench` owns product composition; `apps/lab` owns the experimental catalog. CodeMirror, DTCG import, CEM/Web Components, and full user-authored UI plugins are not claimed as implemented. |
| **R09 persistence** | constrained | PIM preview/commit/receipt/revision semantics are preserved. A same-write pending marker prevents a missing receipt from being treated as a safe replay (`:transaction-reconciliation-required`). File writes are not claimed to be multi-file ACID; crash/reconciliation remains explicit. |
| **R10 security** | constrained | v1 scopes and loopback/no-token behavior remain. Browser code does not receive a Bearer token and gets a visible 401/403 path. Only shipped trusted modules are bound; configured plugin roots are declaration-only. This is not a general sandbox for arbitrary user code. |

## Unresolved follow-ups

1. Decide whether the root package's default UI profile becomes declarative and whether `client/` remains a rollback artifact.
2. Add a real crash/failure injection around the PIM state→commit log→receipt sequence and choose WAL/DB only if production data requires it.
3. Compare the runtime engine and statechart candidates on the actual host before adding dependencies.
4. Establish subject/space authorization beyond the current v1 verb scopes and host-level browser boundary.
5. Decide the long-term feature/distribution format; the current `bundles/server.edn` is a small branch composition, not a published registry.
