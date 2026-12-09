---
author: deepseek
status: substrate inventory
date: 2026-12-10
---
# Platform API inventory

This is the **current low-level API map**: namespaces, key functions, data contracts, consumers, and completeness. It is intentionally an inventory, not a promise that every namespace is a public extension API.

Labels:

- **Stable contract** — covered by tests and preserved across refactors
- **Internal** — used by the shipped app; may change without a public migration
- **Experimental** — prototype or lab path; not wired into the product
- **Missing** — required for a third-party plugin platform but not present

## 1. Stack

```text
apps/qs                         entry: server + browser + profiles
  profiles/web.edn, headless.edn
    → bundles/                  ordered composition
      → plugins/                identity + feature declarations
        → packages/             implementation and contracts
```

Current bundles:

- `bundles/qs-base`, `qs-pim`, `qs-ui`, `qs-objects`
- `bundles/qs-runtime-nexus`, `qs-runtime-reframe2`
- app-local: `apps/qs/server.bundle.edn`, `workbench.bundle.edn`, `lab/lab.bundle.edn`

## 2. API map

### 2.1 Contribution and registry

| Namespace | Key functions / data | Role | Status |
| --- | --- | --- | --- |
| `qs.core.registry` | `snapshot`, `definitions-at` | pure validation of definitions at caller-supplied contribution points | **stable internal** |
| `apps/qs/src/qs/workbench/legacy_plan.cljs` | `read-plan`, `code-features`, `with-trusted-contributions`, `views-of`, `containers-of` | maps plugin/view/container data into registry points | **internal** |
| `qs.ui.catalog` | `assemble`, `valid-value?`, `validate-editor-layout!`, `document-ids` | v1 UI document/pack validation and assembly | **experimental** (lab path) |
| `qs.ui.semantic` | `matches?`, `views-at`, `directive`, `plan`, `apply-updates`, `observe` | pure context/directive/effect planning for the UI document model | **experimental** |

Current registry points in the product workbench plan:

```clojure
#{:plugin :view :container :data-module :code-feature}
```

These are internal points. There is no public `register-contribution-point!` API yet.

### 2.2 Plugin and feature API

The manifest is the current plugin API.

```clojure
{:qs/plugin 1
 :id "qs-workbench"
 :title "Quicksilver Workbench"
 :version "0.1.0"
 :api 1
 :categories [:workbench]
 :tags [:surface :ui :product]
 :features
 {:shell    {:default true :source "features/shell.edn"}
  :palette  {:default true :requires [:shell] :source "features/palette.cljc"}}}
```

A code feature returns a manifest plus contribution data:

```clojure
{:manifest {:qs/feature 1
            :id "palette"
            :title "Command palette"
            :version "0.1.0"
            :api 1
            :plugin-id "qs-workbench"
            :views [...]}
 :commands [...]
 :view-containers [...]
 :devices {...}
 :input-prefixes [...]}
```

| Namespace | Key functions | Role | Status |
| --- | --- | --- | --- |
| `qs.modules` | `load-all`, `load-selected`, `valid-views`, `valid-containers`, `valid-modules`, `diagnostics` | reads `plugin.edn`, features, view/container data, metadata | **internal** |
| `qs.plugin-paths` | `directories` | discovers plugin directories | internal |
| `apps/qs/boot.mjs` | `bindFeatures` (private) | trusted feature loading and implementation binding | **internal** |
| `apps/qs/src/qs/contributions.cljs` | `feature`, `devices`, `input-prefixes` | projects bound feature values into host data | internal |

Important properties:

- Features are loaded only from shipped plugin roots and explicit trusted paths.
- `:requires` is checked among loaded features.
- `:default false` features are not loaded.
- Plugin/feature categories/tags are validated metadata; they do not create new runtime types.
- There is **no dynamic load/unload**, no plugin dependency resolution beyond bundle requires, and no per-plugin capability grant yet.
- There is **no central plugin registry**; manifests are authoritative. `registry/index.json` and discovery are discovery data, not execution authority.

### 2.3 Bundle and profile API

| Namespace | Key function | Role | Status |
| --- | --- | --- | --- |
| `qs.runtime.composition` | `resolve-profile` | validates bundle metadata, resolves `:requires`, profile feature selection, trusted features and providers | **stable internal** |
| `apps/qs/boot.mjs` | `start`, `stop`, private `readProfile` | selects `web`/`headless` (aliases `workbench`/`server`) and binds the app | internal |

