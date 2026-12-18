---
author: deepseek
status: feature architecture
date: 2026-12-09
human_read_pct: null
---
# Command palette

The palette is both a product surface and the **command catalog UI**. It is a feature of `qs-workbench`, not its own plugin. Command metadata, matching, keybindings and chords can evolve separately from layout assembly.

## Plugin location

```text
plugins/qs-workbench/
├─ plugin.edn
├─ features/palette.cljc              ; palette/open + overlay view
└─ src/qs/workbench_palette.cljc      ; pure engine
```

The palette is a feature of the single `qs-workbench` plugin; page picker, command form and input prefixes are sibling features.

Wiring:

- `bundles/qs-ui/bundle.edn` selects `qs-workbench` and trusts `features/palette.cljc`.
- `apps/qs/shadow-cljs.edn` adds `plugins/qs-workbench/src` to the browser build.
- `apps/qs/boot.mjs` adds the same source and feature files to nbb.
- `apps/qs/src/qs/ui/workbench/view.cljc` renders the palette.
- `apps/qs/src/qs/ui/workbench.cljs` owns focus, capture, persistence and execution side effects.

## Revision commands

When the active Space is listed in the host's `revisionSpaces`, the palette includes four `revision:` commands. They operate on the current page and open the existing RHS Inspector:

| Command ID | Effect |
| --- | --- |
| `revision/load-history` | open RHS and load page-scoped status/log |
| `revision/show-working-diff` | load the `HEAD..WORKING` diff for the current page |
| `revision/enable-manual` | POST `/revisions/init` with `manual` mode (write) |
| `revision/enable-managed` | POST `/revisions/init` with `managed` mode; server watcher begins (write) |
| `revision/snapshot` | POST a manual Git snapshot (write) |

They are hidden from Spaces not on the allowlist. The command handlers only emit effects; the browser performs the v1 request and drops stale responses. They do not auto-poll or modify the editor draft. See [Git revision store](../architecture/revision-git.md).

## Palette UX

```text
┌ Command palette ─────────────────────────────────────┐
│ Type a command                                       │
│ developer: Inspect Quicksilver                       │
│ objects:   Open object model              Ctrl+Shift+O│
│ palette:   Command palette                Ctrl+/     │
│ file:      New file                                  │
│                                      Ctrl+Enter Add  │
└──────────────────────────────────────────────────────┘
```

- Left: `<namespace>: <name>`
- Right: resolved keybinding in a dimmed color
- Footer: right-aligned `Ctrl+Enter` keybinding editor action; no `↑↓`/`Esc` prose
- Rows are separated by layout gap, not an interpunct
- Page search remains in the left drawer Search pane; the palette is command-focused

## Engine

`qs.workbench.command-palette` is pure and testable:

| Function | Purpose |
| --- | --- |
| `palette-commands` | runnable command catalog |
| `command-parts` | namespace/name split |
| `visible-commands` | query filter + matching mode |
| `all-keybindings` | command, view and local bindings |
| `command-keybinding` | resolved display key |
| `binding-conflicts` | collision lookup |
| `chord-step` | single/chord sequence state machine |

The `match-fns` map is the replacement point for matching algorithms. Current modes:

- `:fuzzy` — ordered subsequence of the command's id/namespace/title/category
- `:substring` (default) — literal substring
- `:token` — every whitespace token must occur

The App settings tab exposes the mode and persists `qs-runtime-palette-match` as EDN.

## Keybindings

Resolution order:

1. local user override (`:keybindings`)
2. command-level `:key`
3. matching view `:keybindings`

Local overrides are stored as EDN in `localStorage["qs-runtime-keybindings"]`; layout and matcher preference follow the same EDN rule (`qs-runtime-layout`, `qs-runtime-palette-match`).

```clojure
{"developer:inspect" "Ctrl+Alt+J"
 "editor/save" "Ctrl+S"}
```

The old JSON value is read once as a migration fallback. `persist-keybindings!` writes `pr-str`, not JSON.

### Add keybinding

