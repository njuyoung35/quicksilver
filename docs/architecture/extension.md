---
author: deepseek
title: Extension model
date: 2026-12-09
---
# Extension model

The extension boundary is **package → bundle/profile → plugin → feature → contribution/adapter**. `module` is retired as a public selection unit; no new `modules/` directory is created.

## Units

| Unit | Responsibility |
| --- | --- |
| package | Implementation/contracts with an import direction (`qs-core` … `qs-pim`) |
| bundle | Composition of packages/plugins/providers/features |
| profile | Named bundle/feature/binding selection (`server`, `workbench`) |
| plugin | Identity, version, lifecycle, categories/tags and feature map (`plugin.edn`) |
| feature | Additive capability inside a plugin (`features/<id>.{edn,cljc}`) |
| contribution | View/container/command/device/input-prefix definition |
| adapter | Trusted implementation bound by the host (renderer/engine/service) |
| instance | Process-local live object/resource; not serialized as a definition |

## Contribution rules

1. A declaration is read and validated before any trusted implementation is bound.
2. A data-only plugin is never evaluated as code.
3. Only explicitly trusted feature implementations can execute, and only from the shipped plugin root.
4. Duplicate IDs, missing dependencies and unknown containers are diagnosed before activation.
5. Deactivation releases owned resources in reverse order; failed activation leaves the previous composition intact.
6. A feature is additive. If a choice is mutually exclusive at the product level, use a bundle/profile, not a runtime mode.
7. Bundle/plugin `:categories` and `:tags` are discovery metadata in the initial model; `pack`/`surface` are not runtime types yet.

## Workbench features

`plugins/qs-workbench` is one plugin with additive features:

| Feature | Source |
| --- | --- |
| `shell` | `features/shell.edn` |
| `explorer` | `features/explorer.edn` |
| `editor` | `features/editor.edn` |
| `dock` | `features/dock.edn` |
| `palette` | `features/palette.cljc` |
| `page-picker` | `features/page-picker.cljc` |
| `form` | `features/form.cljc` |
| `input-prefixes` | `features/input-prefixes.cljc` |
| `mobile` | `features/mobile.cljc` |

The pure palette engine lives in `src/qs/workbench_palette.cljc`. Replicant rendering and live state belong to `bundles/qs-workbench`, not to the plugin. Existing view/command IDs, placement and config provenance are preserved.

## Compatibility

The legacy top-level `:views`/`:view-containers`/`:modules` parser remains for older data. `.mod.cljc` is no longer a new-file convention. Use feature files for new extensions; see [bundles](bundles.md).
