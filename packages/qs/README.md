# @njuyoung35/qs

Quicksilver PIM CLI and stdio MCP server.

```sh
npx -y @njuyoung35/qs help
npx -y @njuyoung35/qs mcp
```

If the npm package is not available yet, the same package can be run from the
committed release tarball:

```sh
npx -y https://raw.githubusercontent.com/njuyoung35/quicksilver/main/packages/qs/release/njuyoung35-qs-0.1.0.tgz help
```

Configure with `QS_URL`, `QS_TOKEN` and `QS_SPACE`, or `qs login`. See the
repository docs:

- [API](https://github.com/njuyoung35/quicksilver/blob/main/docs/architecture/api-v1.md)
- [CLI](https://github.com/njuyoung35/quicksilver/blob/main/docs/architecture/cli.md)
- [MCP](https://github.com/njuyoung35/quicksilver/blob/main/docs/architecture/mcp.md)

## Artifact observation and single-file recovery (development pilot)

On an explicitly enabled development Space, `qs artifact inspect <path>` shows metadata for one on-disk representation. `qs artifact export <path> --out NEW_DIR` preserves and verifies its exact bytes. `qs artifact verify <package>`, `qs artifact diff <before> <after>` and `qs artifact restore <package> --out NEW_DIR` work offline. Restore never updates an existing directory. `qs_observe_file` is the MCP metadata-only read. A file observation is not retained revision history or a full Space backup. The previously published tarball does not contain this pilot.

## Revision history (development pilot)

On a host that explicitly enables revisions for the Space, `qs revision status|log|show|changes|diff|file|init|snapshot|receipt` use the same v1 API as MCP. `qs revision init --mode manual|managed` opens a Space's Git-backed store; `qs revision snapshot` creates a Markdown snapshot. Files are preserved byte-for-byte (BOM/CRLF/Unicode). This pilot is not a full Space backup or remote sync, and it is not in the previously published tarball.

## Journal

```sh
qs journal capture '  Remember this exactly.  '
printf '%s\n' 'A note from stdin' | qs journal capture --stdin
qs journal capture --file ./note.txt --at 2026-03-08T01:30:00-05:00
qs journal list --zone America/New_York --day 2026-03-08
qs journal export --zone America/New_York > journal.edn
```

Capture takes exactly one input: one quoted positional argument, `--text TEXT`,
`--file FILE`, or `--stdin`. Use an explicit UTF-8 file or stdin if the text
should not appear in command history. A blank capture is rejected; otherwise
text is stored as-is, including spaces, line endings, and Unicode. `--at`
accepts an ISO instant with `Z` or a numeric offset and up to three fractional
second digits; the default is the current instant. The capture instant is
separate from the server's first-commit `recorded-at`. The only record written
is a v1 PIM capture tagged `role/journal`; the older Time Inbox is untouched.

List prints JSON and export prints versioned EDN to stdout. Both require an
explicit IANA zone and can filter to one local date with `--day`; without it,
they include all active Journal captures. Local dates are derived from capture
instants in the chosen zone, including at daylight-saving transitions. Each
snapshot includes the selected space and zone, sequence, original text, record
ref and revision, capture and record times, local date, and capture operation
ID. If the sequence changes during paging, retry the whole read; no partial
snapshot is printed. An export is a portable snapshot, not a full PIM history
backup or an automatic import/restore format.

Capture prints the space name, operation ID, preview ID, and preview digest to
stderr **before** submitting one commit. On an uncertain response, it looks up
that exact receipt instead of issuing another write. To check later, use the
same server and space:

```sh
qs journal receipt "$operation_id" "$preview_id" "$preview_digest" --space "$space"
```

A missing receipt does **not** establish that the write failed: v1 can write
state before the receipt. Reconcile the outcome first (the capture operation ID
is also in the Journal list and export, but those only include active records).
Do not run `journal capture` again to retry. If you have established that the
previous write did not apply, the existing commit command can reissue the exact
original tuple without creating a fresh preview:

```sh
qs commit "$preview_id" "$preview_digest" --operation-id "$operation_id" --space "$space"
```

The original preview can expire; expiry also does not establish whether the
prior write applied. For development, run `npm test` from the CLI package.
With the checkout's server dependencies available, run
`node --test test/journal-v1.mjs` for the real loopback integration; it creates
and removes its own synthetic fixture and does not use deployed spaces.

The package is self-contained and depends only on the MCP SDK, zod and
`edn-data`. It does not vendor the server.
