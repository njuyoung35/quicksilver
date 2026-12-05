/**
 * {{Name}} — quicksilver feature plugin.
 *
 * The JS entry stays light: it loads the plugin's ClojureScript and hands
 * activation to the `qs-plugin.{{ns}}` namespace. Feature logic belongs in
 * ClojureScript; effects (files, network, third-party packages) belong on the
 * JS edge.
 */
import { addClassPath, loadFile, loadString } from 'nbb'
import { fileURLToPath } from 'node:url'

const DIR = fileURLToPath(new URL('.', import.meta.url))
let loaded = false

export async function apply(ctx) {
  if (!loaded) {
    addClassPath(`${DIR}src`)
    await loadFile(`${DIR}src/qs_plugin/{{nsPath}}.cljs`)
    loaded = true
  }
  await loadString('(qs-plugin.{{ns}}/activate)')
  ctx.effect(() => () => {
    void loadString('(qs-plugin.{{ns}}/deactivate)')
  }, '{{name}} plugin')
}
