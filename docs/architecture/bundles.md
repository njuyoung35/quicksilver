---
author: deepseek
status: composition
date: 2026-12-09
human_read_pct: null
---
# Bundles and profiles

A QS bundle is an ordered composition layer. It selects packages, plugins, providers and features, supplies defaults, and is instantiated by the one product app. It is not a fourth UI mode.

The target model is [composition model](composition-model.md): one `apps/qs`, host profiles (`web`, `headless`), space-selected pack bundles, and `workbench` as a surface bundle. The tree below is the current state during migration.

## Current bundles

| Bundle | Responsibility |
| --- | --- |
| `bundles/qs-base` | Data/server provider selection and standard command contracts |
| `bundles/qs-pim` | `qs-pim` provider and page/record services |
| `bundles/qs-ui` | UI provider, product UI plugins, design/renderer package |
| `bundles/qs-objects` | Optional objects inbox feature |
| `apps/qs/workbench.bundle.edn` | Workbench surface composition |
| `apps/qs/server.bundle.edn` | Composition catalog; host profiles are `profiles/web.edn`/`headless.edn` |
| `apps/qs/lab/lab.bundle.edn` | Experimental lab composition; source lives under `apps/qs/lab` |

## Profiles

Profiles live in `profiles/`:

```text
profiles/web.edn       → bundles ["qs-ui"], default-features ["objects-inbox"]
profiles/headless.edn  → bundles ["qs-pim"]
```

- `web` is the default product UI. There is no `legacy`/`declarative`/`headless` UI switch and no `.qs-ui-mode` file.
- `headless` starts the data/API host without browser sources or browser assets.
- `server` and `workbench` are temporary boot aliases for `headless` and `web`; new code should use the profile filenames.
- `QS_PROFILE=headless` is a developer/test composition selector, not a user-facing UI mode.

## Workbench feature plugin

`apps/qs/workbench.bundle.edn` is the product surface composition; `apps/qs` is the build and server assembly. Its declarations are one plugin:

| Plugin | Features |
| --- | --- |
| `plugins/qs-workbench` | shell, explorer, editor, dock, palette, page-picker, form, input-prefixes, mobile |
| `plugins/qs-objects` | objects |

The old split directories (`workbench-shell`, `workbench-explorer`, `workbench-editor`, `workbench-dock`, `workbench-command-palette`, `workbench-palette`, `qs-mobile`) are removed. Existing view/command IDs, placements, order and config provenance are preserved.

The pure command-palette engine is `plugins/qs-workbench/src/qs/workbench_palette.cljc`; its feature declaration is `features/palette.cljc`. The browser adapter remains in `apps/qs`.

## Selection rules

1. A profile selects bundles; a bundle selects plugins/features.
2. A feature is additive and may be disabled by profile/config; it does not change the UI host.
3. A data-only plugin is read without evaluating code. Only explicitly trusted modules are bound.
4. App initialization failure releases resources owned by that attempt in reverse order. There is no hot composition replacement today.
