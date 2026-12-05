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
import { existsSync, readdirSync, readFileSync } from 'node:fs'
import { join, resolve } from 'node:path'
import { renderMarkdown } from './render.mjs'

const SERVER_DIR = fileURLToPath(new URL('./server/', import.meta.url))
const MAIN_FILE = `${SERVER_DIR}qs/main.cljs`

let runtime
let loaded = false
let classpathAdded = false
let coreClasspathAdded = false
let codeModulesLoaded = false

const CODE_MODULE = /\.(clj|cljc|cljs)$/

/**
 * Loads `.clj*` modules listed in each plugin's `plugin.edn :modules`.
 * Code modules register their contributions (views/containers/commands) at
 * load time; EDN modules are handled by the server loader instead.
 */
async function loadCodeModules(config) {
  if (codeModulesLoaded) return
  codeModulesLoaded = true
  const pluginsDir = config?.pluginsDir
  if (!pluginsDir || !existsSync(pluginsDir)) return

  for (const entry of readdirSync(pluginsDir, { withFileTypes: true })) {
    if (!entry.isDirectory() || entry.name.startsWith('.') || entry.name.startsWith('_')) continue
    const pluginDir = join(pluginsDir, entry.name)
    const manifestFile = join(pluginDir, 'plugin.edn')
    if (!existsSync(manifestFile)) continue

    let modules = []
    try {
      const manifest = readFileSync(manifestFile, 'utf8')
      const json = await loadString(
        `(js/JSON.stringify (clj->js (select-keys (clojure.edn/read-string ${JSON.stringify(manifest)}) [:modules])))`,
      )
      modules = JSON.parse(json).modules ?? []
    } catch (error) {
      console.error(`[quicksilver] cannot read ${manifestFile}:`, error.message)
      continue
    }

    for (const rel of modules) {
      if (typeof rel !== 'string' || !CODE_MODULE.test(rel)) continue
      const file = join(pluginDir, rel)
      if (!existsSync(file)) {
        console.error(`[quicksilver] code module missing: ${file}`)
        continue
      }
      for (const dir of [pluginDir, join(pluginDir, 'src'), join(pluginDir, 'modules')]) {
        if (existsSync(dir)) addClassPath(`${dir}/`)
      }
      try {
        await loadFile(file)
        console.log(`[quicksilver] loaded module ${rel} from ${entry.name}`)
      } catch (error) {
        console.error(`[quicksilver] cannot load ${file}:`, error.message)
      }
    }
  }
}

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
  if (!coreClasspathAdded) {
    const defaultPluginsDir = fileURLToPath(new URL('./plugins/', import.meta.url))
    const pluginsDir = config?.pluginsDir ? resolve(config.pluginsDir) : defaultPluginsDir
    const coreSrc = join(pluginsDir, 'qs-workbench', 'src')
    if (existsSync(coreSrc)) {
      addClassPath(`${coreSrc}/`)
    } else {
      console.error(`[quicksilver] qs-workbench core source not found: ${coreSrc}`)
    }
    coreClasspathAdded = true
  }
  if (!loaded) {
    await loadFile(MAIN_FILE)
    loaded = true
  }
  globalThis.__QS_RENDER__ = renderMarkdown
  globalThis.__QS_BOOT__ = config
  await loadCodeModules(config)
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
