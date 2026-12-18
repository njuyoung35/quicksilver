---
author: deepseek
status: canonical vocabulary
date: 2026-12-09
human_read_pct: null
---
# Glossary

Quicksilver has one product UI and several independently selectable execution units. The old idea of switching the same server between `legacy`, `declarative`, and `headless` UI modes has been removed. A server-only composition is a bundle choice, not a UI mode.

| Term | Meaning here | Canonical location |
| --- | --- | --- |
| **Package** | Versioned source/contract unit with one responsibility and import direction. Packages start flat; promote to `packages/<domain>/<package>` only when scale requires it. | `packages/qs-core`, `qs-runtime`, `qs-base`, `qs-host`, `qs-ui`; PIM is migrating to plugins |
| **Core** | Pure definition IDs and references, and input snapshot validation; no mutable registration service. It has no Node, DOM, PIM or renderer dependency. | `packages/qs-core/src/qs/core` |
| **Runtime** | Application instance, command execution, cancellation and lifecycle. Nexus is the current browser adapter; a generic engine selector is not implemented. | `packages/qs-runtime/src/qs/runtime` |
| **Base** | Generic space registry/page format, selected standard definitions and command metadata; not an immutable kernel. | `packages/qs-base/src/qs` |
| **Host** | Node/nbb HTTP, filesystem, auth and manifest format compatibility. [A capability-scoped service port](../host/capabilities.md) is proposed, not shipped. | `packages/qs-host/src/qs` |
| **UI** | Declarative renderer/compiler adapters and design inputs. It does not own PIM storage. | `packages/qs-ui` |
| **PIM** | PIM records, preview/commit/receipt and managed Task semantics. Generic spaces/pages live in base. | `packages/qs-pim/src/qs` |
| **Bundle** | Ordered composition of packages/plugins/providers/features and their defaults. It is data plus optional trusted implementation; the single app loads it. | `bundles/<id>/bundle.edn` |
| **App** | One product process/browser entry with host profiles. It is not a UI mode. | `apps/qs` |
| **Profile** | Host-level execution choice (`web`, `headless`), not a space/tenant choice. | `profiles/*.edn` |
| **Pack / surface** | Initial metadata classifications on bundles (`:categories`/`:tags`), not separate runtime types. `pim`/`team`/`lab` are packs; `workbench` is a surface. | bundle metadata |
| **Plugin** | Identity/lifecycle/version unit with a `plugin.edn` feature map. | `plugins/<plugin-id>/plugin.edn` |
| **Feature** | Additive capability inside a plugin, declared in `features/<id>.{edn,cljc}`. It is not a package or an activation mode. | `plugins/<plugin-id>/features/` |
| **Definition** | Immutable declared value (view, command, plugin, schema contribution). | plugin/package resources |
| **Contribution point** | A named place to contribute a definition. The owner specifies payload and application policy; core checks reference shape and existence. | [Registry](../core/registry.md) + caller |
| **Catalog** | Domain-specific read model for listing/looking up definitions; not a shared protocol. | `qs.command.catalog`, lab `qs.ui.catalog` |
| **Record** | PIM의 구현 shape. EAV entity/attribute/value의 한 표현이며, 모든 정보가 record는 아니다. | [EAV와 ref](../core/eav-and-refs.md) |
| **Revision / Commit / Snapshot** | revision은 특정 시점의 상태/노드, commit은 revision을 만드는 transaction 단위, snapshot은 여러 store/bytes를 고정한 관측·보관 단위다. 서로 같은 말이 아니다. | [Blob/representation](../architecture/blob-and-representation.md) |
| **CAS** | content-addressed storage. digest로 immutable bytes를 찾는 저장 방식이며, entity identity나 revision 자체가 아니다. | [Blob/representation](../architecture/blob-and-representation.md) |
| **Projection / index** | Data derived from authoritative source for a particular read or query; rebuildable, not authoritative. | [Object Index](../features/markdown-objects.md) |
| **EAV** | 논리적 `[entity, attribute, value]` 읽기/쓰기 공간. 물리 DB·파일 layout과 같을 필요가 없고, 하나의 전역 저장소를 뜻하지 않는다. | [EAV와 ref](../core/eav-and-refs.md) |
| **Entity / Ref** | 다시 가리킬 수 있는 대상과 그 주소. Ref는 namespace에서 해석되며, ID·locator·digest와 구별한다. | [EAV와 ref](../core/eav-and-refs.md) |
| **Attribute / Datom** | 안정된 정의 ID를 가진 속성과 `[e a v]` 한 문장. 출처/transaction은 별도로 붙는다. | [EAV와 ref](../core/eav-and-refs.md) |
| **Kind / Rel** | “무엇인가”와 “어떤 관계인가”의 최소 진입점. 이후 연산 공간은 제약·권한·capability가 허용하는 범위에서 펼친다. | [EAV와 ref](../core/eav-and-refs.md) |
| **Intrinsic / Extrinsic** | 바이트·코덱에서 확인되는 내재적 속성과, entity/representation/actor/view에 귀속되는 외재적 속성. | [Blob/representation](../architecture/blob-and-representation.md#codec과-속성의-소유) |
| **File-authoritative / CAS-authoritative** | 현재 원문을 파일이 소유하는 정책과, immutable blob+revision이 소유하는 정책. 같은 mutable head에 하나만 적용한다. | [Blob/representation](../architecture/blob-and-representation.md#정본-정책은-representation별로) |
| **Revision substrate** | 파일 변경을 배치/transaction 단위로 스냅샷해 revision과 EAV history를 만드는 하위 계층. 원격 동기화·CRDT와 구별한다. | [저장소 토폴로지](../architecture/store-topology.md) |
| **Extent (외재적 로그)** | 파일 bytes 밖의 EAV 사실을 기기별 append-only 로그로 기록하는 후보. 아직 구현되지 않았다. | [링크/lifecycle/effects](../foundations/theory/links-lifecycle-effects.md) |
| **External extension / service (candidate)** | Independent implementation speaking a host operation protocol; not a synonym for a plugin or bundle. | [Host boundary](../host/capabilities.md) |
| **Contribution** | One definition placed at a contribution point. | plugin manifests |
| **Implementation / adapter** | Executable code bound to a definition by a trusted host package (for example a Zag or runtime engine adapter). | `packages/qs-ui`, `packages/qs-runtime` |
| **Instance** | Process-local live object/resource produced by activating a definition. | runtime application |
| **Module** | **Retired.** Do not add `modules/` or new `.mod.cljc`; use a feature. Legacy declarations are compatibility input only. | compatibility only |
| **UI mode** | **Removed.** Do not add `legacy`, `declarative`, `headless`, or `ui-runtime` switches. Choose a bundle/profile at build or deployment time. | — |

## Rules

1. Keep core independent of Node/DOM/PIM. Layer names describe ownership; [package boundaries](../architecture/packages.md) distinguish current import edges from the target.
2. A bundle composes packages and plugins; it does not become a new package.
3. A plugin contributes definitions or trusted code bindings. A bundle decides whether that plugin is present.
4. A feature is additive. A mutually exclusive product choice belongs in a profile/bundle, never in runtime user state.
5. A definition and its live instance are separate. Only the host binds executable adapters.
6. DSH's installation bundle is not the same concept as a QS bundle. The DSH row is an adapter around the QS product bundle.
