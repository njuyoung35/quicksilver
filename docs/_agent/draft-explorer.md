---
title: Explorer v2 — file-explorer interactions, menus and context shortcuts
author: deepseek
date: 2026-12-06
status: implemented; pending review
---

# Explorer v2 draft

## 1. Goal

Make the `explorer` view in `ilhs` behave like a real file explorer:

- folder context: new note, new folder, rename, delete
- page context: open, rename, move by drag, delete
- right-click context menus defined in EDN and extensible
- focused item: keyboard navigation, Enter, r, Delete, arrow keys
- every actionable visual is a command wrapper
- effective shortcut is shown on the right in muted color
- a view can bind/override a shortcut for its own context; e.g. while a
  folder is focused or its context menu is open, plain `N` creates a page

Non-goals for this iteration: multi-select, cut/copy/paste, folder drag,
file upload, trash browser UI, command palette grouping changes.

## 2. Focus and context state

Short answer: **last clicked + hovered is not enough.** They are useful axes,
but destructive commands and shortcuts need a few more, because keyboard
focus, selection, hover and an open context menu can all point at different
items.

We will model **five independent axes** plus a separate current-page state,
but the implementation keeps only two stored values and derives the rest at
event time.

### 2.0 Stored vs derived (production-slim)

| value | where it lives |
| --- | --- |
| `selection` | workbench store (`explorerSelection`) |
| `menu` | overlay/menu state (`contextMenu`: owner, target, items) |
| `visible` | layout/container state; derived from mounted DOM and drawer state |
| `focus` | `document.activeElement`; never mirrored in the store |
| `inputFocus` | derived from `event.target` / `activeElement` |
| `hover` | CSS `:hover` / component-local state; never lifted |

This avoids focus/blur synchronization bugs and hover dispatch noise. The
five-axis model is the **evaluator checklist**, not a global state tree.

### 2.1 Axes

| axis | meaning | lifetime | used for |
| --- | --- | --- | --- |
| `visible` | the view/container is actually rendered and on screen | layout/drawer state | gates menus and shortcuts |
| `focus` | keyboard focus; at most one view/item | follows Tab/click/arrows | `focusedView`, `view.*.focused` |
| `selection` | last committed item (click/arrow/right-click) | persists when focus leaves | target fallback, visual selection |
| `hover` | pointer is over an item | transient | hover affordances, drop target |
| `menu` | context menu is open and its anchor target | open → close | target override, context shortcuts |
| `input` | an editable text input has focus | input focus | suppress plain single-key actions |

`currentPath` remains a separate document state. Selecting a page in the
explorer and having that page open in the editor are related but not identical;
a folder can be selected without changing the current page.

### 2.2 Context keys

Expose VS Code-style context keys:

| key | true / value when |
| --- | --- |
| `view.explorer.visible` | explorer view is visible (including mobile drawer open) |
| `view.explorer.focused` | physical DOM focus is inside explorer (menu is separate) |
| `focusedView` | `"explorer"` or another view id |
| `container.ilhs.focused` | physical focus is inside ilhs |
| `inputFocus` | a text input/textarea/CodeMirror has focus |
| `editor.textFocus` | CodeMirror text has focus |
| `explorer.target.kind` | `folder`, `page`, `root` |
| `explorer.target.path` | selected/menu target path |
| `explorer.menu.open` | a context menu owned by explorer is open |
| `explorer.hover.kind` | hovered item kind (visual use only) |
| `explorer.selection.kind` | selected item kind |
| `menu.open` | any command menu is open |

`view.<id>.visible` and `view.<id>.focused` are generated for every view, not
just explorer. A context menu does **not** fake `view.explorer.focused`; it is
a separate overlay scope with `menu.owner`. `container.<id>.focused` remains
physical focus, for container-level commands.

### 2.3 Focus priority stack

Shortcut resolution does not use a numeric priority. It walks a **focus
scope stack** derived from the DOM and the open overlay:

```text
menu scope (owner=explorer, target=folder)
  → explorer view scope (target=folder anchor)
  → ilhs container scope
  → app scope
```

- `document.activeElement` and its `data-qs-scope` ancestors produce the DOM
  part of the stack.
- An open context menu adds a menu scope above it and re-adds its owner view
  scope when the menu is portaled outside the view.
- The topmost scope that has a matching keybinding wins. If it does not claim
  the key, resolution bubbles down.
