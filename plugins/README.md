---
author: deepseek
---
# Plugins

The plugin is the identity/lifecycle unit. Features are additive capabilities inside a plugin. `module` is retired; `features/` replaces it.

## Current inventory

| Plugin | Features | Role |
| --- | --- | --- |
| `qs-workbench` | shell, explorer, editor, dock, palette, page-picker, form, input-prefixes, mobile | Product Workbench; browser adapter lives in `bundles/qs-workbench` |
| `qs-objects` | objects | Objects inbox/model/index domain surface |

## Layout

```text
plugins/<plugin-id>/
├─ plugin.edn              ; identity + :features map
├─ features/
│  ├─ <feature>.edn        ; data-only contribution
│  └─ <feature>.cljc       ; manifest + command/effect registration
├─ src/                    ; reusable implementation (engine, adapter)
├─ ui/                     ; optional browser adapter when the plugin owns it
└─ test/
```

Rules:

- Do not add `modules/` or `.mod.cljc`.
- A feature is additive; mutually exclusive UI host choices belong to a bundle/profile.
- Data contributions live in feature files; implementation lives in `src/`.
- No plugin-local `src/qs/workbench/<feature>.cljc` mirror tree. Use a flat, plugin-specific namespace/file such as `src/qs/workbench_palette.cljc`.
- New cross-plugin dependencies require a feature `:requires` entry and a composition diagnostic.
- `templates/plugin-host` is the scaffold for a new plugin.
