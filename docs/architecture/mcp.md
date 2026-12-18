---
title: Quicksilver MCP server
author: DeepSeek Harness
date: 2026-12-06
human_read_pct: null
---

# Quicksilver MCP server

The MCP server is a stdio wrapper over the same v1 API. It exposes PIM reads and
the preview/commit workflow; it is not a second data store. The development [P1 file observation pilot](file-observation.md) adds `qs_observe_file({space?, path})`: read-scoped metadata only, no original bytes, local file access, recovery or write tools.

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

Tools:

| Tool | Purpose |
| --- | --- |
| `qs_space_info` | space/head/vocabulary/limits |
| `qs_vocabulary` | active PIM types, fields, facets, relations, views |
| `qs_resolve` | resolve `qs://` address or source |
| `qs_query` | type/tag/date query |
| `qs_get_record` | current/revision read |
| `qs_changes` | commit feed |
| `qs_model` | visible object model + pages |
| `qs_pages` / `qs_page` | page list/read |
| `qs_objects` | object-index projection |
| `qs_preview` | create immutable preview from an EDN `:ops` body |
| `qs_commit` | commit preview with idempotent operation ID |
| `qs_put_blob` | base64 bytes, optional SHA-256 |
| `qs_get_blob` | base64 bytes |
| `qs_revision_status` | revision mode/head/commits/uncommitted |
| `qs_revision_log` | revision commit log, optional path scope |
| `qs_revision_show` | commit summary + changed files |
| `qs_revision_changes` | changes in one commit |
| `qs_revision_diff` | commit or `HEAD`/`WORKING` range diff |
| `qs_revision_init` | enable manual/managed/disabled revisions |
| `qs_revision_snapshot` | manual Markdown snapshot (write) |
| `qs_revision_receipt` | idempotent snapshot receipt |

Revision tools use the same v1 store; see [Git revision store](revision-git.md). The server advertises structured content for successful calls and returns
`isError` with a readable error for failures. It never prints the token to stdout.
Use a read-only token for research sessions; require explicit intent before
calling `qs_preview`/`qs_commit`.

## Why tools are thin

The API owns validation, previews and receipts. The MCP layer only translates
tool arguments and EDN bodies. Follow the [v1 API](api-v1.md) when adding tools.
