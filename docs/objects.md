---
author: deepseek
---
# Objects (MVP)

The first object-index slice is implemented by the official **`qs-objects`** plugin. It is deliberately small and space-local.

## What exists

- **Time entries**: append-only records in `<space>/.qs/entries.edn`. Each entry has a stable id, text, client provenance (`recorded-by`, `recorded-zone`) and two time axes: `recorded-at` and optional `refers-to`.
- **Space model**: `<space>/.qs/model.edn` owns the live taxonomy and frames. The plugin provides defaults; the space owns the state.
- **Object index**: a rebuildable projection over entries, Markdown pages, taxa and frames. It resolves `@handle` mentions and `#tag` tags, records unresolved handles as *aspiring*, and builds backlinks.
- **Generic surface**: the Time inbox (`objects/inbox`) with a composer, entry timeline and mention chips. It is opened from the titlebar clock button or `Mod-Shift-T`.

## Usage

1. Open **Time** from the titlebar or `Mod-Shift-T`.
2. Write an entry. `@capture` and `#note` resolve against the space model; unknown handles are shown as aspiring.
3. Press **Enter** to capture, or use the **Capture** button. `Shift+Enter` inserts a newline.
4. Use the optional **refers to** field for content time (what the entry is about), separate from `recorded-at` (when and where it was recorded).

## Storage and ownership

```text
<space>/
  .qs/
    model.edn       ; stateful taxonomy/frames/handles/policies
    entries.edn     ; append-only time entries
  *.md              ; Markdown pages, indexed as page objects
```

- Pages remain Markdown files and are read by the index; the MVP does not write pages.
- Entries are not Markdown pages. They are time-anchored objects.
- The object index is not canonical. It is rebuilt from the sidecar files and page files on demand.
- `.qs/` is ignored by git and hidden from the explorer.

## Current boundaries

- The index is rebuilt synchronously on each inbox/capture command. This is fine for a small personal space; it will need incremental indexing later.
- `revision` is present on entries but there is no optimistic-concurrency conflict flow yet.
- Mentions are read-only text chips in the inbox; the Markdown editor does not decorate them yet.
- Taxonomy edits are not exposed in the UI yet; edit `model.edn` directly.
- Dynamic schema, block-level objects, import/export and cross-space references are out of scope for this MVP.
