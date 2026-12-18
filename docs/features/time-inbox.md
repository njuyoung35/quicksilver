---
author: deepseek
human_read_pct: null
---
# Objects

**이 페이지는 *기록* 기능이다.** 계획된 시간 구간(Timebox)과 실제 세션은 [Timebox / Session](timebox.md)에서 따로 다루며, 같은 저장소나 전이 엔진을 쓰지 않는다.

The monospace space now lives at `/var/lib/qs/spaces/monospace`. Its visible PIM
vocabulary is `Library/PIM.md`; the stateful object model is
`Library/Objects.md`. (MVP)

The first object-index slice is implemented by the official **`qs-objects`** plugin. It is deliberately small and space-local.

## What exists

- **Time entries**: append-only records in `<space>/.qs/entries.edn`. Each entry has a stable id, text, client provenance (`recorded-by`, `recorded-zone`) and two time axes: `recorded-at` and optional `refers-to`.
- **Space model**: the visible page `Library/Objects.md` owns the live taxonomy and frames (an EDN block inside a Markdown page). The plugin provides defaults; the space owns the state. `config.md` is the reserved space config page.
- **Object index**: a rebuildable projection over entries, Markdown pages, taxa and frames. It resolves `@handle` mentions and `#tag` tags, records unresolved handles as *aspiring*, and builds backlinks.
- **Generic surface**: the Time inbox (`objects/inbox`) with a composer, entry timeline and mention chips. It is opened from the titlebar clock button or `Mod-Shift-T`.
- **Editor boundary**: the product [editor](../ui/editor.md) is currently a textarea. Tag chips are an Inbox projection, not live Markdown decorations; [Lezer/preview](markdown-objects.md) is a proposed next slice.

## Usage

1. Open **Time** from the titlebar or `Mod-Shift-T`.
2. Write an entry. `@capture` and `#note` resolve against the space model; unknown handles are shown as aspiring.
3. Press **Enter** to capture, or use the **Capture** button. `Shift+Enter` inserts a newline.
4. Use the optional **refers to** field for content time (what the entry is about), separate from `recorded-at` (when and where it was recorded).

## Commands and special paths

| command | default | purpose |
| --- | --- | --- |
| `objects/open-inbox` | `Mod-Shift-T`, titlebar clock | open the Time inbox |
| `objects/open-model` | `Mod-Shift-O` | open `Library/Objects.md` |
| `objects/open-config` | palette | open/create `config.md` |
| `objects/capture` | inbox UI | append a time entry |
| `objects/refresh` | inbox refresh | rebuild the object index |

`Library/` and `config.md` are visible special paths in the explorer. The
`Library` folder and the model/config pages carry a `special` badge; they are
not hidden. `.qs/` remains hidden and is for derived/cache/storage data.

## Storage and ownership

```text
<space>/
  Library/
    Objects.md      ; visible, stateful taxonomy/frames/handles/policies
  config.md         ; reserved space configuration page
  .qs/
    entries.edn     ; append-only time entries
    model.edn       ; legacy migration source only
  *.md              ; Markdown pages, indexed as page objects
```

- Ordinary pages remain user-owned Markdown files and are read by the index. The MVP only seeds the two special pages (`Library/Objects.md`, `config.md`).
- Entries are not Markdown pages. They are time-anchored objects.
- The object index is not canonical. It is rebuilt from the sidecar files and page files on demand.
- `.qs/` is hidden from the explorer. It contains both persistent user data (the capture log) and optional derived artifacts; back it up accordingly. `Library/` and `config.md` are visible special paths.
- The default `monospace/` vault is gitignored as a whole, so personal edits and PIM settings are not committed by agent work.

## Current boundaries

- The index is rebuilt synchronously on each inbox/capture command. This is fine for a small personal space; it will need incremental indexing later.
- `revision` is present on entries but there is no optimistic-concurrency conflict flow yet.
- Mentions are read-only text chips in the inbox; the Markdown editor does not decorate them yet.
- Taxonomy edits are not exposed in a form UI yet; edit the EDN block in `Library/Objects.md` directly. `objects/open-model` and `objects/open-config` are registered commands for opening these special pages.
- Dynamic schema, block-level objects, import/export and cross-space references are out of scope for this MVP.
