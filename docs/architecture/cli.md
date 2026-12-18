---
title: Quicksilver CLI
author: DeepSeek Harness
date: 2026-12-06
human_read_pct: null
---

# Quicksilver CLI

For the opt-in development `qs artifact inspect/export/verify/diff/restore` commands, see [P1 file observation and recovery](file-observation.md). These commands are not in the previously published tarball.

For the opt-in development revision commands, see [Git revision store](revision-git.md): `qs revision status|log|show|changes|diff|file|init|snapshot|receipt`. They use the same v1 EDN API and are not in the previously published tarball.

```sh
qs revision init --mode manual --space notes
qs revision snapshot --message "checkpoint" --space notes
qs revision status --space notes
qs revision log --limit 10 [--path PATH] --space notes
qs revision diff --from HEAD --to WORKING --path 'Folder/note.md' --space notes
qs revision show <rev> --space notes
qs revision file <rev> 'Folder/note.md' --out note.md --space notes
```

`init` accepts `manual`/`managed`/`disabled`. Managed detection starts only on the server; CLI does not run a watcher. Snapshot is a write; the same `operation-id` is idempotent.

The CLI is a self-contained npm package:

```sh
# Works from the published repository tarball:
npx -y https://raw.githubusercontent.com/njuyoung35/quicksilver/main/packages/qs/release/njuyoung35-qs-0.1.0.tgz help

# Hosted fallback:
npx -y https://qs.crayfish-hapatonic.ts.net/s/qs-cli.tgz help

# Preferred once npm publication is enabled:
npx -y @njuyoung35/qs help
```

It talks to the v1 EDN API and stores only an operator URL/token/space config.

## Configure

```sh
export QS_URL=https://qs.crayfish-hapatonic.ts.net
export QS_TOKEN=...
export QS_SPACE=monospace
```

or:

```sh
npx -y @njuyoung35/qs login --url https://qs.crayfish-hapatonic.ts.net --token "$QS_TOKEN" --space monospace
```

`QS_CONFIG` overrides the config path. The saved file is mode `0600`. Never put a
token in a URL or commit it.

## Commands

```sh
qs status
qs spaces
qs space monospace
qs vocab --space monospace
qs resolve qs://space/monospace/Library/PIM.md
qs records get <record-id> [--revision rev | --at-seq N]
qs records query --type pim/capture
qs records query --tag role/scratch
qs records query --body '{:where {:types #{:pim/task}} :limit 20}'
qs preview --file ops.edn
qs commit <preview-id> <preview-digest>
qs changes --after 0
qs objects
qs model
qs pages
qs page Library/PIM.md
qs blob put ./export.zip
qs blob get sha256:... --out ./export.zip
qs mcp
```

Space names are visible in every URL: `/{space}/{path}` (UI) and
`/v1/spaces/{space}/...` (API). `qs` prints structured EDN-derived values;
pipe through `jq` when JSON is convenient.

`preview` and `commit` are deliberately separate. The digest printed by preview
is required for commit. Keep the preview ID and operation ID for retries.

## Package development

```sh
cd packages/qs
npm ci
npm test
```

Publish target: `@njuyoung35/qs` (npm scope controlled by the repository owner).
`npx -y @njuyoung35/qs` is the intended user command after publishing.
