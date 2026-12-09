---
author: deepseek
status: package boundary
date: 2026-12-09
---
# Package boundaries

The current branch uses six runtime packages plus the independent CLI/MCP package. The target composition model removes PIM from `packages/` and moves its behavior into flat plugins; see [composition model](composition-model.md). Each package has its own `package.json`; the root package is the DSH adapter and packaging envelope.

| Package | Owns | Must not own |
| --- | --- | --- |
| `packages/qs-core` | Pure identity/ref/definition validation, contribution-point bootstrap | Node I/O, DOM, PIM vocabulary, renderer, runtime engine |
| `packages/qs-runtime` | Application instance, command dispatch/cancellation, engine port and adapters | PIM canonical files, UI rendering, HTTP listener |
| `packages/qs-base` | Standard command metadata/argument contracts, selected standard definitions | Kernel behavior or all optional features |
| `packages/qs-host` | Node/nbb HTTP, fs, auth, discovery, compatibility manifest reading | Domain UI layout or PIM policy |
| `packages/qs-ui` | Declarative compiler, Hiccup/Zag adapters, icons, design resources | Node filesystem access or PIM authority |
| `packages/qs-pim` (current; migrating to plugins) | Spaces, Markdown pages, PIM records, preview/commit/receipt, Task transitions | DOM renderer or server transport |
| `packages/qs` | Public CLI/MCP client over `/v1` | Server internals |

## Dependency direction

```text
qs-core
  ↑
qs-runtime       qs-base
  ↑                ↑
qs-host          qs-pim
  ↑                ↑
     bundles/qs-server, bundles/qs-workbench, bundles/qs-lab
                 ↑
              qs-ui
```

The arrows describe source ownership and allowed imports, not process calls. UI and PIM communicate through the existing HTTP/command contracts or an explicit runtime operation; neither imports the other's implementation.

## Build

`packages/qs-host` and `packages/qs-pim` are loaded by nbb from the server bundle. The browser build has its own bundle in `bundles/qs-workbench` and includes `packages/qs-ui` plus the product/lab bundle sources. The old `ui-runtime/` build directory has been removed; the bundle owns its lockfile, Shadow config, tool, tests and generated output.

The root `package.json` includes the package manifests and the product bundle assets so a built tarball can run without the checkout-only build tool.