- The menu scope delegates `N`/`r`/`Delete` to the owner view bindings with
  the menu anchor as target. Menu navigation keys (`↑/↓/Home/End/Enter/Esc`)
  are handled by the menu itself and never bubble to page bindings.
- Closing the menu removes its scope; focus returns to the anchor, and the
  explorer view scope becomes active again.

There is no `focus: true` flag to keep in sync, and no global `hover` target.

### 2.3 Target resolution

For an explorer context action, resolve the target in this order:

1. open context menu anchor
2. focused tree item
3. selection, if focus is somewhere in the explorer view
4. root of the space, if the explorer/ilhs container itself has focus
5. no target

Plain single-key bindings are disabled when `inputFocus` is true (for example
the filter input), so typing `N` filters rather than creating a page.

### 2.4 Focus examples

| state | `N` |
| --- | --- |
| editor text focused | types `n` |
| page A selected, hover page B, editor focused | types `n` |
| page A selected, hover page B, explorer focused | creates page in A's parent only if a page binding exists; draft has none |
| folder A focused | creates page in A |
| ilhs/explorer root focused | creates page at space root |
| folder A right-clicked, menu open | creates page in A |
| filter input focused | types `n` in the filter |
| ilhs hidden | no explorer action |

Hover is **never** the target of a destructive shortcut. Otherwise moving the
mouse over another file and pressing Delete would delete the wrong file.

### 2.5 State transitions

- click item → selection = item, focus = item; page click also opens
- arrow navigation → selection = focus = item
- click blank tree area → focus = tree/root, selection cleared → target root
- right-click item → selection = item, menu.anchor = item, focus moves to
  menu, and a menu scope is pushed above the explorer scope
- close menu → focus returns to anchor item; selection persists
- focus leaves explorer → `view.explorer.focused = false`; selection and
  current page persist
- pointer leaves → hover clears
- hide ilhs → `view.explorer.visible = false`; close menu; clear focus but keep
  selection
- filter input focus → `inputFocus = true`; single-letter context bindings off

### 2.6 When clause syntax

Use a small, safe VS Code-like expression subset, not `eval`:

```clojure
:when "view.explorer.visible && focusedView == 'explorer' && explorer.target.kind == 'folder'"
:when "explorer.menu.open && explorer.target.kind == 'folder'"
```

Supported: `!`, `&&`, `||`, `==`, `!=`, parentheses, booleans, quoted strings
and context keys. Unknown keys evaluate false and produce a diagnostic.
This keeps the EDN declarative while matching the VS Code mental model.

`view.explorer.visible` and `view.explorer.focused` are the dot-form
equivalents of your `.isVisible` / `.isFocused` idea; `focusedView` is the
VS Code-compatible companion.

**Alternative:** if you prefer stricter EDN, `:when` can be an EDN form
instead of a string. The string subset is the recommendation because it reads
like VS Code when clauses.

## 3. Interaction invariants

These rules apply to explorer, context menus, toolbar buttons and future UI.

1. **Command wrapper.** Every button/menu item/tree action carries a command
   id and invokes it through the existing `qs-command` path. No UI-specific
   filesystem mutations.
2. **Roving focus.** A tree is one tab stop. `ArrowUp/Down` moves focus;
   `ArrowRight` expands or enters, `ArrowLeft` collapses or goes to parent;
   `Home/End` go to first/last visible item. Focus is visually distinct from
   the current page.
3. **Context menu.** Right-click, `ContextMenu` key and `Shift+F10` open the
   menu for the target item. Arrow keys, Home/End, Enter, Escape work. Focus
   returns to the invoking item after close.
4. **Shortcut badge.** If the effective shortcut for a command exists in the
   current context, wrappers render a right-aligned muted `<kbd>` (e.g. `N`,
   `⇧N`, `r`, `Del`, `↵`). No shortcut means no badge.
5. **One active command context.** Explorer focus and an open context menu
   publish `{view, target, menu?}`. Context bindings resolve before global
   command keys.
6. **Danger styling.** Destructive items use the existing error/danger token,
   separated from normal items. Confirmation is required before delete.
7. **No hidden actions.** Menus list all applicable actions; unavailable items
   are absent (or disabled with a reason), not silently ignored.

## 4. View declaration (EDN)

The explorer view owns its menus and context keybindings. The server passes
these fields through; the client evaluates conditions against the live
explorer state.

