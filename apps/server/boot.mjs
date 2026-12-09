import { addClassPath, loadFile, loadString } from 'nbb'
import { fileURLToPath } from 'node:url'
import { readFileSync, realpathSync } from 'node:fs'
import { isAbsolute, join, relative, resolve, sep } from 'node:path'
import { DEFAULT_MODE, normalizeMode } from './profiles.mjs'

const ROOT = fileURLToPath(new URL('../../', import.meta.url))
const MAIN_FILE = fileURLToPath(new URL('./src/qs/main.cljs', import.meta.url))
const SHIPPED_PLUGINS = join(ROOT, 'plugins')
const providers = new Set(['node-http', 'pim-files', 'browser-workbench'])

let launch
let resolveComposition
let browserAPI
const implementations = new Map()
let starting = false
let runtime

function addSource(dir) {
  addClassPath(`${dir}${sep}`)
}

function inside(root, file) {
  const remainder = relative(root, file)
  return remainder !== '' && !isAbsolute(remainder) && remainder !== '..' && !remainder.startsWith(`..${sep}`)
}

/** Resolve only bindings shipped with this app; configured plugin roots own EDN, not executable code. */
async function bindModules(modules, trusted) {
  const unresolved = new Map(Object.entries(trusted).flatMap(([plugin, paths]) =>
    paths.map(path => [`${plugin}/${path}`, { plugin, path }])))
  for (const { plugin, path } of modules) {
    const ref = `${plugin}/${path}`
    if (!unresolved.delete(ref)) throw new Error(`quicksilver: unbound code module ${ref}; data plugins cannot execute code`)
  }
  if (unresolved.size) throw new Error(`quicksilver: missing declared code module ${unresolved.keys().next().value}`)

  const result = []
  for (const { path, plugin } of modules) {
    const ref = `${plugin}/${path}`
    if (!implementations.has(ref)) {
      const root = realpathSync(join(SHIPPED_PLUGINS, plugin))
      const file = realpathSync(join(root, path))
      if (!inside(root, file)) throw new Error(`quicksilver: invalid implementation path for ${ref}`)
      implementations.set(ref, await loadFile(file))
      console.log(`[quicksilver] bound module ${path} from ${plugin}`)
    }
    result.push({ value: implementations.get(ref), plugin, path })
  }
  return result
}

async function bindBrowser(pluginsDir, selection) {
  if (!browserAPI) {
    const source = join(SHIPPED_PLUGINS, 'qs-workbench', 'src')
    addSource(join(ROOT, 'plugins/base/src'))
    addSource(join(SHIPPED_PLUGINS, 'qs-objects', 'src'))
    addSource(source)
    const read = await loadString(`
      (do (require '[qs.workbench.legacy-plan :as plan])
          (fn [dir plugins] (plan/read-plan dir (js->clj plugins))))`)
    const describe = await loadString(`
      (fn [plan] (clj->js {:ok (:ok? plan) :diagnostics (:diagnostics plan)
                          :modules (qs.workbench.legacy-plan/code-modules plan)}))`)
    browserAPI = { read, describe }
  }
  const plan = browserAPI.read(pluginsDir, selection.plugins)
  const description = browserAPI.describe(plan)
  if (!description.ok || description.diagnostics.length) {
    throw new Error(`quicksilver: invalid browser definitions: ${description.diagnostics.join('; ')}`)
  }
  const modules = await bindModules(description.modules, selection['trusted-modules'])
  if (!browserAPI.bind) {
    const { renderMarkdown } = await import('../../render.mjs')
    const bind = await loadString(`
      (do (require '[qs.workbench.host :as host])
          (fn [render plan bindings]
            (host/bind-routes render plan
              (mapv (fn [binding] {:value (.-value binding)
                                  :owner {:plugin (.-plugin binding) :definition-path (.-path binding)}}) bindings))))`)
    browserAPI.bind = (plan, modules) => bind(renderMarkdown, plan, modules)
  }
  return browserAPI.bind(plan, modules)
}

function optionList(config, key) {
  const value = config[key] ?? []
  if (!Array.isArray(value) || value.some(item => typeof item !== 'string' || !item)) {
    throw new Error(`quicksilver: ${key} must be an array of non-empty strings`)
  }
  return value
}

/** Starts a Node application. Only selected providers may bind code or listen. */
export async function start(config = {}) {
  if (starting || runtime) throw new Error('quicksilver: server is already running or starting in this process')
  starting = true
  try {
    const uiMode = normalizeMode(config.uiMode ?? DEFAULT_MODE, 'uiMode')
    const pluginsDir = resolve(config.pluginsDir ?? SHIPPED_PLUGINS)
    if (!launch) {
      addSource(join(ROOT, 'core/src'))
      addSource(join(ROOT, 'runtime/src'))
      addSource(join(ROOT, 'hosts/node/src'))
      addSource(join(SHIPPED_PLUGINS, 'pim', 'src'))
      addSource(join(ROOT, 'apps/server/src'))
      resolveComposition = await loadString(`
        (do (require '[qs.runtime.composition :as composition])
            (fn [text profile disabled extras]
              (clj->js (composition/resolve-profile (clojure.edn/read-string text) profile
                                                    (js->clj disabled) (js->clj extras)))))`)
    }
    const selection = resolveComposition(readFileSync(join(ROOT, 'bundles/server.edn'), 'utf8'), uiMode,
      optionList(config, 'disabledFeatures'), optionList(config, 'dataPlugins'))
    if (!selection.providers.includes('node-http') || !selection.providers.includes('pim-files') ||
        selection.providers.some(provider => !providers.has(provider))) {
      throw new Error('quicksilver: unsupported provider composition')
    }
    const routes = selection.providers.includes('browser-workbench') ? await bindBrowser(pluginsDir, selection) : null
    if (!launch) {
      await loadFile(MAIN_FILE)
      launch = await loadString('qs.main/start')
    }
    const listener = await launch({ ...config, uiMode, pluginsDir }, routes)
    let closing
    const handle = { ...listener,
      inspect: () => ({ ...listener.inspect(), profile: uiMode, bundles: selection.bundles.slice(), features: selection.features.slice() }),
      stop() {
        closing ??= Promise.resolve().then(() => listener.stop()).finally(() => {
          if (runtime === handle) runtime = undefined
        })
        return closing
      },
    }
    runtime = handle
    return handle
  } finally {
    starting = false
  }
}

export async function stop() {
  await runtime?.stop()
}