`Ctrl+Enter` in the palette, or clicking the footer button, opens the keybinding sheet for the highlighted command:

1. press a key combination
2. see a conflict warning if the key is already in use
3. `Save`, `Clear`, or `Cancel`

Conflicts are computed by `binding-conflicts`, ignoring the command being edited and comparing `Mod-S` and `Ctrl-S` in display form. The Save button is disabled while a conflict remains.

### Chords

Chord syntax is a space-separated sequence:

```clojure
{"editor/save" "Ctrl-K Ctrl-S"}
```

`chord-step` returns `:execute`, `:pending` or `:none`; the runtime stores a `:chord` pending state with a 1.5s timeout. The engine is ready for chords; the current recorder captures a single combination, so chord authoring is currently EDN/config-level rather than a multi-key recorder UI.

## Keybinding scope

There are three scopes:

- **Global** — a command's own `:key` (e.g. `editor/save`).
- **View-scoped** — a view's `:keybindings` entry with `:when` (e.g. `N` in Explorer).
- **User** — a local override for a command.

The palette currently displays a resolved key for all three. View-scoped bindings are contextual; the `:when` AST is not evaluated by the display resolver. A future `binding-info` should return `{:key ... :scope :global|:view|:user :view-id ... :when ...}` and the UI should show a scope badge (e.g. `Explorer`) and only execute/conflict when that context is active. Collision checks should use the same scope-aware resolution to avoid false conflicts.

## Tooltips

Command-bound icon buttons render a custom tooltip:

```text
Command palette        Ctrl+/
```

The key is assembled at runtime from the palette engine, not hard-coded in the button. Tooltips are hidden on mobile where hover is unavailable.

## Matching research

The matcher is deliberately replaceable. Approaches seen in command palettes:

- **substring/prefix** — predictable, but misses abbreviations (`dmt` → Dark Mode Theme).
- **token matching** — every query word must occur; good for long command names.
- **subsequence fuzzy** — every query character in order; used by fzf/fzy-family and many palette implementations; needs scoring to avoid scattered hits.
- **contiguous/boundary-aware scoring** — rewards consecutive runs and word starts; fzf-style scorers use this. Some implementations have moved away from pure subsequence because long titles produce surprising matches.
- **edit distance (Levenshtein)** — useful for typos but noisy for command selection; better for search boxes than palettes.
- **indexed/BM25/trigram search** — for very large catalogs or content search; overkill for a command list that fits in memory.

Sources: [fuzzy search in VS Code/Chrome/Sublime](https://stackoverflow.com/questions/49138685/which-algorithm-is-used-to-implement-search-for-files-in-visual-studio-code-googl), [fzy_score](https://www.ruby-toolbox.com/projects/fzy_score), [command palette fuzzy matching overview](https://dev.to/wdsega/component-deep-dive-34-command-palette-the-cmdk-pattern-every-modern-app-needs-52k7), and a [contiguous-match ranking change](https://www.cubic.dev/pr/superset-sh/superset/pull/6923).

The current engine is intentionally small. The next step is to extract the scorer to a named strategy with acceptance fixtures, then let users choose it without changing the palette view.

## Alt+Enter reference

The "run without closing" idea is a common palette pattern, but QS explicitly borrows its **philosophy from Zed**: edit the command/context in place, then execute it without leaving the palette. Zed documents `Alt+Enter` as the oneshot-task action after editing a task command ([Zed tasks](https://zed.dev/docs/tasks)). Raycast’s action-panel and modified-Enter execution patterns are secondary references ([Raycast keyboard shortcuts](https://manual.raycast.com/keyboard-shortcuts)). For QS, treat `Alt+Enter` as a candidate "execute and keep the palette open" action, not as shipped behavior yet.

## Tests

- `apps/qs/test/qs/ui/workbench_test.cljs` — namespace labels, matching modes, conflicts, chords.
- `apps/qs/test/browser/workbench.spec.mjs` — palette rows, footer action, key capture, conflict warning, tooltips, persistence.
- `test/integration/server-smoke.mjs` — command catalog and palette payload.
