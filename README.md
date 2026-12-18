---
author: deepseek
---
# Quicksilver

Quicksilver is a Personal Information Substrate and a single product Workbench. This branch replaces the old UI-mode system with packages and bundles: the product UI is selected by a bundle/profile, not by a runtime `legacy`/`declarative`/`headless` switch.

The server runs ClojureScript on Node through nbb/SCI. Markdown directories are **spaces** declared in `spaces.edn`; this repository hosts its own `docs/` and the synthetic `monospace` space. PIM files, `/v1` EDN, `/api` commands and the CLI/MCP package are compatibility contracts.

## Quick start

```sh
./scripts/bootstrap.sh
export PATH="$PWD/.tools:$PATH"
just setup
just seed
just dev                 # product Workbench at http://127.0.0.1:18081/
# just host              # same product bundle against QS_ROOT/QS_SPACES
```

`just server` starts the data/API-only bundle profile. There is no UI switch; the lab is a separate bundle:

```sh
cd apps/qs
npm run build:lab
npm run preview:lab       # 127.0.0.1:8766
```

## Packages and bundles

| Path | Purpose |
| --- | --- |
| `packages/qs-core/` | Pure definition snapshot validation and definition references |
| `packages/qs-runtime/` | Application lifecycle, command invocation and runtime adapters |
| `packages/qs-base/` | Generic space/page model and standard command metadata |
| `packages/qs-host/` | Node HTTP/fs/auth/config/discovery/compatibility host |
| `packages/qs-ui/` | UI compiler, renderer adapters and design inputs |
| `packages/qs-pim/` | PIM records, transactions and managed Task domain |
| `apps/qs/` | Single product app: Node host, browser build, lab dev surface and tests |
| `profiles/` | Host profiles: `web` and `headless` |
| `apps/qs/server.bundle.edn` | Composition catalog |
| `apps/qs/workbench.bundle.edn` | Workbench **surface** composition |
| `apps/qs/lab/lab.bundle.edn` | Experimental lab composition |
| `bundles/qs-{base,pim,ui,objects}/` | Bundle manifests/providers |
| `plugins/qs-workbench/` | Product Workbench plugin with shell/explorer/editor/dock/palette/mobile features |
| `plugins/qs-objects/` | Objects domain plugin |
| `packages/qs/` | Public CLI/MCP package |
| `docs/` | Product documentation; `docs/_agent/` is working notes |

`index.js` is the DSH adapter. `apps/qs/dev.mjs` is the plain Node development entry. Generated Workbench assets live in `apps/qs/public` and are packaged after a build.

## Documentation

- [Documentation map](docs/index.md) — core, base, runtime, host, UI, features and foundations.
- [Platform API inventory](docs/architecture/platform-api.md) — what actually runs and where.
- [Workbench UX and addresses](docs/ui/ux/components.md) — desktop/mobile crosswalk; [approval](docs/approved/ux.md) remains human-owned.
- [Decisions and their status](docs/adr.md)
- [API v1](docs/architecture/api-v1.md) · [PWA hosting](docs/architecture/pwa.md) · [Development](docs/architecture/dev.md)

## How we work

Prefer small, independently understandable features that can be selected or omitted without rewriting user data. Evolve substrate APIs alongside real features rather than extending a taxonomy in advance. Pause to refine names and boundaries using code, running examples and other systems; coherence is a human design judgment, not a lint score. Use addresses and inspection to let people find the definition and understand why it ran.

## Contracts

The public CLI/MCP package is `packages/qs` and talks to `/v1`; see [API](docs/architecture/api-v1.md), [CLI](docs/architecture/cli.md) and [MCP](docs/architecture/mcp.md). Release notes are in [release](docs/architecture/release.md).

The server root defaults to `/var/lib/qs`; development uses `dev/qs-root`. Never use the personal monospace vault as a test fixture.
