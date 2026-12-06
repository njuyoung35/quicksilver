---
author: deepseek
---
# Plugins, views and view containers

- **plugin** — a DSH bundle directory under `plugins/` (install/enable unit).
- `plugins/qs-workbench/` is the core plugin: its `src/qs/` hosts commands, contributions, spaces, pages and workbench assembly. `server/qs/` keeps HTTP/config/fs/modules/static.
- **view container** — a layout region and its rules (`view-containers/*.edn`).
- **view** — a UI unit placed into containers (`views/*.edn`).
- **module** — `.edn` or `.clj*`. Code modules register views/containers/commands at boot.

```text
plugins/qs-workbench/
  package.json                 # DSH metadata
  cordis.patch.yml             # host row
  plugin.edn                   # lists :view-containers and :views
  view-containers/
    titlebar.edn  lhs.edn  ilhs.edn  main.edn
    rhs.edn       bhs.edn  statusbar.edn  overlay.edn
  views/
    page-name.edn  space-switcher.edn  explorer.edn ...
  modules/
    qs-command-palette.mod.cljc  # view + palette/open command/shortcut
    qs-page-picker.mod.cljc      # picker view + picker/open
    qs-input-prefixes.mod.cljc   # / namespace prefix
    qs-form.mod.cljc             # schema-driven command form
  index.js
```

`plugin.edn`:

```clojure
{:qs/plugin 1
 :id "qs-workbench"
 :modules ["modules/qs-command-palette.mod.cljc"
           "modules/qs-page-picker.mod.cljc"
           "modules/qs-input-prefixes.mod.cljc"]
 :view-containers ["view-containers/titlebar.edn" ...]
 :views ["views/explorer.edn" ...]}
```

A container owns its size/layout:

```clojure
{:qs/container 1 :id "ilhs" :region :ilhs :layout :column
 :size {:width 280 :min-width 200 :max-width 420}
 :rules {:resizable true :scroll true}}
```

A container also defines its item/toolbar slots:

```clojure
:slots {:items {:layout :row :gap 8 :align :center}
        :toolbar {:position :end :gap 4}}
```

Toolbar items are views placed in `:slot :toolbar`; each container owns the
relative toolbar position (`start/end/top/bottom`).

A view declares what it is and where it goes:

```clojure
{:qs/view 1 :id "explorer" :type :explorer/tree :title "Explorer"
 :placements [{:container "ilhs" :slot :items :order 10}]}
```

- `:placements` put a view into a container's `:items` or `:toolbar`.
- `:props` is merged into the resolved item (buttons use `:title`/`:command`).
- Commands open overlays via effects (`:overlay/open`); register them in CLJC with `qs.commands/register!`.
- The server assembles containers/views into `/api/workbench` EDN; broken definitions show up in `:diagnostics`.
- Commands are registered programmatically in CLJC via `qs.commands/register!`; editor/workbench actions call `POST /api/commands`.
- `modules/qs-command-palette.mod.cljc` registers its own view/placement and `palette/open` (Ctrl-/). Long handlers receive a cancellation token (`:token ctx`).
- `plugins/qs-mobile/` contributes `:devices {:mobile {...}}` for full-width left/right drawers, hidden sidebars and dock-off default. Device rules are EDN in a code module.
- Validate with `qd plugin check plugins/<name>` and `qd module check <file.edn>`.
