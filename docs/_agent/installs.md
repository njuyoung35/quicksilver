---
author: deepseek
---
# Install log

The container is ephemeral. This file records the tools/dependencies used by the current branch and the reproducible install path.

| Date | Tool | Version | Where | Why | Recreate |
| --- | --- | --- | --- | --- | --- |
| 2026-12-05 | nbb | 1.6.215 | root `node_modules` | ClojureScript on Node for the server/PIM packages | `npm install` |
| 2026-12-05 | just | 1.59.0 | `.tools/just` | Project commands | `scripts/bootstrap.sh` |
| 2026-12-06 | markdown-it | 15.0.3 | root `node_modules` | Markdown → HTML edge adapter | `npm install` |
| 2026-12-09 | edn-data | 1.2.3 | root `node_modules` | Contract/smoke EDN parsing | `npm install` |
| 2026-12-09 | Replicant | 2026.07.1 | Clojars, workbench Shadow build | Declarative renderer | `cd bundles/qs-workbench && npm run build:workbench` |
| 2026-12-09 | Nexus | 2026.08.1 | Clojars, workbench Shadow build | Product action dispatch adapter | same build |
| 2026-12-09 | Zag | `@zag-js/collapsible`, `@zag-js/vanilla` 1.49.0 | `bundles/qs-workbench/node_modules` | Widget behavior | `cd bundles/qs-workbench && npm install` |
| 2026-12-09 | Lucide | 1.88.0 | workbench bundle | Icons | same |
| 2026-12-09 | Shadow CLJS | 3.5.15 | workbench bundle | Browser releases/unit tests | same |
| 2026-12-09 | Playwright | 1.65.2 | workbench bundle | Browser tests | `npm run install:browser` |
| 2026-12-09 | JDK | Zulu 21.0.13.1 | workspace cache | Shadow compiler | `JAVA_HOME` as recorded by the environment |

## Notes

- npm cache is workspace-local (`.cache/npm`); `/root/.npm` is not writable under the container policy.
- `node_modules/`, `.tools/`, `.cache/`, `dev/qs-root/` and generated UI artifacts are gitignored.
- No legacy `client/` or `ui-runtime/` stack is installed by this branch. CodeMirror, Lit, Tailwind/daisyUI and esbuild are not root dependencies anymore.
- Root `package-lock.json` pins server/test dependencies. `bundles/qs-workbench/package-lock.json` pins the browser toolchain.
- The DSH profile is separate from the repository and was not changed by this branch.
