---
author: deepseek
---
# Plugins and modules

- **plugin** — a DSH bundle directory under `plugins/` (install/enable unit).
- **module** — one `<name>.edn` file (authoring/validation unit). A plugin
  composes several modules.

```text
plugins/qs-workbench/          # plugin (DSH bundle)
  package.json                 # DSH metadata (qd can generate)
  cordis.patch.yml             # mounts the plugin host row
  plugin.edn                   # composition: modules, defaults, host
  modules/
    titlebar.edn               # module
    bhs-console.edn
    ...
  index.js / host.cljs         # optional host code
```

- `plugin.edn` lists the modules in load order: `{:qs/plugin 1 :id "..." :modules ["modules/x.edn" ...]}`.
- A module is self-contained EDN: metadata, activation, config schema, view
  contributions, optional `:host`.
- `plugins/qs-workbench/` is the first real plugin (titlebar, bhs tabs,
  statusbar, text editor). `plugins/hello/` is a minimal example.
- The server loads plugins on `/api/workbench` and validates them; broken
  modules are reported in `:diagnostics` instead of failing the server.
