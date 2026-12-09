---
author: deepseek
title: Architecture
---
# Architecture

Start with the vocabulary in [foundations/glossary](../foundations/glossary.md), then read:

1. [Packages](packages.md) — `qs-core` → `qs-runtime` → `qs-base` / `qs-host` / `qs-ui` / `qs-pim`.
2. [Bundles and profiles](bundles.md) — `web` and `headless` host profiles; no UI modes; plugin/feature selection.
3. [Composition model](composition-model.md) — one app, host profiles, bundle/plugin layers, space packs.
4. [Plugin and feature layout](plugin-features.md) — `plugin.edn`, `features/`, `src/` rules.
5. [Platform API inventory](platform-api.md) — low-level namespaces, functions, contracts and completeness.
6. [PIM split](pim-split.md) — flat pages/records/tasks/calendar plugins and the composing bundle.
7. [Runtime engines](runtime-engines.md) — Nexus/re-frame2 adapter policy.
8. [Command palette](command-palette.md) — plugin layout, matching, keybindings and chords.
9. [PWA hosting](pwa.md) — installability, service worker and offline boundary.
10. [Contracts](contracts.md) — external `/api`, `/v1`, command and data compatibility.
11. [Current inventory](current-inventory.md) — observed state and verification commands.
12. [Refactor map](refactor-map.md) — migration ledger and remaining gates.
13. [Decisions](decisions.md) — branch decisions and follow-ups.

The canonical product UX is [approved/ux](../approved/ux.md). The experiment bundle is `apps/qs/lab/lab.bundle.edn`; it is not served by the product server and has no `?surface=lab` switch.
