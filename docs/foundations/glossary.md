---
author: deepseek
status: canonical vocabulary
date: 2026-12-09
---
# Glossary

Quicksilver has one product UI and several independently selectable execution units. The old idea of switching the same server between `legacy`, `declarative`, and `headless` UI modes has been removed. A server-only composition is a bundle choice, not a UI mode.

| Term | Meaning here | Canonical location |
| --- | --- | --- |
| **Package** | Versioned source/contract unit with one responsibility and import direction. Packages start flat; promote to `packages/<domain>/<package>` only when scale requires it. | `packages/qs-core`, `qs-runtime`, `qs-base`, `qs-host`, `qs-ui`; PIM is migrating to plugins |
| **Core** | Pure contracts: identity/reference rules, definition registration, contribution-point validation. It has no Node, DOM, PIM or renderer dependency. | `packages/qs-core/src/qs/core` |
| **Runtime** | Application instance, dispatch/effect boundary, cancellation and lifecycle. Engines are adapters behind this port. | `packages/qs-runtime/src/qs/runtime` |
| **Base** | Generic space registry/page format, selected standard definitions and command metadata; not an immutable kernel. | `packages/qs-base/src/qs` |
| **Host** | Node/nbb implementation of HTTP, filesystem, auth, discovery and the compatibility manifest reader. | `packages/qs-host/src/qs` |
| **UI** | Declarative renderer/compiler adapters and design inputs. It does not own PIM storage. | `packages/qs-ui` |
| **PIM** | PIM records, preview/commit/receipt and managed Task semantics. Generic spaces/pages live in base. | `packages/qs-pim/src/qs` |
| **Bundle** | Ordered composition of packages/plugins/providers/features and their defaults. It is data plus optional trusted implementation; the single app loads it. | `bundles/<id>/bundle.edn` |
| **App** | One product process/browser entry with host profiles. It is not a UI mode. | `apps/qs` |
| **Profile** | Host-level execution choice (`web`, `headless`), not a space/tenant choice. | `profiles/*.edn` |
| **Pack / surface** | Initial metadata classifications on bundles (`:categories`/`:tags`), not separate runtime types. `pim`/`team`/`lab` are packs; `workbench` is a surface. | bundle metadata |
| **Plugin** | Identity/lifecycle/version unit with a `plugin.edn` feature map. | `plugins/<plugin-id>/plugin.edn` |
| **Feature** | Additive capability inside a plugin, declared in `features/<id>.{edn,cljc}`. It is not a package or an activation mode. | `plugins/<plugin-id>/features/` |
| **Definition** | Immutable declared value (view, command, plugin, schema contribution). | plugin/package resources |
| **Contribution point** | Contract describing the shape, ownership and resolution of definitions. | `qs.core.registry` + UI/command owners |
| **Contribution** | One definition placed at a contribution point. | plugin manifests |
| **Implementation / adapter** | Executable code bound to a definition by a trusted host package (for example a Zag or runtime engine adapter). | `packages/qs-ui`, `packages/qs-runtime` |
| **Instance** | Process-local live object/resource produced by activating a definition. | runtime application |
| **Module** | **Retired.** Do not add `modules/` or new `.mod.cljc`; use a feature. Legacy declarations are compatibility input only. | compatibility only |
| **UI mode** | **Removed.** Do not add `legacy`, `declarative`, `headless`, or `ui-runtime` switches. Choose a bundle/profile at build or deployment time. | — |

## Rules

1. A package may depend on packages below it in the chain: core → runtime → base → host/PIM/UI. UI and PIM must not import host filesystem code.
2. A bundle composes packages and plugins; it does not become a new package.
3. A plugin contributes definitions or trusted code bindings. A bundle decides whether that plugin is present.
4. A feature is additive. A mutually exclusive product choice belongs in a profile/bundle, never in runtime user state.
5. A definition and its live instance are separate. Only the host binds executable adapters.
6. DSH's installation bundle is not the same concept as a QS bundle. The DSH row is an adapter around the QS product bundle.
