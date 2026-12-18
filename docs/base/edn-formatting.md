---
title: Formatting and linting space EDN
author: DeepSeek Harness
date: 2026-12-06
human_read_pct: null
---

# Formatting and linting space EDN

The visible space model pages embed EDN. Use the repository script rather than
hand-formatting them:

```sh
node_modules/.bin/nbb scripts/format-edn-blocks.cljs --write \
  /var/lib/qs/spaces/monospace/Library/Objects.md \
  /var/lib/qs/spaces/monospace/Library/PIM.md
```

Without `--write` it is a dry run. `--check` exits non-zero when a block has a
lint finding or would be reformatted.

The linter checks EDN parse errors, duplicate map keys (the EDN reader rejects
them), PIM required fields, view/relation type references, object taxa versus
PIM types, duplicate handles and duplicate PIM IDs. It does not rewrite
taxonomy or resolve semantic policy conflicts.

Before modifying a data-owned space page, copy it under
`<space>/.qs/backup/`. The monospace pages are outside the repository and are
not versioned by Git.
