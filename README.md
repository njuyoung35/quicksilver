---
author: deepseek
---
# quicksilver

> **main is the declarative runtime.** The Zag + Replicant workbench and P1 lab
> live in `ui-runtime/`; start with the [runtime guide](docs/runtime/index.md).
> The pre-runtime spaces/workbench snapshot is preserved on the `legacy` branch.
> The runtime still uses the spaces server and keeps the Lit client as the
> switchable legacy profile.

A spaces server for notes, tasks, and editing — a DSH plugin with a
ClojureScript core on Node (nbb/SCI, no JVM). Markdown directories are
**spaces** declared in `spaces.edn`; this repository hosts its own `docs/`
and the `monospace/` space at `http://127.0.0.1:18081/`. Feature plugins are
independent DSH bundles under `plugins/`, discovered through the local
directory and a static registry index.

## Quick start

```sh
./scripts/bootstrap.sh   # installs just into .tools/ (recorded in docs/_agent/installs.md)
export PATH="$PWD/.tools:$PATH"
just setup               # npm install (nbb, markdown-it, client stack) with a workspace-local cache
just seed                # copy the sample space into dev/qs-root
just dev                 # builds the selected UI, then http://127.0.0.1:18081/
```

Switch the hosted UI with `just use legacy` or `just use declarative`; `just ui`
shows the active profile. The declarative profile is the data-connected
workbench in `ui-runtime/` (spaces, explorer, text editor, save, palette); the
P1 lab remains at `/?surface=lab`. See the [runtime guide](docs/runtime/index.md)
and [milestones](docs/runtime/milestones.md).

Then open `/spaces/docs`, or use `just spaces`, `just pages`, `just discovery`.

Plugin development:

```sh
just qd list                     # templates (or: node bin/qs.mjs dev list)
just qd new my-plugin            # scaffold plugins/my-plugin
just qd check plugins/my-plugin  # validate manifests and entry
```

## v1 PIM API

The external API, CLI and MCP are documented in [docs/api-v1.md](docs/api-v1.md),
[docs/cli.md](docs/cli.md) and [docs/mcp.md](docs/mcp.md). Release/credential notes are in
[docs/release.md](docs/release.md). The package lives in
`packages/qs` and exposes `npx -y @njuyoung35/qs`.

## Layout

| Path | Purpose |
| --- | --- |
| `index.js` | DSH Host entry: starts/stops the spaces server |
| `boot.mjs` | Compatibility re-export of `apps/server/boot.mjs` |
| `apps/server/` | Composition root: headless/declarative/legacy startup and app lifecycle |
| `hosts/node/src/qs/` | Node HTTP/auth/fs/config/legacy manifest adapter |
| `core/src/qs/core/` | Pure contribution-point validation and stable contracts |
| `runtime/src/qs/` | App execution, command invocation, composition resolution |
| `plugins/pim/src/qs/` | Spaces, Markdown/PIM v1, Task domain provider |
| `plugins/base/src/qs/` | Standard command metadata contracts |
| `apps/workbench/` | Declarative product shell, controller and Task Inspector |
| `apps/lab/` | Experimental Zag/Replicant catalog and fixtures |
| `plugins/ui/` | Shared UI compiler, renderer adapters, design inputs |
| `bundles/server.edn` | QS profile/bundle/feature composition |
| `render.mjs` | Markdown → HTML on the JS edge (markdown-it) |
| `dev.mjs` | Plain Node dev process (no DSH) |
| `client/` | Legacy Lit 3 + CodeMirror rollback/reference client |
| `client/dist/` | Built legacy bundle (gitignored; `just client`) |
| `ui-runtime/public/` | Built declarative product assets (generated; packaged) |
| `plugins/<name>/` | Legacy/compatibility declarations and trusted local modules |
| `registry/index.json` | Static plugin index (discovery) |
| `spaces.edn` | Workspace spaces manifest (`docs`, `monospace`) |
| `docs/` | Documentation, hosted as the `docs` space; terminology is in `docs/terminology.md`; `docs/_agent/` is agent-authored |
| `monospace/` | Experimental ACE space (`+`, `atlas`, `calendar`, `effort`, `x`) |
| `bundle-docs/` | DSH bundle detail documents (image-only) |
| `dev/seed/`, `dev/qs-root/` | Sample space and the dev server root |