Document shape (shipped catalogs):

```clojure
{:qs/bundles 1
 :bundles
 {"qs-base" {:providers ["node-http"]
             :kind :base
             :categories [:base]
             :tags [:substrate :server]}
  "qs-pim"  {:requires ["qs-base"]
             :providers ["pim-files"]
             :kind :pack
             :categories [:pim]}}
 :features {"objects-inbox" {:bundle "qs-objects"}}}
```

Profile shape:

```clojure
{:qs/profile 1
 :id "web"
 :title "Quicksilver Web"
 :bundles ["qs-ui"]
 :default-features ["objects-inbox"]}
```

Current guarantees:

- Ordered composition; `:requires` guarantees presence, not order.
- Missing/cyclic bundle dependencies are rejected.
- `:providers`, `:trusted-features`, plugin IDs and feature defaults are resolved.
- `:bundle-metadata` is returned for discovery.
- Bundle-level **defaults/config overrides are not evaluated yet**; the replacement-over-deep-merge contract is documented in [composition model](composition-model.md).

### 2.4 Command API

| Namespace | Key functions | Role | Status |
| --- | --- | --- | --- |
| `qs.command.catalog` | `index`, `metadata`, `namespaces` | namespaced command IDs, duplicate detection, transport metadata | **stable internal** |
| `qs.commands` | `create!`, `invoke!`, `execute!`, `cancel-request!`, `metadata`, `namespaces` | application-owned invocation, tracing, cancellation | **stable internal** |
| `qs.cancellation` | `source`; protocols `CancellationToken`, `CancellationTokenSource` | cooperative cancellation | **stable internal** |
| `apps/qs/src/qs/workbench/host.cljs` | `POST /api/commands`, `POST /api/commands/cancel` | browser transport | internal |
| `apps/qs/src/qs/ui/workbench.cljs` | `execute!`, `apply-effects!` (private) | client command invocation and effect application | internal |

Command shape:

```clojure
{:id "editor/save"
 :title "Save page"
 :category "Editor"
 :scope "global"
 :key "Mod-S"
 :context []
 :args {:space {:type "string" :required true}}
 :handler (fn [ctx args] {:effects [...]})}
```

Command IDs must be namespaced (`namespace/action` or `namespace:action`). The runtime provides `ctx` with `:cfg`, `:client`, `:token` and command-runtime; handlers return `{:effects [...]}` (or a promise).

Effects currently understood by the product client:

```text
store/patch
history/push
history/replace
overlay/open
overlay/close
view/toggle
theme/toggle
save/applied
notify
developer/* (log-only placeholders)
```

This effect vocabulary is **application-internal**, not a stable plugin API. A plugin command can currently only produce effects the product client understands. There is no effect schema registry or third-party effect handler.

Transport:

- `POST /api/commands` JSON `{id, args, context, requestId}`
- `POST /api/commands/cancel` JSON `{requestId}`
- server commands are listed in `/api/workbench` payload
- `/v1` is the EDN PIM API, not the command API

### 2.5 UI API

The product UI has two different paths:

1. **Product Workbench renderer**: fixed functions in `apps/qs/src/qs/ui/workbench/view.cljc`; view types are hard-coded (`:ui/icon-button`, `:explorer/tree`, `:view/texteditor`, `:palette/command`, `:picker/page`, `:form/command`, `:objects/inbox`, etc.).
2. **UI v1 document path**: `qs.ui.catalog` + `qs.ui.semantic` + `qs.ui.hiccup` + `qs.ui.zag`; used by the lab/experimental path, not by the product workbench.

| Namespace | Key functions | Role | Status |
| --- | --- | --- | --- |
| `qs.ui.catalog` | `assemble`, `valid-value?`, `validate-editor-layout!` | UI document/pack assembly | **experimental** |
| `qs.ui.semantic` | `matches?`, `views-at`, `plan`, `apply-updates`, `observe` | context predicates and directive planning | **experimental** |
| `qs.ui.design` | `compile-design`, `slot-class` | design document compilation | **partial** |
| `qs.ui.design.css` | `compile-css`, `slot-class` | CSS generation | partial |
| `qs.ui.design.tokens` | `resolve-tokens`, `contrast-results` | token resolution | partial |
| `qs.ui.design.value` | `normalize`, `css-value` | design value validation | internal |
| `qs.ui.design.resources` | `tokens`, `recipes`, `theme` | shipped v0.1 design inputs | internal |
| `qs.ui.hiccup` | `bind-view`, `id-label` | Hiccup/Replicant binding | experimental |
| `qs.ui.props` | `to-attrs`, `merge-part` | DOM prop projection | experimental |
| `qs.ui.zag` | `runtime`, `create!`, `start!`, `dispose!`, `binding-for`, `part-attrs`, `configure!`, `effect!` | Zag widget runtime | experimental |
| `qs.ui.icons` | `icon` | Lucide icon naming | product |
| `qs.ui.scheduler` | `create` | render scheduling | product |

