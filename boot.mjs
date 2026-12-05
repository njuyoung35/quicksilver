/**
 * Boots the ClojureScript server in this Node process through nbb (SCI).
 *
 * `start(config)` loads `server/qs/main.cljs` once, then calls `qs.main/start`
 * with a keywordized config map and resolves once the HTTP listener is bound.
 * `stop()` closes the listener. One server per process.
 *
 * The JS edge also installs the Markdown renderer; Clojure code never imports
 * a third-party package directly.
 */
import { addClassPath, loadFile, loadString } from 'nbb'
import { fileURLToPath } from 'node:url'
import { renderMarkdown } from './render.mjs'

const SERVER_DIR = fileURLToPath(new URL('./server/', import.meta.url))
const MAIN_FILE = `${SERVER_DIR}qs/main.cljs`

let runtime
let loaded = false
let classpathAdded = false

/**
 * Starts the qs server.
 * @param config - `{ host, port, root, pluginsDir, registryFile, docsDir }`.
 * @returns the server handle `{ host, port, root, stop }`.
 */
export async function start(config) {
  if (runtime !== undefined) throw new Error('quicksilver: server is already running in this process')
  if (!classpathAdded) {
    addClassPath(SERVER_DIR)
    classpathAdded = true
  }
  if (!loaded) {
    await loadFile(MAIN_FILE)
    loaded = true
  }
  globalThis.__QS_RENDER__ = renderMarkdown
  globalThis.__QS_BOOT__ = config
  runtime = await loadString('(qs.main/start (js->clj (.-__QS_BOOT__ js/globalThis) :keywordize-keys true))')
  return runtime
}

/** Stops the running server, if any. */
export async function stop() {
  const current = runtime
  runtime = undefined
  if (current === undefined) return
  await current.stop()
}
