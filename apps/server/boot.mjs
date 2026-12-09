import { addClassPath, loadFile, loadString } from 'nbb'
import { fileURLToPath } from 'node:url'
import { existsSync, realpathSync } from 'node:fs'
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
async function loadCodeModules(modules) {
  const bindings = []
  for (const { dir, path, plugin } of modules) {
    const pluginDir = realpathSync(dir)
    const file = resolve(pluginDir, path)
    try {
      if (!CODE_MODULE.test(path) || isAbsolute(path) || !inside(pluginDir, file)) {
        throw new Error('code module must stay inside its plugin')
      }
      const source = realpathSync(file)
      if (!inside(pluginDir, source)) throw new Error('code module must stay inside its plugin')
      addSource(pluginDir)
      for (const candidate of [join(pluginDir, 'src'), join(pluginDir, 'modules')]) {
        if (existsSync(candidate) && inside(pluginDir, realpathSync(candidate))) addSource(candidate)
      }
      bindings.push({ value: await loadFile(source), plugin, path })
      console.log(`[quicksilver] bound module ${path} from ${plugin}`)
    } catch (error) {
      throw new Error(`[quicksilver] cannot load ${file}: ${error.message}`, { cause: error })
    }
  }
  return bindings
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
  addSource(join(ROOT, 'plugins/base/src'))
  addSource(source)
  const readPlan = await loadString(`
    (do (require '[qs.workbench.legacy-plan :as plan])
        (fn [dir] (plan/read-plan dir)))`)
  const describePlan = await loadString(`
    (fn [plan] (clj->js {:ok (:ok? plan) :diagnostics (:diagnostics plan)
                        :modules (qs.workbench.legacy-plan/code-modules plan)}))`)
  const plan = readPlan(pluginsDir)
  const description = describePlan(plan)
  if (!description.ok) throw new Error(`quicksilver: invalid browser definitions: ${description.diagnostics.join('; ')}`)
  await loadFile(entry)
  const modules = await loadCodeModules(description.modules)
  const { renderMarkdown } = await import('../../render.mjs')
  const bind = await loadString(`
    (fn [render plan bindings]
      (qs.workbench.host/bind-routes render plan
        (mapv (fn [binding] {:value (.-value binding)
                            :owner {:plugin (.-plugin binding) :definition-path (.-path binding)}}) bindings)))`)
  const routes = bind(renderMarkdown, plan, modules)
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
      addSource(join(ROOT, 'core/src'))
      addSource(join(ROOT, 'runtime/src'))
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
