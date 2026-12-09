---
author: deepseek
---
# Plugins

A plugin is an identity/contribution unit. A bundle decides whether a plugin is selected; a plugin does not choose a UI mode.

## Workbench feature plugins

| Plugin | Contributions |
| --- | --- |
| `workbench-shell` | Layout containers, titlebar/statusbar, activity, layout controls |
| `workbench-explorer` | Explorer, search and calendar views |
| `workbench-editor` | Text editor view |
| `workbench-dock` | Overview and console views |
| `workbench-command-palette` | Command palette command/declaration and pure palette engine (matching, keybindings, collisions, chords) |
| `workbench-palette` | Page picker, input prefixes and command forms |
| `qs-mobile` | Mobile device layout feature |
| `qs-objects` | Objects inbox and read-only object projection |

The former `plugins/qs-workbench` directory and `plugins/qs-workbench/src` command/server code have been removed. Server-side workbench assembly, routing and product assets live in `bundles/qs-workbench`. Command implementations are in `bundles/qs-workbench/src/qs/commands`.

`templates/plugin-host` is the scaffolding source for new plugins; the old `plugins/hello` fixture has been removed.

## Manifest

Each plugin still uses the compatibility `plugin.edn` shape (`:qs/plugin`, `:id`, `:views`, `:view-containers`, `:modules`). The term **module** is retired as a user selection unit; `.mod.cljc` files are compatibility implementation/declaration inputs only. New work should add a plugin contribution or a bundle feature rather than creating a new module toggle.
