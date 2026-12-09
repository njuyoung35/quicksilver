---
author: deepseek
---
# workbench-command-palette

The command palette is a **plugin**, not a view embedded in the Workbench bundle.

| File | Role |
| --- | --- |
| `plugin.edn` | Plugin identity and module declaration |
| `modules/command-palette.mod.cljc` | `palette/open` command + command-palette view declaration |
| `src/qs/workbench/command_palette.cljc` | Pure engine: catalog filtering, namespace labels, matching modes, keybinding resolution, conflicts and chords |
| `package.json` | Package metadata |

The engine is pure CLJC; Replicant rendering and side effects remain in `bundles/qs-workbench`. The bundle selects this plugin and binds its module:

- `bundles/qs-ui/bundle.edn` includes `workbench-command-palette`.
- `bundles/qs-workbench/shadow-cljs.edn` adds the plugin `src` to the browser build.
- `bundles/qs-server/boot.mjs` adds the plugin `src` to the nbb source path.
- `bundles/qs-server/bundle.edn`/`bundles/qs-ui/bundle.edn` trusts the module path.

The old `workbench-palette` plugin now owns only page picker, command form and input-prefix modules.
