---
author: deepseek
status: backlog
date: 2026-12-09
human_read_pct: null
---
# Backlog / TODO

## Mobile

- [ ] **Workbench composition snapshot: save and restore** — requested 2026-12-09.
  - Capture the current workbench view composition: space/page route, active drawer pane, open drawers, inspector/panel state, panel tab, layout widths, theme/density.
  - Define whether a snapshot is local-only (device/browser) or a server-side named snapshot per subject.
  - Restore on demand, including after PWA relaunch/device change; do not snapshot PIM records or write data.
  - Version the snapshot shape and ignore unknown future keys.
  - Add tests for restore after reload, invalid/stale snapshot, and layout state not overwriting a newer page context.
- [ ] Evaluate read-only offline page snapshot for PWA (current PWA caches the shell only; `/api`, `/v1`, `/mcp` remain network-only).
- [ ] Space picker “Manage spaces…” is a disabled placeholder until space administration exists.
- [ ] If the activity rail is reintroduced, set `:drawer :navigation :rail` in the mobile device config and validate the 44px rail + 92% drawer together.
- [ ] Create/Capture use browser prompts for this slice; replace with the command-form sheet when the form flow is mobile-ready.
- [ ] Mobile editor is still a textarea; CodeMirror/mobile formatting toolbar is deferred.
- [ ] Command palette: scope-aware keybinding badges/execution, chord recorder UI, recent/section grouping, and EDN import/export.
- [ ] Composition migration: single `apps/qs`, `profiles/` host profiles, flat PIM plugins (`qs-pages`, `qs-records`, `qs-tasks`, `qs-calendar`), `bundles/qs-pim` composition, bundle defaults/overrides, and metadata/category validation.

## Platform

- [ ] PIM crash/failure injection around state → commit log → receipt; see [refactor map](../architecture/refactor-map.md) M1 gap.
- [ ] Subject/space authorization beyond the current v1 scopes.
- [ ] Re-frame2 remains a pinned candidate, not an active runtime. Do not activate until the coordinated release/host checks pass.
