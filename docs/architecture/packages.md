---
author: deepseek
status: package boundary
date: 2026-12-09
human_read_pct: null
---
# Package boundaries

The current branch uses six runtime packages plus the independent CLI/MCP package and the `qs-objects` plugin. The target composition model removes PIM from `packages/` and moves its behavior into flat plugins; see [composition model](composition-model.md). Each package has its own `package.json`; the root package is the DSH adapter and packaging envelope.

## Direction (2026-12-13)

`qs-objects`가 맡은 EAV projection/index는 optional UI 기능이라기보다 정보 기판의 읽기 계층에 가깝다. **`qs-objects`의 EAV 기능을 core/base/runtime에 준하는 코어 패키지로 통합하는 방향**을 검토한다(작업명은 미정, 예: `qs-eav`). 이 패키지는 `rel`/`kind` 최소 진입점, datom projection·query·rebuild, extractor contribution 경계를 소유하고, 개별 Markdown 문법/렌더러는 plugin contribution으로 남긴다. PIM은 record/provider로 남되 EAV 계층을 중복 구현하지 않는다. **아직 이동하지 않았고** 현재 `plugins/qs-objects` 경로·manifest·API를 유지한다. 이동은 계약 테스트와 소비자 확인 뒤 별도 slice다. [EAV와 ref](../core/eav-and-refs.md)

| Package | Owns | Must not own |
| --- | --- | --- |
| `packages/qs-core` | Pure definition IDs/references and snapshot validation at caller-supplied points | Node I/O, DOM, PIM vocabulary, renderer, runtime engine |
| `packages/qs-runtime` | Application instance, command dispatch/cancellation and the Nexus browser adapter | PIM canonical files, UI rendering, HTTP listener |
| `packages/qs-base` | Generic space registry/page format, standard command metadata/argument contracts and selected standard definitions | PIM records/tasks or all optional features |
| `packages/qs-host` | Node/nbb HTTP, fs, auth, discovery, compatibility manifest reading | Domain UI layout or PIM policy |
| `packages/qs-ui` | Declarative compiler, Hiccup/Zag adapters, icons, design resources | Node filesystem access or PIM authority |
| `packages/qs-pim` (current; migrating to plugins) | PIM records, preview/commit/receipt, Task transitions | Space registry/page format, DOM renderer or server transport |
| `packages/qs` | Public CLI/MCP client over `/v1` | Server internals |

## Dependency direction

This is an **ownership** map, not a linear import graph. The current server wiring is `apps/qs → host/runtime/base/PIM`; the browser build uses `qs-ui` and the Nexus adapter. `qs.commands` imports the pure base command catalog. Core itself is dependency-free of other QS layers.

Two implementation edges are still coupled: base `qs.spaces` calls Node/host filesystem helpers, and host `qs.api` directly imports `qs.pim`. [Scoped host ports](../host/capabilities.md) and the [PIM split](../features/pim-split.md) describe candidates to remove these edges. Do not treat the package names as proof that those ports already exist.

## Build

`packages/qs-host` and `packages/qs-pim` are loaded by nbb from `apps/qs`. The browser build lives in `apps/qs` and includes `packages/qs-ui` plus the product/lab sources. The app owns its lockfile, Shadow config, tool, tests and generated output; `apps/qs/workbench.bundle.edn` is the surface manifest.

The root `package.json` includes the package manifests and the product bundle assets so a built tarball can run without the checkout-only build tool.