```clojure
{:qs/view 1
 :id "explorer"
 :type :explorer/tree
 :placements [{:container "ilhs" :slot :items :order 10}]

 :menus
 [{:id "explorer/folder"
   :when [:target/kind :folder]
   :items
   [{:command "explorer:new-page"    :group "new"}
    {:command "explorer:new-folder"  :group "new"}
    {:separator true}
    {:command "explorer:rename"}
    {:command "explorer:delete" :danger true}]}

  {:id "explorer/page"
   :when [:target/kind :page]
   :items
   [{:command "navigation/open-page" :title "Open"}
    {:separator true}
    {:command "explorer:rename"}
    {:command "explorer:move-page" :title "Move to…"}
    {:command "explorer:delete" :danger true}]}

  {:id "explorer/root"
   :when [:target/kind :root]
   :items
   [{:command "explorer:new-page"}
    {:command "explorer:new-folder"}]}]

 :keybindings
 [{:key "N"       :command "explorer:new-page"   :when [:target/kind :folder]}
  {:key "N"       :command "explorer:new-page"   :when [:target/kind :root]}
  {:key "Shift-N" :command "explorer:new-folder" :when [:target/kind :folder]}
  {:key "Shift-N" :command "explorer:new-folder" :when [:target/kind :root]}
  {:key "r"       :command "explorer:rename"     :when [:target/kind :page]}
  {:key "r"       :command "explorer:rename"     :when [:target/kind :folder]}
  {:key "Delete"  :command "explorer:delete"     :when [:target/kind :page]}
  {:key "Delete"  :command "explorer:delete"     :when [:target/kind :folder]}
  {:key "M"       :command "explorer:move-page"  :when [:target/kind :page]}]}
```

### Condition forms

Start with a small, readable predicate language:

- `[:target/kind :page|:folder|:root]`
- `[:target/empty? true]`
- `[:target/path "prefix"]`
- `[:focus/view "explorer"]`
- `[:menu/open? true]`
- `[:space "monospace"]`

Unknown conditions evaluate false and produce a diagnostic. Conditions are
client-side because they depend on the focused/right-clicked target.

### Menu item fields

- `:command` required command id
- `:title` optional override; defaults to command title
- `:when` optional condition
- `:group` optional grouping/order key
- `:danger true` optional destructive styling
- `:separator true` separator row (no command)
- `:confirm` optional client confirmation text; command metadata may also
  supply a default confirmation

Menus are a view contribution, so a different explorer-like view can ship its
own menu without changing the client. The same generic menu runtime can later
render extension-contributed menus.

## 5. Command list (approval target)

New namespace: `explorer:`. All file mutations run on the server.

| id | UI label | target | behavior | context shortcut |
| --- | --- | --- | --- | --- |
| `explorer:new-page` | New page | folder/root | create untitled `.md`, inline name, open | `N` |
| `explorer:new-folder` | New folder | folder/root | create directory, inline name | `Shift+N` |
| `explorer:rename` | Rename | page/folder | inline rename, preserve extension | `r` |
| `explorer:delete` | Move to trash | page/folder | move to hidden `.trash`, confirm | `Delete` |
| `explorer:move-page` | Move to… | page | folder picker; drag is the fast path | `M` |
| `navigation/open-page` | Open | page | existing command | `Enter` (view binding) |

Routing rules:

- `N` is **not global**. It works only while explorer/target context is
  focused or a folder/root context menu is open. This avoids stealing `N`
  from the editor or a future global new-page command.
- `Shift+N` likewise context-only.
- `r`/`Delete` are context-only while explorer focus/menu is active.
- `M` exists as the keyboard path for move-to; drag is primary.
- Enter on a folder expands/collapses; Enter on a page opens.
- No `Ctrl+N`, because browsers reserve it; PWA behavior is inconsistent.

Folder delete: included in the draft (moves the subtree to `.trash`, after
confirmation). If you prefer empty-only or no folder delete, say so.

## 6. Shortcut resolution and display

Resolution order for a command invoked by a wrapper or a key press:

1. **View context binding**: active view + target + menu state
2. **View binding**: explorer-wide, future
3. **Command global `:key`** (existing metadata)
4. **App/editor shortcuts** (CodeMirror, etc.)

