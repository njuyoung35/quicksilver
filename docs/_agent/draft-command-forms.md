---
title: Command arguments, palette forms and file command ownership
author: deepseek
date: 2026-12-06
status: implemented
---

# Command arguments + `qs-form.mod` draft

## 1. Ownership: file commands, not explorer commands

`explorer` is a **consumer**, not the owner of file mutations.

Rename the current explorer mutations to a `file:` namespace:

| before | after |
| --- | --- |
| `explorer:new-page` | `file:new-file` |
| `explorer:new-folder` | `file:new-folder` |
| `explorer:rename` | `file:rename` |
| `explorer:delete` | `file:delete` |
| `explorer:move-page` | `file:move` |

- `file:*` commands require explicit `space` and target arguments. They know
  nothing about selection, context menus or the explorer.
- Explorer menus/keybindings still exist, but they only **fill context**:
  folder/root → `parent`, page/folder → `path`, page → source path.
- `explorer` may keep UI-only commands for reveal/collapse later; it must not
  own `new file` / `new folder`.
- `navigation/open-page` remains the consumer command for opening a page.

## 2. Command argument contract

Extend `:args` from a simple type map to field descriptors, while accepting the
old shorthand.

```clojure
(commands/register!
 {:id "file:new-folder"
  :title "New folder"
  :category "File"
  :icon "folder-plus"
  :args
  {:space {:type :string :source :context :hidden true :required true}
   :parent {:type :folder :label "Parent" :source :context
            :default :current-dir :required true}
   :name {:type :string :label "Name" :widget :text
          :required true :placeholder "untitled"}}
  :form {:title "New folder" :submit "Create"}
  :handler ...})
```

Field descriptor:

| key | meaning |
| --- | --- |
| `:type` | `:string`, `:path`, `:folder`, `:boolean`, `:select` |
| `:widget` | `:text`, `:file-picker`, `:folder-picker`, `:confirm`, `:select` |
| `:source` | `:context`, `:selection`, `:current-page`, `:current-dir` |
| `:default` | literal or source keyword |
| `:required` | missing → form; must be non-empty |
| `:hidden` | context-only field, never rendered |
| `:when` | conditional field/command (when string) |
| `:placeholder` | input hint |
| `:validate` | `:file-name`, `:folder-name`, `:path` |
| `:options` | for select fields |

Compatibility: `{:space :string}` is normalized to
`{:type :string :required true}` for old commands.

## 3. Command invocation gateway

Add one client-side invocation path used by palette, explorer and future UI:

```text
invokeCommand(id, suppliedArgs, { surface })
  → metadata + current context
  → resolve defaults and context sources
  → normalize/validate args
  → if required args missing:
       open form (surface decides inline/modal)
       on submit → invokeCommand(id, filledArgs)
    else:
       executeCommand(id, args)
```

This keeps execution and argument collection separate.

- **Explorer**: supplies `parent`/`path`; a name field is collected by its
  inline row (the explorer is the consumer).
- **Palette**: supplies current space/page; missing fields open the generic
  form.
- **Context menu**: supplies the target; if a required field is still missing,
  the same form/inline collector opens. A context menu item never sends a
  half-valid command.
- **Future UI**: supplies context and uses the same gateway.

The command handler remains authoritative and validates again server-side.

## 4. Command palette flow

Normally, palette selection with no missing args executes immediately.

If required args are missing:

1. Resolve context defaults:
   - `space` = current space
   - `parent` = current page directory or root
   - `path` = selected/current item
   - `name` = current basename for rename, blank for create
2. Open the form with those values.
3. Submit executes the command with collected args.
4. Cancel returns to the palette (preserving query) or closes it.

Conditional behavior:

- Command-level `:when` controls whether the command is listed/actionable.
  Example: `editor/save` only when `currentPath != ''`.
- Missing args are **not** hidden by conditions; they become form fields.
- A field `:when` can hide it when context already supplies it.
- Unknown condition → false + diagnostic.
- A command whose required target cannot be resolved shows a picker field
  rather than failing silently.

## 5. `qs-form.mod`

`qs-form.mod` is a self-contained module that owns the generic command form
view and form semantics.

```clojure
(contributions/register!
 {:qs/module 1
  :id "qs-form"
  :title "Command forms"
  :version "0.1.0"
  :api 1
  :plugin-id "qs-workbench"
  :views
  [{:qs/view 1
    :id "command-form"
    :title "Command form"
    :type :form/command
    :props {:submit-label "Run"}
    :placements [{:container "overlay" :slot :items :order 30}]}]})
```

- The module registers the view/type; the Lit renderer lives in client source
  (same boundary as command palette/page picker).
- Form state is transient: `{command, fields, values, errors, source}`.
- The palette renders the form inline/stacked; another surface may open the
  same view in the overlay container.
- Fields are schema-driven; no command-specific JS.
- Widgets:
  - text (name/path)
  - file picker (pages)
  - folder picker (folders + root)
  - confirm
  - select/options
- Keyboard: first field focus, Tab order, Enter submit (when single-line),
  Escape cancel; validation errors stay in the form.
- Form submission emits a command event through the invocation gateway.

### Explorer inline mode

The same form schema can be rendered inline by the explorer:

- `qs-form` supports a `mode: :inline` presentation for text fields.
- Explorer uses inline for `file:new-file`/`file:new-folder`/`file:rename`.
- Palette uses the modal form.
- Both fill the same argument contract; no duplicate file command.

## 6. File command semantics

### `file:new-file`

Args: `space`, `parent`, `name`.
Creates a Markdown file in the target folder; `.md` appended if absent; opens
it. Existing inline editor remains the explorer consumer view.

### `file:new-folder`

Args: `space`, `parent`, `name`.
Creates a directory.

### `file:rename`

Args: `space`, `path`, `name`.
Renames page/folder; page keeps extension; current URL/path follows.

### `file:delete`

Args: `space`, `path`.
Moves to `.trash` after confirmation. The confirm is a form field/command
confirmation; it is not an explorer-only behavior.

### `file:move`

Args: `space`, `path`, `targetDir`.
Moves a page; drag and `M` remain explorer consumer gestures that fill
`targetDir` through the folder picker/move mode.

## 7. Migration plan

1. Add argument descriptors + invocation gateway and legacy normalization.
2. Rename `qs.commands.explorer` → `qs.commands.file`; rename commands and
   update explorer menus/keybindings.
3. Add `qs-form.mod` view and client form component; connect palette.
4. Explorer inline collection uses the same argument contract.
5. Update command palette namespace suggestions (`file:` now appears), docs,
   tests and terminology.
6. Remove `explorer/edit` effects from file commands; the consumer collects
   args before execution.

## 8. Implemented

- `file:*` namespace and explorer consumer model.
- argument descriptors, context defaults and invocation gateway.
- `qs-form.mod` + `qs-command-form`; palette modal form and explorer inline.
- `file:delete` confirmation in the form.
- `file:` namespace appears in palette namespace suggestions.
