---
author: deepseek
status: composition contract
date: 2026-12-10
human_read_pct: null
---
# Composition model

Quicksilver is moving from “one bundle directory per application” to **one application with host profiles, ordered bundles and flat plugins**. This document is the vocabulary and the target contract. The single-app and host-profile migration is complete. The PIM package-to-flat-plugin migration is still in progress; [current inventory](current-inventory.md) records what is actually implemented.

## Units

| Unit | Question it answers | Location |
| --- | --- | --- |
| **App** | What process/browser entry runs? | `apps/qs` (one product app) |
| **Profile** | Which host surface and base bundles start? | `profiles/web.edn`, `profiles/headless.edn` |
| **Bundle** | Which plugins and defaults are composed, in what order? | `bundles/<id>/bundle.edn`; app-local bundle manifests under `apps/` |
| **Plugin** | Which identity/lifecycle unit contributes features? | `plugins/<id>/plugin.edn` |
| **Feature** | Which additive capability inside a plugin is active? | `plugins/<id>/features/` |
| **Package** | Which implementation is imported? | `packages/qs-*` |
| **Pack** | Which bundle stack represents a space template or profession? | a bundle with metadata; not a new runtime type |
| **Surface** | Which GUI shell renders a space? | a bundle metadata classification; initially `qs-workbench` |
| **Space** | Which tenant/data context is open? | space data; selects bundles through configuration |

An app is not a UI mode. A profile is host-level (`web`, `headless`), not space-level. A space can select bundles that change the experience without starting another app.

## Why only one app

The product app owns the process, browser entry, profile loader and static assets. Workbench, lab, team and personal experiences are **bundle/plugin compositions**, not separate apps. This prevents the old failure mode where every UI variant became a deployment mode.

`packages/qs` remains a CLI/MCP **client distribution**, not a second product app. It talks to `/v1`; it does not import PIM internals.

## Profile, space, bundle

```text
profile (host)         web | headless
  └─ bundle layers     base → surface → space packs → overrides
       └─ plugins      flat plugin identities
            └─ features
```

Initial profiles:

```text
profiles/
├─ web.edn       ; default: base + workbench surface
└─ headless.edn  ; no browser surface
```

Space composition is data, not an app switch:

```edn
{:space/name "research"
 :space/template :pim
 :space/bundles ["qs-pim" "qs-researcher"]
 :space/overrides {:qs-pim {:default-view :today}}}
```

`template` and `pack` are conveniences over a bundle list. They are not mandatory runtime concepts. Until their boundaries settle, classify bundles with metadata instead of adding separate `packs/` and `surfaces/` directories:

```edn
{:kind :surface
 :categories [:workbench]
 :tags [:web :product]}
```

## Layer order

Later layers win. The intended order is:

```text
plugin default
  < profile bundle default
  < space template/pack default
  < space override
  < local/user override
```

Bundle `:requires` guarantees presence, not ordering. Ordering belongs to the profile and space composition. Cycles, duplicate ownership and missing requirements are diagnosed before activation.

The current runtime resolves bundle presence and plugin selection. Bundle-level config defaults and ordered overrides are the next implementation step; until then, this section is a target contract, not a claim that every layer is wired.

## Configuration replacement, not deep merge

The default is **replace the target plugin configuration object as a whole**; do not recursively deep-merge maps.

Reasons:

1. A deep merge cannot express deletion or “return to plugin default” clearly.
2. Nested merge order becomes implicit and hard to audit.
3. A later layer can silently retain keys from an earlier tenant, creating cross-space leakage.
4. Lists and scalars have no universal merge rule; choosing one surprises authors.
5. Replacing a whole object keeps provenance and diagnostics explainable.

Example:

```clojure
;; plugin default
{:view :today :nested {:density :compact}}

;; later bundle layer
{:nested {:density :comfortable}}

;; replace (chosen)
{:nested {:density :comfortable}}

;; deep merge (rejected by default)
{:view :today :nested {:density :comfortable}}
```

With deep merge, the later layer silently inherits `:view :today`; with replace, the author must say whether the view should survive. That explicitness is the point.

This matches the DSH layer model: a patch replaces the targeted row's whole `config`. If a bundle only changes one field, it restates the config it wants. An explicit opt-in merge policy may be added later for allowlisted keys, but it must never be the default.

## Bundle dependencies and inheritance

- Use ordered **composition**, not class-like inheritance.
- A pack bundle may `:require` base/pim/team bundles and supply new defaults.
- `:requires` is a presence check; profile/space order selects precedence.
- Avoid deep inheritance chains. If two packs need the same behavior, extract a plugin/feature, not a bundle superclass.
- Marketplace packs are bundles with metadata, version and requirements; installation does not create a new app.

## Package placement and gradual promotion

Start flat:

```text
packages/qs-core
packages/qs-base
packages/qs-runtime
packages/qs-host
packages/qs-ui
```

Use `packages/<domain>/<package>` only when the package count or domain boundaries make flat navigation misleading (for example, more than roughly 20 packages or several clearly separate domains). The category directories are a navigation aid, not a runtime contract.

## PIM split target

PIM is moving from a package to flat plugins plus a composing bundle:

```text
plugins/qs-spaces/       ; generic space model may move to packages/qs-base instead
plugins/qs-pages/
plugins/qs-records/
plugins/qs-tasks/
plugins/qs-calendar/
plugins/qs-workbench/    ; GUI features, not PIM
plugins/qs-objects/

bundles/qs-pim/          ; composes the PIM plugins and defaults
apps/qs/workbench.bundle.edn ; surface composition
bundles/qs-base/         ; substrate composition
```

The generic space registry/identity belongs in `packages/qs-base`. PIM pages, records, tasks and calendar behavior live in plugins. The detailed gates and current mapping are in [PIM split](../features/pim-split.md). The host must stop importing PIM directly; PIM routes/commands become plugin contributions.

## Related

- [Packages](packages.md)
- [Bundles](bundles.md)
- [Extension model](../features/extension.md)
- [Plugin and feature layout](../features/plugin-features.md)
- [Command palette](../features/command-palette.md)
- ADR-0027 in [adr.md](../adr.md)