## Server root

Production default is `/var/lib/qs` (set by the DSH row). Development uses
`dev/qs-root`. The root holds `server.json`, `spaces.json`, `users.json`,
`update-check.json`, `spaces/<name>/`, and `search/indexes/`.

## Workbench

`/` serves the installable PWA workbench shell (default space: `monospace` at `/var/lib/qs/spaces/monospace`): top bar, server-owned explorer tree, Lucide-icon file-explorer tree (inline create/rename, context menus, drag move, page-not-found recovery), CodeMirror editor filling the main area, and a bottom panel (Overview / Console). The titlebar toolbar toggles
the left sidebar, right inspector, panel and theme. On phones the sidebars
become full-width left/right edge-swipe drawers and the panel is off by default. `Ctrl/Cmd+K` opens the page picker,
`Ctrl+/` the command palette, `Ctrl/Cmd+S` saves.
Pages are plain Markdown written atomically by the server. The official
`qs-objects` plugin adds a Time inbox (`Mod-Shift-T` or the titlebar clock):
time entries, a visible space-local model (`Library/Objects.md`), a reserved
`config.md`, and an object index with `@`/`#` resolution and backlinks. See [Objects](docs/objects.md). The client ships a
manifest and service worker (`/manifest.webmanifest`, `/sw.js`).

## API

- `GET /api/health`
- `GET /api/spaces`
- `GET /api/spaces/:name/pages`
- `GET /api/spaces/:name/tree` (pages + directories, empty folders included)
- `GET /api/spaces/:name/page?path=…`
- `PUT /api/spaces/:name/page?path=…` (raw Markdown body)
- `GET /api/spaces/:name/overview`
- `GET /api/workbench?space=…` (assembled workbench EDN)
- `POST /api/commands` (execute a registered command, returns effects)
- `POST /api/commands/cancel` (cooperative cancellation by requestId)
- `GET /api/discovery`
- `GET /spaces/:name` and `GET /spaces/:name/<page>` (HTML)

## DSH mounting

`cordis.patch.yml` inserts the `quicksilver` row and starts the server when the
plugin is enabled; disabling it closes the listener. The linked local bundle
loads fresh code only after the DSH app restarts, so development runs the
server with `just dev`. The DSH row is currently **disabled** while the server
is developed; re-enable it and restart DSH to hand port 18081 back to the plugin.

## Version control

Git is initialized in this repository; agent commits use the local identity
`deepseek <deepseek@quicksilver.local>`. `monospace/` is a personal vault and
is intentionally ignored by git; its pages, `Library/Objects.md`, `config.md`
and `.qs/` data stay local.

## UI stack

DOM with **Lit 3 + Zag vanilla**, daisyUI 5 + Tailwind CSS 4 for values, and
CodeMirror editor filling the main area 6 for the text editor. quicksilver declares only semantic tokens;
concrete values come from the theme libraries. Declarations are EDN rendered
through a client-side custom-element registry. React/Radix/Preact were removed
after the Lit renderer reached the first-slice parity (`first-picture` tag).

## Docs

- [ADR](docs/adr.md), [Architecture](docs/arch.md), [Development](docs/dev.md),
  [Extension](docs/extension.md), [Features](docs/features.md), [Objects](docs/objects.md),
  [Glossary](docs/glossary.md), [UX](docs/ux.md)
- Agent-authored notes: [docs/_agent/](docs/_agent/)
  - [UI layers](docs/_agent/draft-ui-layers.md),
    [client architecture](docs/_agent/draft-client-architecture.md),
    [plugin tiers & editor](docs/_agent/draft-ecosystem.md),
    [naming](docs/_agent/draft-naming.md),
    [plugin dependencies](docs/_agent/draft-plugin-dependencies.md),
    [resolvers](docs/_agent/draft-resolvers.md),
    [tooling](docs/_agent/draft-tooling.md),
    [effect boundary](docs/_agent/draft-effect-boundary.md)
