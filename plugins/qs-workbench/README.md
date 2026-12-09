---
author: deepseek
---
# qs-workbench

The product Workbench is one plugin with additive features. It replaces the former `workbench-shell`, `workbench-explorer`, `workbench-editor`, `workbench-dock`, `workbench-command-palette`, `workbench-palette`, and `qs-mobile` plugin directories.

## Features

| Feature | Default | Source | Owns |
| --- | --- | --- | --- |
| `shell` | true | `features/shell.edn` | containers, titlebar/statusbar, layout controls |
| `explorer` | true | `features/explorer.edn` | explorer/search/calendar views |
| `editor` | true | `features/editor.edn` | text editor view |
| `dock` | true | `features/dock.edn` | overview/console views |
| `palette` | true | `features/palette.cljc` | `palette/open` and palette overlay declaration |
| `page-picker` | true | `features/page-picker.cljc` | page picker command/overlay |
| `form` | true | `features/form.cljc` | command forms |
| `input-prefixes` | true | `features/input-prefixes.cljc` | palette input prefixes |
| `mobile` | true | `features/mobile.cljc` | device/drawer configuration |

`plugin.edn` owns identity, version and the feature map. `features/*.edn` are data-only contributions. `features/*.cljc` are feature implementations that return a feature manifest and register commands/effects. `src/` is reserved for reusable implementation, currently `qs/workbench_palette.cljc` (the pure palette engine).

The browser UI adapter remains in `bundles/qs-workbench`: it consumes the feature declarations and palette engine, but owns Replicant rendering and live state.
