---
name: qs
description: Read and change a Quicksilver space through the qs CLI or MCP server. Use when an agent needs space metadata, vocabulary, pages, PIM records, previews, commits, blobs, or changes.
license: MIT
metadata:
  author: DeepSeek Harness
  homepage: https://github.com/njuyoung35/quicksilver
---

# Quicksilver

Quicksilver exposes a space through the `qs` CLI and an MCP stdio server. Both
speak the `/v1` EDN API at the configured base URL.

## Install

```sh
# Works from the published repository tarball:
npx -y https://raw.githubusercontent.com/njuyoung35/quicksilver/main/packages/qs/release/njuyoung35-qs-0.1.0.tgz help

# Hosted fallback:
npx -y https://qs.crayfish-hapatonic.ts.net/release/qs-cli.tgz help

# Preferred once the npm publication is enabled:
npx -y @njuyoung35/qs help
```

Pin a version in automation when reproducibility matters.

## Configure

Prefer environment variables for an agent session:

```sh
export QS_URL=https://qs.crayfish-hapatonic.ts.net
export QS_TOKEN=...
export QS_SPACE=monospace
```

Or store a local operator config (mode 0600):

```sh
npx -y @njuyoung35/qs login --url https://qs.crayfish-hapatonic.ts.net --token "$QS_TOKEN" --space monospace
```

Never print the token into a model prompt, transcript, shell history, or commit.
Use a token with `:space/read` for reading; only use `:space/prepare` and
`:space/commit` when the task explicitly requires writes.

## Read

```sh
qs status
qs spaces
qs space monospace
qs vocab --space monospace
qs records get <record-id> --space monospace
qs records query --type pim/capture --space monospace
qs changes --space monospace
qs objects --space monospace
qs model --space monospace
qs pages --space monospace
qs page Library/PIM.md --space monospace
```

Page/space URLs keep the space name in the path:
`https://qs.crayfish-hapatonic.ts.net/s/<space>/<path>`.
The logical form is `qs://space/<space>/<path>`.

## Write safely

Always preview before commit:

```sh
qs preview --file ops.edn --space monospace
qs commit <preview-id> <preview-digest> --space monospace
```

A preview is immutable and has a digest. Commit with the same operation ID when
retrying an uncertain network call; do not invent a new ID for the same request.
Ops are `:record/create`, `:record/patch`, `:record/tombstone`, `:link/add` and
`:link/remove`. Use `:new` refs only inside one preview.

## MCP

```json
{
  "mcpServers": {
    "quicksilver": {
      "command": "npx",
      "args": ["-y", "https://raw.githubusercontent.com/njuyoung35/quicksilver/main/packages/qs/release/njuyoung35-qs-0.1.0.tgz", "mcp"],
      "env": {
        "QS_URL": "https://qs.crayfish-hapatonic.ts.net",
        "QS_TOKEN": "…",
        "QS_SPACE": "monospace"
      }
    }
  }
}
```

Prefer MCP tools for repeated structured reads. Prefer the CLI for one-off
inspection and for shell pipelines. Read the preview result before committing.
