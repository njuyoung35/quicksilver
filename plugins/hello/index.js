/**
 * Hello — example quicksilver feature plugin.
 *
 * The DSH-facing entry stays small: it loads the plugin's ClojureScript source
 * and hands activation to the `qs-plugin.hello` namespace. Feature logic lives
 * in ClojureScript; this file only wires the plugin lifecycle.
 *
 * Note: this example boots its own nbb runtime. A later milestone will let
 * plugins use the core server's shared runtime service instead.
 */
import { addClassPath, loadFile, loadString } from 'nbb'
import { fileURLToPath } from 'node:url'

const DIR = fileURLToPath(new URL('.', import.meta.url))
let loaded = false

export async function apply(ctx) {
  const logger = ctx.logger('hello')
  if (!loaded) {
    addClassPath(`${DIR}src`)
    await loadFile(`${DIR}src/qs_plugin/hello.cljs`)
    loaded = true
  }
  await loadString('(qs-plugin.hello/activate)')
  ctx.effect(() => () => {
    void loadString('(qs-plugin.hello/deactivate)')
  }, 'hello plugin')
  logger.info('hello plugin activated')
}
