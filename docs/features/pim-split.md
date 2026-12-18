---
author: deepseek
status: migration plan
date: 2026-12-10
human_read_pct: null
---
# PIM split

PIM is the personal/tenant layer. The target is not a single `packages/qs-pim`; it is flat plugins plus a composing `bundles/qs-pim`. This document fixes the **intended** split and the gates. The generic space/page model has moved to `qs-base`; the remaining PIM package still contains records/tasks and the host boundary.

## Target

```text
packages/qs-base/          ; generic space identity/registry
plugins/qs-pages/          ; page files, explorer tree, page operations
plugins/qs-records/        ; vocabulary, records, preview/commit, blobs, query
plugins/qs-tasks/          ; task rules and task commands
plugins/qs-calendar/       ; calendar/time surface and date-oriented commands
bundles/qs-pim/            ; ordered composition/defaults for the personal bundle
```

Keep the plugin tree flat initially. Do not introduce `plugins/<domain>/...` until the flat set becomes hard to navigate. A plugin is an identity/lifecycle unit; features are additive capabilities inside it.

`qs-spaces` is intentionally not a plugin: the generic space model belongs in `packages/qs-base`. Page walk/tree operations that depend on page frontmatter may move into `plugins/qs-pages`.

## Current mapping

| Current | Target |
| --- | --- |
| `packages/qs-pim/src/qs/spaces.cljs` | **done**: moved to `packages/qs-base/src/qs/spaces.cljs`; later split page-only operations into `qs-pages` if needed |
| `packages/qs-pim/src/qs/pim/page.cljc` | **done**: moved to `packages/qs-base/src/qs/page.cljc` as page-format helper |
| `packages/qs-pim/src/qs/pim/task.cljc` | `qs-tasks` |
| task branches in `pim.cljs` | `qs-tasks` |
| vocabulary/records/preview/commit/receipt/blob/query in `pim.cljs` | `qs-records` |
| date/time-specific projections | `qs-calendar` |
| `bundles/qs-pim/bundle.edn` | composes the plugins and supplies defaults |
| `packages/qs-pim` | removed at the end |

## Mandatory gate: host boundary

The current host imports PIM directly:

- `packages/qs-host/src/qs/api.cljs` requires `qs.pim`
- `apps/qs/src/qs/main.cljs` requires `qs.spaces`
- `apps/qs/src/qs/workbench.cljs` and commands require `qs.spaces`
- CLI journal follows PIM semantics

Before removing `packages/qs-pim`:

1. **Done:** move generic spaces into `packages/qs-base`.
2. Define a trusted plugin contribution or explicit service binding for PIM routes and commands.
3. Make the host mount the existing v1 routes from the selected composition, not import `qs.pim`.
4. Keep Workbench on generic space/base APIs and the existing command/data routes.
5. **Already the boundary:** CLI/MCP use `/v1`/HTTP; keep this contract as implementations move.

A plugin that is not selected must contribute no routes, commands, state or startup effects.

## Migration order

1. **Spaces** — completed: `spaces.cljs` and the page-format helper live in `qs-base`; page-only operations may move to `qs-pages` later.
2. **Pages** — create `plugins/qs-pages`, move page/frontmatter/tree/CRUD commands.
3. **Records** — create `plugins/qs-records`, move vocabulary/preview/commit/receipt/blob/query.
4. **Tasks** — create `plugins/qs-tasks`, move task rules and commands.
5. **Calendar** — create `plugins/qs-calendar`; add only after the page/record APIs settle.
6. **Bundle** — make `bundles/qs-pim` require/select the plugins and define defaults.
7. **Removal** — delete `packages/qs-pim` and its source path only after all gates pass.

At each step keep:

- `/v1` EDN payloads and routes
- command IDs/effects
- page paths/frontmatter
- PIM state/commit/receipt/blob formats
- task lineage and revision rules

## Composition

`bundles/qs-pim` is a layer, not a package. It may override plugin defaults; it must not deep-merge configurations by default. Use whole-config replacement and explicit defaults per plugin, matching [composition model](../architecture/composition-model.md).

- PIM bundle requires `qs-base`.
- Pages/records/tasks/calendar may be selected independently where the feature set allows.
- A **personal space composition** may select the full PIM bundle; a specialized pack may select a subset. `web`/`headless` remain host profiles, not personal/team space types.
- A space template selects the bundle/pack; it does not start another app.

## Tests

- existing v1 contracts and page-operation tests
- task derive/complete tests
- bundle composition: selecting/omitting `qs-pim` removes PIM routes/commands/state
- host import boundary test: host packages must not import PIM plugins
- browser tests: workbench loads with PIM and without optional PIM features

## Related

- [Composition model](../architecture/composition-model.md)
- [Packages](../architecture/packages.md)
- [Bundles](../architecture/bundles.md)
- [Refactor map](../architecture/refactor-map.md)
