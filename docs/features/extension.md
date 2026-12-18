---
author: deepseek
title: Extension model
date: 2026-12-09
human_read_pct: null
---
# Extension model

The extension boundary is **package → bundle/profile → plugin → feature → contribution/adapter**. `module` is retired as a public selection unit; no new `modules/` directory is created.

## Units

| Unit | Responsibility |
| --- | --- |
| package | Implementation/contracts with an import direction (`qs-core` … `qs-pim`) |
| bundle | Composition of packages/plugins/providers/features |
| profile | Host-level bundle/feature selection (`web`, `headless`) |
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
5. App stop or failed runtime initialization releases acquired resources in reverse order. There is no live composition swap or per-plugin unload today.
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

The pure palette engine lives in `src/qs/workbench_palette.cljc`. Replicant rendering and live state belong to `apps/qs`, not to the plugin. Existing view/command IDs, placement and config provenance are preserved.

## Compatibility

The current Web boot reads legacy top-level `:views`/`:view-containers`/`:modules` alongside new `:features`. `.mod.cljc` is no longer a new-file convention. Use feature files for new QS contributions; see [bundles](../architecture/bundles.md).

An independent service in another process/language is not automatically a QS plugin or bundle. Its proposed versioned, scoped interaction belongs at the [host boundary](../host/capabilities.md).