Critical gap: **there is no product view-type renderer registry**. Adding a new `:type` in a plugin view does not give the product a renderer; the Workbench `case` must be edited. This is the single largest blocker for Obsidian/Notion-style third-party UI plugins.

### 2.6 System/host API

There is no injected `sys` service yet. Plugins are trusted code in the same nbb classpath and packages are called directly; this is an internal API, not a capability boundary.

| Namespace | Key functions | Role | Status |
| --- | --- | --- | --- |
| `qs.runtime.application` | `create`, `compose!`, `own!`, `stop!`, `running?`, `record!`, `inspect` | process-local resource ownership and trace | **stable internal** |
| `qs.runtime.composition` | `resolve-profile` | profile/bundle resolution | stable internal |
| `qs.config` | `defaults`, `normalize` | server config precedence | internal |
| `qs.http` | `json`, `edn`, `html`, `read-body`, `read-bytes`, `query`, `create-server`, `stop!` | transport helpers | internal |
| `qs.auth` | `authorize`, `all-scopes` | bearer/loopback v1 authorization | internal |
| `qs.static` | `serve` | safe static file serving | product |
| `qs.fs` | `exists?`, `ensure-dir!`, `read-json`, `read-edn`, `write-json!` | filesystem helpers | internal |
| `qs.discovery` | `plugins`, `registry`, `report` | discovery/index payloads | internal |
| `qs.plugin-paths` | `directories` | plugin directory names | internal |
| `qs.modules` | loader/validation | manifests and trusted feature metadata | internal |
| `apps/qs/src/qs/main.cljs` | `start` | root initialization, API + browser routes, listener | internal |
| `apps/qs/boot.mjs` | `start`, `stop` | app composition and trusted binding | internal |
| `apps/qs/src/qs/workbench/host.cljs` | `bind-routes`, `routes` | browser transport, assets, markdown rendering | internal |

Missing sys APIs:

- injected service/context for plugins
- capability-scoped fs/network/auth access
- plugin lifecycle hooks
- versioned host service contracts
- per-plugin teardown beyond command runtime and app resource ownership

### 2.7 Domain APIs

| Namespace | Key functions | Role | Status |
| --- | --- | --- | --- |
| `qs.spaces` | `load`, `ensure!`, `find-space`, `list-spaces`, `space-root`, `tree`, `pages`, `read-page`, `write-page!`, `create-page!`, `create-folder!`, `rename!`, `move-page!`, `trash!`, `overview` | generic space registry + page model | **moved to `packages/qs-base`; stable internal** |
| `qs.page` | `parse-frontmatter`, `read-one` | Markdown page format | moved to base |
| `qs.pim` | `vocabulary`, `state`, `space-info`, `put-blob`, `get-blob`, `create-preview`, `get-preview`, `commit-preview`, `get-record`, `query`, `changes`, `resolve-space`, `get-transaction`, `object-model` | PIM records/preview/commit/receipt/query | **current package, splitting next** |
| `qs.pim.task` | `plan`, `task-op?`, `managed?`, `reserved-meta?` | portable task transition planning | **current package, splitting next** |

Current PIM status:

- Generic spaces/page model: moved to `qs-base`.
- PIM records/tasks: still `packages/qs-pim`.
- Host API still imports `qs.pim` directly.
- PIM v1 routes are still mounted by `qs.api`, not plugin contributions.
- `plugins/qs-pages`, `qs-records`, `qs-tasks`, `qs-calendar` do not exist yet.
- `bundles/qs-pim` is still a bundle that selects the PIM package through the server app; it is not yet a pure composing bundle of flat plugins.

## 3. End-to-end flows

### Browser command

```text
view/intent
  → apps/qs workbench execute!
  → POST /api/commands
  → qs.workbench.host route
  → qs.commands/invoke!
  → command handler (server)
  → {:effects [...]}
  → JSON response
  → apps/qs apply-effects!
  → store patch / history / overlay / ...
```

