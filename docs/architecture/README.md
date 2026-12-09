---
author: deepseek
title: Architecture
---
# Architecture

Start with the vocabulary in [foundations/glossary](../foundations/glossary.md), then read:

1. [Packages](packages.md) — `qs-core` → `qs-runtime` → `qs-base` / `qs-host` / `qs-ui` / `qs-pim`.
2. [Bundles and profiles](bundles.md) — `server` and `workbench`; no UI modes; workbench plugins.
3. [Runtime engines](runtime-engines.md) — Nexus/re-frame2 adapter policy.
4. [PWA hosting](pwa.md) — installability, service worker and offline boundary.
4. [Contracts](contracts.md) — external `/api`, `/v1`, command and data compatibility.
5. [Current inventory](current-inventory.md) — observed state and verification commands.
6. [Refactor map](refactor-map.md) — migration ledger and remaining gates.
7. [Decisions](decisions.md) — branch decisions and follow-ups.

The canonical product UX is [approved/ux](../approved/ux.md). The experiment bundle is `bundles/qs-lab`; it is not served by the product server and has no `?surface=lab` switch.
