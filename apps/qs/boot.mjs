import { addClassPath, loadFile, loadString } from 'nbb'
import { fileURLToPath } from 'node:url'
import { readFileSync, realpathSync } from 'node:fs'
import { isAbsolute, join, relative, resolve, sep } from 'node:path'

const ROOT = fileURLToPath(new URL('../../', import.meta.url))
const MAIN_FILE = fileURLToPath(new URL('./src/qs/main.cljs', import.meta.url))
const SHIPPED_PLUGINS = join(ROOT, 'plugins')
const BUNDLE_FILE = join(ROOT, 'apps/qs/server.bundle.edn')
const PROFILE_DIR = join(ROOT, 'profiles')
const DEFAULT_PROFILE = 'web'
const PROFILE_ALIASES = new Map([['workbench', 'web'], ['server', 'headless']])
const providers = new Set(['node-http', 'pim-files', 'browser-workbench'])

let launch
let readEdnJson
let wrapProfile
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
async function bindFeatures(features, trusted) {
  const unresolved = new Map(Object.entries(trusted).flatMap(([plugin, paths]) =>
    paths.map(path => [`${plugin}/${path}`, { plugin, path }])))
  for (const { plugin, path } of features) {
    const ref = `${plugin}/${path}`
    if (!unresolved.delete(ref)) throw new Error(`quicksilver: unbound feature implementation ${ref}; data plugins cannot execute code`)
  }
  if (unresolved.size) throw new Error(`quicksilver: missing declared feature implementation ${unresolved.keys().next().value}`)

  const result = []
  for (const { path, plugin } of features) {
    const ref = `${plugin}/${path}`
    if (!implementations.has(ref)) {
      const root = realpathSync(join(SHIPPED_PLUGINS, plugin))
      const file = realpathSync(join(root, path))
      if (!inside(root, file)) throw new Error(`quicksilver: invalid implementation path for ${ref}`)
      implementations.set(ref, await loadFile(file))
      console.log(`[quicksilver] bound feature ${path} from ${plugin}`)
    }
    result.push({ value: implementations.get(ref), plugin, path })
  }
  return result
}

async function bindBrowser(pluginsDir, selection) {
  if (!browserAPI) {
    const source = join(ROOT, 'apps/qs/src')
    addSource(join(ROOT, 'packages/qs-base/src'))
    addSource(join(SHIPPED_PLUGINS, 'qs-objects', 'src'))
    addSource(join(SHIPPED_PLUGINS, 'qs-workbench', 'src'))
    addSource(source)
    const read = await loadString(`
      (do (require '[qs.workbench.legacy-plan :as plan])
          (fn [dir plugins] (plan/read-plan dir (js->clj plugins))))`)
    const describe = await loadString(`
      (fn [plan] (clj->js {:ok (:ok? plan) :diagnostics (:diagnostics plan)
                          :features (qs.workbench.legacy-plan/code-features plan)}))`)
    browserAPI = { read, describe }
  }
  const plan = browserAPI.read(pluginsDir, selection.plugins)
  const description = browserAPI.describe(plan)
  if (!description.ok || description.diagnostics.length) {
    throw new Error(`quicksilver: invalid browser definitions: ${description.diagnostics.join('; ')}`)
  }
  const features = await bindFeatures(description.features, selection['trusted-features'] ?? selection['trusted-modules'])
  if (!browserAPI.bind) {
    const { renderMarkdown } = await import('../../render.mjs')
    const bind = await loadString(`
      (do (require '[qs.workbench.host :as host])
          (fn [render plan bindings]
            (host/bind-routes render plan
              (mapv (fn [binding] {:value (.-value binding)
                                  :owner {:plugin (.-plugin binding) :definition-path (.-path binding)}}) bindings))))`)
    browserAPI.bind = (plan, features) => bind(renderMarkdown, plan, features)
  }
  return browserAPI.bind(plan, features)
}

function optionList(config, key) {
  const value = config[key] ?? []
  if (!Array.isArray(value) || value.some(item => typeof item !== 'string' || !item)) {
    throw new Error(`quicksilver: ${key} must be an array of non-empty strings`)
  }
  return value
}

function profileName(requested) {
  return PROFILE_ALIASES.get(requested) ?? requested
}

function readProfile(requested) {
  const id = profileName(requested ?? DEFAULT_PROFILE)
  const file = join(PROFILE_DIR, `${id}.edn`)
  const text = readFileSync(file, 'utf8')
  const value = (() => {
    try {
      return JSON.parse(readEdnJson(text))
    } catch (error) {
      throw new Error(`quicksilver: cannot read profile ${id}: ${error.message}`)
    }
  })()
  if (value.profile !== 1 || value.id !== id || !Array.isArray(value.bundles)) {
    throw new Error(`quicksilver: invalid profile ${id}`)
  }
  return { id, text, value }
}

/** Starts a Node application. Only selected providers may bind code or listen. */
export async function start(config = {}) {
  if (starting || runtime) throw new Error('quicksilver: server is already running or starting in this process')
  starting = true
  try {
    const requestedProfile = config.profile ?? DEFAULT_PROFILE
    const profile = profileName(requestedProfile)
    const pluginsDir = resolve(config.pluginsDir ?? SHIPPED_PLUGINS)
    if (!launch) {
      addSource(join(ROOT, 'packages/qs-core/src'))
      addSource(join(ROOT, 'packages/qs-base/src'))
      addSource(join(ROOT, 'packages/qs-runtime/src'))
      addSource(join(ROOT, 'packages/qs-host/src'))
      addSource(join(ROOT, 'packages/qs-revision/src'))
      addSource(join(ROOT, 'packages/qs-pim/src'))
      addSource(join(ROOT, 'apps/qs/src'))
      readEdnJson = await loadString('(fn [text] (js/JSON.stringify (clj->js (clojure.edn/read-string text))))')
      wrapProfile = await loadString('(fn [id text] (pr-str {:profiles {(keyword id) (clojure.edn/read-string text)}}))')
      resolveComposition = await loadString(`
        (do (require '[qs.runtime.composition :as composition])
            (fn [texts profile disabled extras]
              (let [docs (mapv clojure.edn/read-string texts)
                    merge-doc (fn [a b]
                                (merge-with (fn [x y] (if (and (map? x) (map? y)) (merge x y) y)) a b))
                    doc (reduce merge-doc {} docs)]
                (clj->js (composition/resolve-profile doc (keyword profile)
                                                      (js->clj disabled) (js->clj extras))))))`)
    }
    const profileDoc = readProfile(profile)
    const rootText = readFileSync(BUNDLE_FILE, 'utf8')
    const readCatalog = await loadString('(fn [text] (clj->js (:catalog (clojure.edn/read-string text))))')
    const catalog = readCatalog(rootText)
    const bundleTexts = [rootText, ...catalog.map(path => readFileSync(resolve(ROOT, 'apps/qs', path), 'utf8'))]
    const documentTexts = [...bundleTexts, wrapProfile(profile, profileDoc.text)]
    const selection = resolveComposition(documentTexts, profile,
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
    const listener = await launch({ ...config, profile, pluginsDir }, routes)
    let closing
    const handle = { ...listener,
      inspect: () => ({ ...listener.inspect(), profile, bundles: selection.bundles.slice(), features: selection.features.slice() }),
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
