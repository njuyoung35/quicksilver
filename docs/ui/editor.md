---
author: deepseek
title: Editor boundary
date: 2026-12-09
human_read_pct: null
---
# Editor boundary

The product Workbench currently uses a plain textarea in `apps/qs/src/qs/ui/workbench/view.cljc`. CodeMirror 6 is not part of this branch's product bundle and the legacy `client/` implementation has been removed.

A future editor bundle may add a CodeMirror adapter behind a stable mount/update/dispose port. It must preserve:

- save/dirty guard semantics through the existing `editor/save` command;
- cursor/selection as widget-local state, not a second document authority;
- stable keys and disposal on page/space changes;
- keyboard/focus behavior and accessibility tests;
- bundle-level selection, not a runtime UI mode.

The editor is a UI adapter. It does not own page storage or PIM commits. See [Markdown syntax/semantic/projection levels](../features/markdown-objects.md) for the proposed Lezer slice; none of those levels implies that CodeMirror is already shipped.
