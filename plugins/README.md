---
author: deepseek
---
# Feature plugins

Every subdirectory here is an independent DSH bundle (a feature plugin):

```
plugins/<name>/
  package.json      required: DSH bundle manifest, name, version, dsh.bundle.patch
  cordis.patch.yml  required: inserts the plugin row
  plugin.edn        quicksilver manifest (EDN): id, title, version, api, entry
  index.js          light JS entry: loads the plugin's ClojureScript
  src/qs_plugin/    the actual plugin code in ClojureScript
```

`hello/` is the reference example and doubles as the template: copy it,
rename the package (`@qs/<name>`), the row id, `plugin.edn`, and the
namespace, then install it as its own bundle.

Discovery reads this directory and `registry/index.json`; see
`GET /api/discovery` on a running server.
