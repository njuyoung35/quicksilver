import { addClassPath, loadFile, loadString } from 'nbb'
import { fileURLToPath } from 'node:url'
import { existsSync, readdirSync, readFileSync, realpathSync } from 'node:fs'
import { isAbsolute, join, relative, resolve, sep } from 'node:path'
import { DEFAULT_MODE, normalizeMode } from './profiles.mjs'

const ROOT = fileURLToPath(new URL('../../', import.meta.url))
const MAIN_FILE = fileURLToPath(new URL('./src/qs/main.cljs', import.meta.url))
const CODE_MODULE = /\.(clj|cljc|cljs)$/

let launch
let browserComposition
let starting = false
let runtime

function addSource(dir) {
  addClassPath(`${dir}${sep}`)
}

function inside(root, file) {
  const remainder = relative(root, file)
  return remainder !== '' && !isAbsolute(remainder) && remainder !== '..' && !remainder.startsWith(`..${sep}`)
}

/** Compatibility loader for trusted local browser plugins. Headless never calls it. */
async function loadCodeModules(pluginsDir) {
  const readModules = await loadString('(fn [text] (clj->js (:modules (clojure.edn/read-string text))))')
  const entries = readdirSync(pluginsDir, { withFileTypes: true })
  for (const entry of entries) {
    if (!entry.isDirectory() || entry.name.startsWith('.') || entry.name.startsWith('_')) continue
    const pluginDir = realpathSync(join(pluginsDir, entry.name))
    const manifestFile = join(pluginDir, 'plugin.edn')
    if (existsSync(join(pluginDir, '.qs-source-group')) || !existsSync(manifestFile)) continue

    let modules
    try {
      modules = readModules(readFileSync(manifestFile, 'utf8'))
      if (modules != null && !Array.isArray(modules)) throw new Error(':modules must be a vector')
    } catch (error) {
      console.error(`[quicksilver] cannot read ${manifestFile}:`, error.message)
      continue
    }

    for (const rel of modules ?? []) {
      if (typeof rel !== 'string' || !CODE_MODULE.test(rel)) continue
      const file = resolve(pluginDir, rel)
      try {
        if (isAbsolute(rel) || !inside(pluginDir, file)) throw new Error('module must stay inside its plugin')
        const source = realpathSync(file)
        if (!inside(pluginDir, source)) throw new Error('module must stay inside its plugin')
        addSource(pluginDir)
        for (const dir of [join(pluginDir, 'src'), join(pluginDir, 'modules')]) {
          if (existsSync(dir) && inside(pluginDir, realpathSync(dir))) addSource(dir)
        }
        await loadFile(source)
        console.log(`[quicksilver] loaded module ${rel} from ${entry.name}`)
      } catch (error) {
        console.error(`[quicksilver] cannot load ${file}:`, error.message)
      }
    }
  }
}

async function bindBrowser(pluginsDir) {
  if (browserComposition) {
    if (browserComposition.pluginsDir !== pluginsDir) {
      throw new Error('quicksilver: changing the browser plugin root requires a process restart')
    }
    return browserComposition.routes
  }
  const source = join(pluginsDir, 'qs-workbench', 'src')
  const entry = join(source, 'qs/workbench/host.cljs')
  if (!existsSync(entry)) throw new Error(`quicksilver: workbench browser host not found: ${entry}`)
  addSource(join(ROOT, 'runtime/src'))
  addSource(source)
  await loadFile(entry)
  await loadCodeModules(pluginsDir)
  const { renderMarkdown } = await import('../../render.mjs')
  const bind = await loadString('(fn [render] (fn [cfg] (qs.workbench.host/routes cfg render)))')
  const routes = bind(renderMarkdown)
  browserComposition = { pluginsDir, routes }
  return routes
}

/** Starts a Node application. A headless profile loads only data and transport sources. */
export async function start(config = {}) {
  if (starting || runtime) throw new Error('quicksilver: server is already running or starting in this process')
  starting = true
  try {
    const uiMode = normalizeMode(config.uiMode ?? DEFAULT_MODE, 'uiMode')
    const pluginsDir = resolve(config.pluginsDir ?? join(ROOT, 'plugins'))
    if (!launch) {
      addSource(join(ROOT, 'hosts/node/src'))
      addSource(join(ROOT, 'plugins/pim/src'))
      addSource(join(ROOT, 'apps/server/src'))
      await loadFile(MAIN_FILE)
      launch = await loadString('qs.main/start')
    }
    const routes = uiMode === 'headless' ? null : await bindBrowser(pluginsDir)
    const listener = await launch({ ...config, uiMode, pluginsDir }, routes)
    let closing
    const handle = { ...listener, stop() {
      closing ??= Promise.resolve().then(() => listener.stop()).finally(() => {
        if (runtime === handle) runtime = undefined
      })
      return closing
    } }
    runtime = handle
    return handle
  } finally {
    starting = false
  }
}

/** Stops the current listener, sharing the same shutdown as the instance handle. */
export async function stop() {
  await runtime?.stop()
}
