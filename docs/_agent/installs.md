---
author: deepseek
---
# Install log

This container runtime can be discarded at any time. Every tool installed
outside the repository's own files must be recorded here, with the exact
command or recipe needed to recreate it.

| Date | Tool | Version | Where | Why | Recreate |
| --- | --- | --- | --- | --- | --- |
| 2026-12-05 | nbb | 1.6.215 | `node_modules/` (npm) | ClojureScript (SCI) runtime on Node for the qs server and plugins | `scripts/bootstrap.sh`, then `just setup` |
| 2026-12-05 | just | 1.59.0 | `.tools/just` (project-local binary) | Run project commands from `justfile` | `scripts/bootstrap.sh` |
| 2026-12-06 | markdown-it | 15.0.3 | `node_modules/` (npm) | Markdown → HTML in the JS edge (`render.mjs`); kept out of the Clojure core | `just setup` |
| 2026-12-06 | lit | 3.3.3 | `node_modules/` (npm, devDependencies) | Workbench custom elements (`client/`) | `just setup` |
| 2026-12-06 | @zag-js/menu, @zag-js/vanilla | 1.49.0 | `node_modules/` (npm, devDependencies) | Headless menu state machine (light DOM) | `just setup` |
| 2026-12-06 | edn-data | 1.2.3 | `node_modules/` (npm, devDependencies) | Parse `/api/workbench` EDN in the Lit client | `just setup` |
| 2026-12-06 | happy-dom | 21.0.4 | `node_modules/` (npm, devDependencies) | Headless DOM for the client smoke test (`just smoke`) | `just setup` |
| 2026-12-06 | workbench client stack | react 19.3.1, react-dom 19.3.1, @codemirror/* (state 6.7.6, view 6.44.2, lang-markdown 6.5.3, commands 6.11.2, language 6.13.1), @radix-ui/react-dropdown-menu 2.2.2, daisyui 5.8.3, tailwindcss 4.3.5, @tailwindcss/cli 4.3.5, esbuild 0.28.2 | `node_modules/` (npm, devDependencies) | Build the workbench client bundle (`client/dist`) | `just setup && just client` |

## Notes

- npm cache is kept inside the workspace (`.cache/npm`) because the container
  blocks writes to `/root/.npm` under the current file policy.
- `node_modules/`, `.tools/`, `.cache/`, `dev/qs-root/` are recreated by
  `scripts/bootstrap.sh` and `just setup`; they are gitignored.
- No system packages (apt) were installed. No JVM, Clojure, or Babashka is
  required: the Clojure runtime is nbb/SCI on Node.
- The installed DSH profile is separate from this repository's dependencies:
  the profile links this package, and `nbb`/`markdown-it` resolve from this
  repository's `node_modules`.
- React, React DOM and @radix-ui/react-dropdown-menu were removed after the Lit renderer reached first-slice parity (2026-12-06); the React workbench is preserved by the `first-picture` git tag.
- Lockfile: `package-lock.json` pins the runtime and client build dependencies.
- `client/dist/` is a build artifact (gitignored) produced by `just client`; `just dev` rebuilds it first.
- npm reported blocked install scripts for esbuild/@parcel/watcher; esbuild's platform binary resolves from the optional dependency and works without approving scripts.