A view binding **overrides** a command's global shortcut only within its
context; it does not mutate command metadata. The wrapper asks a single
resolver for the effective shortcut and renders it. This is the
"view-declared context shortcut" model you preferred, not duplicate
conditional `:key`s in command metadata.

Examples:

- editor focused: `N` types `N`
- explorer folder focused: `N` creates a page in that folder
- folder context menu open: `N` creates a page in that folder
- page focused: `N` does nothing (no binding)
- command palette: shows command-global shortcut only; explorer context
  bindings are intentionally scoped, so they do not appear there

## 7. Explorer behavior

### Layout

- header: Explorer, page count, refresh/filter affordances
- filter input
- tree: folders/pages, current page highlight, focus ring
- footer hint: `N new · r rename · Del trash` (desktop)
- empty folder is a valid target for new page

### Click and focus

- single click page: open; folder: toggle
- focus follows click and keyboard
- right-click sets target and opens menu; does not navigate
- context menu blank/root right-click: root menu
- focus restoration after menu close
- current page row is distinct from focus row

### Inline edit

- new page/folder: temporary row at target folder; input focused; Enter
  commits, Escape cancels, empty/unchanged cancels
- rename: input replaces label; Enter commits, Escape cancels
- blur commits only when the name changed and is valid
- invalid/conflicting names show inline error and keep the input

### Drag move

- page rows draggable; folder/root rows are drop targets
- drop indicator on target
- drop into same folder is a no-op
- command `explorer:move-page` handles validation/collision
- folder drag is out of scope for this iteration

### Keyboard menu

- explicit keybinding (`N`, `r`, `Delete`) executes even while menu is open
- printable keys otherwise typeahead menu labels
- ArrowUp/Down skip separators/disabled items
- Escape closes; focus returns to target

## 8. Server/effects design

Add core file operations to `qs.spaces` (behind safe path resolution):

- `create-page!`, `create-folder!`, `rename!`, `move!`, `trash!`
- reject path traversal, invalid names and collisions
- hide dot directories (especially `.trash`) from `pages`/`folders`
- page operations preserve bytes exactly; rename only changes the path

Add `qs.commands.explorer` under the workbench core. Handlers return:

- refreshed `store/patch` with `pages`, `folders`, and affected current page
- `history/replace` for current page rename/move; `history/push` for new page
- `notify` for errors; `overlay/close` after menu actions
- `save/applied` semantics where relevant

Delete policy draft: move to `<space>/.trash/<timestamp>-<name>`; not shown in
the explorer. Permanent delete is a separate future command
(`explorer:delete-permanent`, likely `Shift+Delete`).

## 9. Generic UI work

- `qs-command-menu` generic context menu (focus, keyboard, shortcut badges)
- `qs-command-button`/existing button wrapper reads effective shortcut
- shared focus ring, menu item, separator, danger styles
- shortcut display utility (`N`, `⇧N`, `r`, `Del`, `↵`)
- no new shortcut system if the existing `matchShortcut` can be extended;
  context bindings feed the same matcher

## 10. Files likely touched

- `plugins/qs-workbench/views/explorer.edn` — menus/keybindings
- `client/src/components/explorer.js` — tree, focus, inline edit, dnd
- `client/src/components/menu.js` (new) — generic context menu
- `client/src/workbench.js` — context resolution and wrapper display
- `client/styles/input.css` — focus/menu/shortcut/drop styles
- `plugins/qs-workbench/src/qs/commands/explorer.cljs` (new)
- `plugins/qs-workbench/src/qs/spaces.cljs` — file operations
- server/client smoke + docs

## 11. Decisions

Approved:

- command list and context shortcuts, with **`r` instead of `F2`** for rename
- delete moves to `.trash`
- folder delete moves the subtree to `.trash`
- inline rename/new-name
- `N` does **not** create a sibling page when a page is focused

Confirmed and implemented:

- five-axis conceptual model, implemented as stored selection/menu + derived
  focus/input/visible/hover
- VS Code-like string `:when` subset
- context menu is a separate top focus scope, not a `focused=true` flag
- filter input focus suppresses plain single-key bindings
- `r` (not `F2`) for rename

Added: `client/src/when.js`, `client/src/components/context-menu.js`,
`plugins/qs-workbench/src/qs/commands/explorer.cljs`; explorer view EDN now
declares `:menus` and `:keybindings`. Smoke covers the context stack, inline
editing, file operations and menu shortcuts.
