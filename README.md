---
author: deepseek
---
# quicksilver

A spaces server for notes, tasks, and editing — a DSH plugin with a
ClojureScript core on Node (nbb/SCI, no JVM). Markdown directories are
**spaces**; this repository's own `docs/` is hosted as the first space at
`http://127.0.0.1:18081/spaces/docs`. Feature plugins are independent DSH
bundles under `plugins/`, discovered through the local directory and a static
registry index.

## Quick start

```sh
./scripts/bootstrap.sh   # installs just into .tools/ (recorded in docs/_agent/installs.md)
export PATH="$PWD/.tools:$PATH"
just setup               # npm install (nbb, markdown-it) with a workspace-local cache
just seed                # copy the sample space into dev/qs-root
just dev                 # http://127.0.0.1:18081/
```

Then open `/spaces/docs`, or use `just spaces`, `just pages`, `just discovery`.

## Layout

| Path | Purpose |
| --- | --- |
| `index.js` | DSH Host entry: starts/stops the spaces server |
| `boot.mjs` | Loads the ClojureScript server through nbb; installs the JS edge |
| `render.mjs` | Markdown → HTML on the JS edge (markdown-it) |
| `dev.mjs` | Plain Node dev process (no DSH) |
| `server/qs/*.cljs` | Server core: config, fs, spaces, http, pages, discovery, main |
| `plugins/<name>/` | Feature plugins, each an independent DSH bundle |
| `registry/index.json` | Static plugin index (discovery) |
| `docs/` | Documentation, hosted as the `docs` space; `docs/_agent/` is agent-authored |
| `bundle-docs/` | DSH bundle detail documents (image-only) |
| `dev/seed/`, `dev/qs-root/` | Sample space and the dev server root |

## Server root

Production default is `/var/lib/qs` (set by the DSH row). Development uses
`dev/qs-root`. The root holds `server.json`, `spaces.json`, `users.json`,
`update-check.json`, `spaces/<name>/`, and `search/indexes/`.

## API

- `GET /api/health`
- `GET /api/spaces`
- `GET /api/spaces/:name/pages`
- `GET /api/spaces/:name/page?path=…`
- `GET /api/discovery`
- `GET /spaces/:name` and `GET /spaces/:name/<page>` (HTML)

## DSH mounting

`cordis.patch.yml` inserts the `quicksilver` row and starts the server when the
plugin is enabled; disabling it closes the listener. The linked local bundle
loads fresh code only after the DSH app restarts, so development runs the
server with `just dev`. The DSH row is currently **disabled** while the server
is developed; re-enable it and restart DSH to hand port 18081 back to the plugin.

## Docs

- [ADR](docs/adr.md), [Architecture](docs/arch.md), [Development](docs/dev.md),
  [Extension](docs/extension.md), [Features](docs/features.md),
  [Glossary](docs/glossary.md), [UX](docs/ux.md)
- Agent-authored notes: [docs/_agent/](docs/_agent/)
