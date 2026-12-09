---
author: deepseek
status: composition
date: 2026-12-09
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
| `bundles/qs-workbench` | Product browser build: Shadow config, HTML/CSS, controller, Task Inspector and bundle tests |
| `bundles/qs-server` | Node composition root: listener, profile selection, trusted bindings, headless/server tests |
| `bundles/qs-lab` | Experimental Replicant/Zag app; dev bundle, not a product mode |

## Profiles

The current `bundles/qs-server/bundle.edn` profile data is being moved to `profiles/`; until then it exposes:

```edn
{:profiles {"server"    {:bundles ["qs-pim"]}
            "workbench" {:bundles ["qs-ui"] :default-features ["objects-inbox"]}}}
```

- `server` starts the data/API host without browser sources or browser assets. This is a deployment bundle for tests and non-UI clients.
- `workbench` starts the one product UI. There is no `legacy`/`declarative`/`headless` switch and no `.qs-ui-mode` file.
- The DSH row and `bundles/qs-server/dev.mjs` default to `workbench`.
- `QS_PROFILE=server` is a developer/test composition selector, not a user-facing UI mode.

## Workbench feature plugin

`bundles/qs-workbench` is the product UI build and server assembly. Its declarations are one plugin:

| Plugin | Features |
| --- | --- |
| `plugins/qs-workbench` | shell, explorer, editor, dock, palette, page-picker, form, input-prefixes, mobile |
| `plugins/qs-objects` | objects |

The old split directories (`workbench-shell`, `workbench-explorer`, `workbench-editor`, `workbench-dock`, `workbench-command-palette`, `workbench-palette`, `qs-mobile`) are removed. Existing view/command IDs, placements, order and config provenance are preserved.

The pure command-palette engine is `plugins/qs-workbench/src/qs/workbench_palette.cljc`; its feature declaration is `features/palette.cljc`. The browser adapter remains in `bundles/qs-workbench`.

## Selection rules

1. A profile selects bundles; a bundle selects plugins/features.
2. A feature is additive and may be disabled by profile/config; it does not change the UI host.
3. A data-only plugin is read without evaluating code. Only explicitly trusted modules are bound.
4. Failure during activation releases owned resources in reverse order and leaves the previous composition intact.
