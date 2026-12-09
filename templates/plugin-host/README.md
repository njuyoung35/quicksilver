---
author: deepseek
---
# {{Name}}

A Quicksilver plugin scaffold generated from `templates/plugin-host`.

| File | Role |
| --- | --- |
| `package.json` | Bundle metadata |
| `cordis.patch.yml` | DSH row insertion |
| `plugin.edn` | Plugin identity and contributions |
| `views/example.edn` | Declarative contribution example |
| `index.js` | DSH host entry |
| `src/qs_plugin/{{nsPath}}.cljs` | Optional trusted host adapter |

`module` is retired as a public selection term. Add a plugin contribution or a bundle feature; do not create a module toggle. The legacy `.mod.cljc` reader remains only for existing manifests.

```sh
qd check .
```

Select the plugin in a QS bundle/profile; installation alone does not auto-activate code. Keep executable bindings explicit and trusted.