### Plugin/feature binding

```text
profile
  → composition/resolve-profile
  → bundle plugin IDs + trusted feature paths
  → qs.modules/read-plan
  → boot/bindFeatures
  → feature manifest + commands/views/devices
  → host snapshot (registry)
  → command runtime / workbench payload
```

### UI (product vs lab)

```text
product: plugin view type → fixed Workbench renderer case
lab:     UI v1 docs → qs.ui.catalog/assemble → semantic/plan → hiccup/zag
```

The product does **not** yet use the generic UI v1 semantic pipeline. That is why the lab APIs are marked experimental despite being useful prototypes.

## 4. Completeness matrix

| Capability | Status | Evidence / gap |
| --- | --- | --- |
| Definition registry and duplicate/missing validation | **complete** | `qs.core.registry`, contract tests |
| Bundle/profile resolution | **complete** | `resolve-profile`, profile files, tests |
| Plugin/feature manifests, feature requires/defaults | **complete for shipped plugins** | `plugin.edn`, `qs.modules`, tests |
| Trusted feature binding | **complete for shipped code** | boot bindFeatures; no third-party runtime loading |
| Plugin categories/tags metadata | **complete (initial)** | loader/composition validation |
| Command runtime, tracing, cancellation | **complete** | `qs.commands`, `qs.cancellation`, tests |
| Command effect contract | **partial** | string effect handlers in product; no schema registry |
| Sys service/capability API | **missing** | direct imports, no plugin context |
| Product view-type contribution registry | **missing** | fixed `case` in `view.cljc` |
| UI v1 document/semantic engine | **experimental** | lab path; not product |
| Dynamic plugin load/unload | **missing** | process-start binding only |
| Per-plugin feature runtime toggle | **partial** | bundle `:default-features`/feature defaults; no per-plugin feature config |
| Bundle defaults/overrides | **missing** | contract documented; runtime not evaluating |
| Spaces/pages in base | **complete** | `packages/qs-base/src/qs/spaces.cljs`, `page.cljc` |
| PIM package removed | **missing** | still `packages/qs-pim` |
| Host PIM direct import removed | **missing** | `qs.api` requires `qs.pim` |
| Flat PIM plugins | **missing** | plan in [pim-split](pim-split.md) |
| Marketplace install/discovery | **partial** | discovery/registry payload; no install lifecycle |
| PWA/product shell | **complete** | browser/PWA tests |

## 5. What this means for Obsidian/SilverBullet/Notion features

Can be built with the current substrate:

- commands and shortcuts
- server-side domain commands and effects already recognized by the product
- static views registered by `plugin.edn`/feature data for existing view types
- page/space operations via `qs.spaces`
- PIM records via the current `/v1` API and package
- command palette/page picker/input prefix features

Blocked or expensive today:

- a new custom visual editor
- a new view type with its own renderer
- a plugin that injects a settings page without editing the product
- a plugin that dynamically installs/uninstalls at runtime
- a plugin that owns its own HTTP API route without host changes
- a third-party plugin with limited fs/network capabilities
- a graph/backlink pane with a new visualization type unless the workbench renderer is extended

## 6. Next low-level APIs, in priority order

1. **View type registry** — `:view/type` → renderer component; product Workbench consumes registry.
2. **Plugin context/sys API** — explicit service handles for fs, http, config, auth, app lifecycle; capability metadata.
3. **Command effect schema registry** — named effects with payload schemas and client handlers.
4. **PIM route contribution API** — plugins can register `/v1`/API routes without host edits.
5. **Bundle defaults/overrides evaluation** — layer contract from [composition model](composition-model.md).
6. **Per-plugin feature selection** — profile/space selects features, not just plugins.
7. **Dynamic install/lifecycle** — only after trust/capability and diagnostics exist.

## 7. Verification entry points

```sh
npm run test:contracts
npm --prefix apps/qs test
npm --prefix apps/qs run test:browser:built
node test/integration/server-smoke.mjs
node bin/qs.mjs dev check plugins/qs-workbench
node bin/qs.mjs dev check plugins/qs-objects
```

Related documents:

- [Composition model](composition-model.md)
- [Plugin and feature layout](plugin-features.md)
- [PIM split](pim-split.md)
- [Bundles](bundles.md)
- [Packages](packages.md)
- [Glossary](../foundations/glossary.md)
