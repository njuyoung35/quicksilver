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
| `packages/qs-base` | Generic space registry/page format, standard command metadata/argument contracts and selected standard definitions | PIM records/tasks or all optional features |
| `packages/qs-host` | Node/nbb HTTP, fs, auth, discovery, compatibility manifest reading | Domain UI layout or PIM policy |
| `packages/qs-ui` | Declarative compiler, Hiccup/Zag adapters, icons, design resources | Node filesystem access or PIM authority |
| `packages/qs-pim` (current; migrating to plugins) | PIM records, preview/commit/receipt, Task transitions | Space registry/page format, DOM renderer or server transport |
| `packages/qs` | Public CLI/MCP client over `/v1` | Server internals |

## Dependency direction

```text
qs-core
  ↑
qs-runtime       qs-base
  ↑                ↑
qs-host          qs-pim
  ↑                ↑
     apps/qs
                 ↑
              apps/qs bundle profiles
                 ↑
              qs-ui
```

The arrows describe source ownership and allowed imports, not process calls. UI and PIM communicate through the existing HTTP/command contracts or an explicit runtime operation; neither imports the other's implementation.

## Build

`packages/qs-host` and `packages/qs-pim` are loaded by nbb from `apps/qs`. The browser build lives in `apps/qs` and includes `packages/qs-ui` plus the product/lab sources. The app owns its lockfile, Shadow config, tool, tests and generated output; `apps/qs/workbench.bundle.edn` is the surface manifest.

The root `package.json` includes the package manifests and the product bundle assets so a built tarball can run without the checkout-only build tool.
