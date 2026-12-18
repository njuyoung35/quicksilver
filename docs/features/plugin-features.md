---
author: deepseek
status: extension contract
date: 2026-12-09
human_read_pct: null
---
# Plugin and feature layout

The branch uses the ADR-0026 model: one **plugin** is an identity/lifecycle unit; its **features** are additive capabilities; a **bundle/profile** selects plugins/features.

```text
bundle/profile
  └─ plugin (plugin.edn)
       └─ feature (features/<id>.{edn,cljc})
            ├─ contributions (view/command/device data)
            └─ adapter (src/ engine or bundle renderer)
```

## File rules

| Path | Owns |
| --- | --- |
| `plugin.edn` | `:id`, version, `:categories`/`:tags`, `:features` map with `:default`, `:requires`, `:source` |
| `features/<id>.edn` | data-only contribution; `:contributes {:views ... :view-containers ...}` |
| `features/<id>.cljc` | feature manifest plus command/effect registration; may require `src` |
| `src/` | reusable implementation (engine, adapter) |
| `ui/` | browser adapter only when the plugin owns it; current Workbench adapter is in `apps/qs` |
| `test/` | contract/unit tests |

No new `modules/` directory and no `.mod.cljc`. The loader still accepts the legacy shape for migration.

## Workbench

`plugins/qs-workbench/plugin.edn`:

```clojure
{:qs/plugin 1
 :id "qs-workbench"
 :features
 {:shell  {:default true :source "features/shell.edn"}
  :palette {:default true :requires [:shell] :source "features/palette.cljc"}
  :mobile {:default true :requires [:shell] :source "features/mobile.cljc"}
  ...}}
```

`features/shell.edn` holds container/view declarations. `features/palette.cljc` registers `palette/open` and the palette overlay. The pure engine is `plugins/qs-workbench/src/qs/workbench_palette.cljc`.

The browser renderer stays in `apps/qs`; that is an intentional adapter boundary for this branch, not a second plugin layer.

## Feature loader behavior

- Features are sorted by id, loaded only when `:default` is not false.
- `:requires` must resolve to a loaded feature or a diagnostic is emitted.
- Data feature declarations are validated with the same view/container validators as legacy declarations.
- Code features are loaded only from the shipped plugin root and only when the bundle trusts their path.
- Feature ids are the user-facing capability names; plugin ids are activation/identity names.
- A feature cannot choose a UI host; host selection belongs to a profile/bundle.

## Current inventory

| Plugin | Features |
| --- | --- |
| `qs-workbench` | shell, explorer, editor, dock, palette, page-picker, form, input-prefixes, mobile |
| `qs-objects` | objects |

## Related

- [Extension model](extension.md)
- [Bundles](../architecture/bundles.md)
- [Command palette](command-palette.md)
- ADR-0025/0026 in [adr.md](../adr.md)
