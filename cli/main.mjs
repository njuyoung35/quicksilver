/**
 * quicksilver CLI implementation.
 *
 * The CLI is dependency-free except for `nbb`, which it uses only to parse
 * `plugin.edn` (EDN) during `dev check`. Everything else is plain Node.
 */
import { cp, readFile, readdir, rename, writeFile } from 'node:fs/promises'
import { existsSync } from 'node:fs'
import { createRequire } from 'node:module'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const REPO = fileURLToPath(new URL('..', import.meta.url))
const TEMPLATES = join(REPO, 'templates')
const NAME_RE = /^[a-z][a-z0-9]*(?:-[a-z0-9]+)*$/
const TEXT_EXTENSIONS = new Set(['.json', '.yml', '.yaml', '.edn', '.js', '.mjs', '.cljs', '.md'])

/** CLI entry point. */
export async function main(argv) {
  const [command, ...rest] = argv
  if (command === undefined || command === 'help' || command === '--help' || command === '-h') return help()
  if (command === 'version' || command === '--version') return console.log('qs cli 0.1.0')
  if (command === 'dev') return dev(rest)
  console.error(`qs: unknown command "${command}"`)
  help()
  process.exitCode = 1
}

async function dev(argv) {
  const [command, ...rest] = argv
  if (command === undefined || command === 'help' || command === '--help') return devHelp()
  if (command === 'new') return newPlugin(rest)
  if (command === 'check') return check(rest)
  if (command === 'list') return listTemplates()
  if (command === 'module') return moduleDev(rest)
  if (command === 'plugin') return pluginDev(rest)
  console.error(`qs dev: unknown command "${command}"`)
  devHelp()
  process.exitCode = 1
}

function help() {
  console.log(`qs — quicksilver CLI

usage:
  qs dev new <name> [--dir <dir>]   create a plugin from templates/plugin-host
  qs dev check [dir|file.edn]       validate a plugin or a module (default: .)
  qs dev module check <file.edn>    validate one module
  qs dev plugin check <dir>         validate a plugin directory
  qs dev list                       list plugin templates

  qd <command>                      alias for qs dev <command>

examples:
  qd new notes-widget
  qd check plugins/qs-workbench
`)
}

function devHelp() {
  console.log(`qs dev — developer commands

  new <name> [--dir <dir>]   create a plugin package from a template
  check [dir|file.edn]       validate a plugin directory or one module file
  module check <file.edn>    validate one module
  plugin check <dir>         validate one plugin directory
  list                       list available templates
`)
}

async function listTemplates() {
  if (!existsSync(TEMPLATES)) return console.log('no templates')
  const entries = await readdir(TEMPLATES, { withFileTypes: true })
  for (const entry of entries) {
    if (entry.isDirectory()) console.log(entry.name)
  }
}

function titleCase(name) {
  return name.split('-').map((part) => part.charAt(0).toUpperCase() + part.slice(1)).join(' ')
}

async function newPlugin(argv) {
  const name = argv[0]
  if (name === undefined) throw new Error('usage: qs dev new <name> [--dir <dir>]')
  if (!NAME_RE.test(name)) throw new Error(`invalid plugin name "${name}" (use kebab-case: my-plugin)`)

  const dirIndex = argv.indexOf('--dir')
  const target = dirIndex === -1 ? join(REPO, 'plugins', name) : resolve(argv[dirIndex + 1] ?? '')
  if (dirIndex !== -1 && argv[dirIndex + 1] === undefined) throw new Error('--dir needs a value')
  if (existsSync(target)) {
    const existing = await readdir(target)
    if (existing.length > 0) throw new Error(`${target} already exists and is not empty`)
  }

  const template = join(TEMPLATES, 'plugin-host')
  if (!existsSync(template)) throw new Error(`template not found: ${template}`)
  await cp(template, target, { recursive: true })

  const tokens = {
    name,
    Name: titleCase(name),
    package: `@qs/${name}`,
    ns: name,
    nsPath: name.replaceAll('-', '_'),
  }

  for await (const file of walk(target)) {
    if (file.endsWith('plugin.cljs')) {
      await rename(file, join(dirname(file), `${tokens.nsPath}.cljs`))
    }
  }
  for await (const file of walk(target)) {
    if (!TEXT_EXTENSIONS.has(extname(file))) continue
    let content = await readFile(file, 'utf8')
    for (const [token, value] of Object.entries(tokens)) {
      content = content.replaceAll(`{{${token}}}`, value)
    }
    await writeFile(file, content)
  }

  console.log(`created ${target}`)
  console.log('next:')
  console.log(`  qd check ${target}`)
}

function extname(file) {
  const index = file.lastIndexOf('.')
  return index === -1 ? '' : file.slice(index)
}

async function* walk(dir) {
  for (const entry of await readdir(dir, { withFileTypes: true })) {
    const full = join(dir, entry.name)
    if (entry.isDirectory()) yield* walk(full)
    else yield full
  }
}

async function moduleDev(argv) {
  const [command, ...rest] = argv
  if (command === 'check') {
    if (rest[0] === undefined) throw new Error('usage: qs dev module check <file.edn>')
    return checkModuleFile(resolve(rest[0]))
  }
  console.log('qs dev module — module commands\n\n  check <file.edn>   validate one module')
}

async function pluginDev(argv) {
  const [command, ...rest] = argv
  if (command === 'check') return check(rest)
  console.log('qs dev plugin — plugin commands\n\n  check <dir>   validate one plugin directory')
}

async function check(argv) {
  const target = resolve(argv[0] ?? '.')
  if (target.endsWith('.edn')) return checkModuleFile(target)
  const dir = target
  const problems = []
  const notes = []
  const ok = (message) => notes.push(['ok', message])
  const warn = (message) => problems.push(['warn', message])
  const fail = (message) => problems.push(['error', message])

  const packageFile = join(dir, 'package.json')
  let pkg
  try {
    pkg = JSON.parse(await readFile(packageFile, 'utf8'))
    ok(`package.json: ${pkg.name ?? '(no name)'}@${pkg.version ?? '(no version)'}`)
  } catch (error) {
    fail(`package.json을 읽을 수 없습니다: ${error.message}`)
    return report(problems, notes)
  }
  if (typeof pkg.name !== 'string' || pkg.name.length === 0) fail('package.json에 name이 없습니다')
  if (typeof pkg.version !== 'string' || pkg.version.length === 0) fail('package.json에 version이 없습니다')

  const ednFile = join(dir, 'plugin.edn')
  let discoveredManifest = null
  if (existsSync(ednFile)) {
    try {
      discoveredManifest = await parseEdn(ednFile)
    } catch {
      // The full manifest diagnostic is emitted below.
    }
  }
  const featurePlugin = Boolean(discoveredManifest?.features)

  if (!featurePlugin && typeof pkg.dsh?.bundle?.patch !== 'string') fail('package.json에 dsh.bundle.patch가 없습니다')

  const patchRel = pkg.dsh?.bundle?.patch
  if (typeof patchRel === 'string') {
    const patchFile = join(dir, patchRel)
    if (!existsSync(patchFile)) {
      fail(`패치 파일이 없습니다: ${patchRel}`)
    } else {
      const patch = await readFile(patchFile, 'utf8')
      if (!patch.includes('insert:')) fail(`${patchRel}에 insert 항목이 없습니다`)
      else if (typeof pkg.name === 'string' && !patch.includes(pkg.name)) {
        fail(`${patchRel}가 패키지 이름(${pkg.name})을 마운트하지 않습니다`)
      } else ok(`${patchRel}: insert 확인`)
    }
  }

  const indexFile = join(dir, pkg.exports?.['.'] ?? 'index.js')
  if (!featurePlugin && !existsSync(indexFile)) warn('index.js(또는 exports["."]) 파일이 없습니다')

  if (!existsSync(ednFile)) {
    fail('plugin.edn이 없습니다')
  } else {
    try {
      const manifest = await parseEdn(ednFile)
      if (manifest.plugin) {
        if (typeof manifest.id !== 'string' || manifest.id.length === 0) fail('plugin.edn에 :id가 없습니다')
        const views = Array.isArray(manifest.views) ? manifest.views : []
        const containers = Array.isArray(manifest['view-containers']) ? manifest['view-containers'] : []
        const modules = Array.isArray(manifest.modules) ? manifest.modules : []
        const features = manifest.features && typeof manifest.features === 'object'
          ? Object.entries(manifest.features)
          : []
        if (views.length + containers.length + modules.length + features.length === 0) {
          fail('plugin.edn에 :views, :view-containers, :modules 또는 :features가 없습니다')
        }

        for (const [id, spec] of features) {
          if (!spec || typeof spec.source !== 'string') {
            fail(`feature ${id}: :source가 없습니다`)
            continue
          }
          const sourceFile = join(dir, spec.source)
          if (!existsSync(sourceFile)) {
            fail(`feature ${id}: source 파일이 없습니다: ${spec.source}`)
            continue
          }
          if (/\.(clj|cljc|cljs)$/i.test(spec.source)) {
            ok(`feature ${id}: code feature`)
            continue
          }
          try {
            const feature = await parseEdn(sourceFile)
            if (!feature.feature) {
              fail(`feature ${id}: :qs/feature 1이 없습니다`)
              continue
            }
            const contributions = feature.contributes ?? {}
            const contributionCount = (Array.isArray(contributions.views) ? contributions.views.length : 0) +
              (Array.isArray(contributions['view-containers']) ? contributions['view-containers'].length : 0)
            if (contributionCount === 0) fail(`feature ${id}: contributes가 비어 있습니다`)
            else ok(`feature ${id}: ${contributionCount} contributions`)
          } catch (error) {
            fail(`feature ${id}: EDN 파싱 실패: ${error.message}`)
          }
        }

        for (const rel of containers) {
          if (typeof rel !== 'string') { fail('container 경로가 문자열이 아닙니다'); continue }
          const file = join(dir, rel)
          if (!existsSync(file)) { fail(`container 파일이 없습니다: ${rel}`); continue }
          try {
            const def = await parseEdn(file)
            if (!def.container) { fail(`${rel}: :qs/container 1이 없습니다`); continue }
            const missing = []
            if (typeof def.id !== 'string' || def.id.length === 0) missing.push(':id')
            if (typeof def.region !== 'string') missing.push(':region')
            if (typeof def.layout !== 'string') missing.push(':layout')
            if (missing.length > 0) fail(`${rel}: 필수 필드 없음 ${missing.join(', ')}`)
            else ok(`${rel}: container ${def.id}`)
          } catch (error) {
            fail(`${rel}: EDN 파싱 실패: ${error.message}`)
          }
        }

        for (const rel of views) {
          if (typeof rel !== 'string') { fail('view 경로가 문자열이 아닙니다'); continue }
          const file = join(dir, rel)
          if (!existsSync(file)) { fail(`view 파일이 없습니다: ${rel}`); continue }
          try {
            const def = await parseEdn(file)
            if (!def.view) { fail(`${rel}: :qs/view 1이 없습니다`); continue }
            const missing = []
            if (typeof def.id !== 'string' || def.id.length === 0) missing.push(':id')
            if (typeof def.title !== 'string' || def.title.length === 0) missing.push(':title')
            if (typeof def.type !== 'string') missing.push(':type')
            if (!Array.isArray(def.placements)) missing.push(':placements')
            if (missing.length > 0) {
              fail(`${rel}: 필수 필드 없음 ${missing.join(', ')}`)
              continue
            }
            const invalid = def.placements.filter((placement) =>
              !placement || typeof placement.container !== 'string' || !['items', 'toolbar'].includes(placement.slot))
            if (invalid.length > 0) fail(`${rel}: placement에 :container와 :slot(:items|:toolbar)가 필요합니다`)
            else ok(`${rel}: view ${def.id} (${def.placements.length} placements)`)
          } catch (error) {
            fail(`${rel}: EDN 파싱 실패: ${error.message}`)
          }
        }

        for (const rel of modules) {
          if (typeof rel !== 'string') { fail('module 경로가 문자열이 아닙니다'); continue }
          const moduleFile = join(dir, rel)
          if (!existsSync(moduleFile)) { fail(`module 파일이 없습니다: ${rel}`); continue }
          if (/\.(clj|cljc|cljs)$/i.test(rel)) {
            ok(`${rel}: code module (loaded at boot)`)
            continue
          }
          try {
            const mod = await parseEdn(moduleFile)
            if (!mod.module) { fail(`${rel}: :qs/module 1이 없습니다`); continue }
            const moduleProblems = []
            if (typeof mod.id !== 'string' || mod.id.length === 0) moduleProblems.push(':id')
            if (typeof mod.title !== 'string' || mod.title.length === 0) moduleProblems.push(':title')
            if (typeof mod.version !== 'string' || mod.version.length === 0) moduleProblems.push(':version')
            if (!Number.isInteger(mod.api)) moduleProblems.push(':api')
            if (moduleProblems.length > 0) fail(`${rel}: 필수 필드 없음 ${moduleProblems.join(', ')}`)
            else ok(`${rel}: module ${mod.id}`)
            if (mod.host?.source && !existsSync(join(dir, mod.host.source))) {
              fail(`${rel}: :host source 파일이 없습니다: ${mod.host.source}`)
            }
          } catch (error) {
            fail(`${rel}: EDN 파싱 실패: ${error.message}`)
          }
        }
      } else {
        if (typeof manifest.id !== 'string' || manifest.id.length === 0) fail('plugin.edn에 :id가 없습니다')
        if (!Number.isInteger(manifest.api)) warn('plugin.edn에 :api 정수가 없습니다')
        if (typeof manifest.entry !== 'string') warn('plugin.edn에 :entry가 없습니다')
        if (typeof manifest.source === 'string') {
          const sourceFile = join(dir, manifest.source)
          if (!existsSync(sourceFile)) {
            fail(`:source 파일이 없습니다: ${manifest.source}`)
          } else if (typeof manifest.entry === 'string') {
            const source = await readFile(sourceFile, 'utf8')
            if (!source.includes(`(ns ${manifest.entry}`)) {
              warn(`:entry(${manifest.entry})와 소스의 ns 선언이 다릅니다`)
            } else ok(`plugin.edn: ${manifest.id} → ${manifest.entry}`)
          }
        } else {
          warn('plugin.edn에 :source가 없습니다')
        }
      }
      const requires = Array.isArray(manifest.requires) ? manifest.requires : []
      for (const requirement of requires) {
        const packageName = requirement.package
        if (typeof packageName !== 'string') continue
        try {
          createRequire(join(REPO, 'package.json')).resolve(packageName)
        } catch {
          warn(`의존 패키지를 찾을 수 없습니다: ${packageName}`)
        }
      }
    } catch (error) {
      fail(`plugin.edn 파싱 실패: ${error.message}`)
    }
  }

  return report(problems, notes)
}

async function checkModuleFile(file) {
  const problems = []
  const notes = []
  const ok = (message) => notes.push(['ok', message])
  const fail = (message) => problems.push(['error', message])
  if (/\.(clj|cljc|cljs)$/i.test(file)) {
    if (!existsSync(file)) fail(`code module 파일이 없습니다: ${file}`)
    else ok(`code module: ${file.split('/').pop()} (programmatic registration)`)
    return report(problems, notes)
  }
  try {
    const mod = await parseEdn(file)
    if (mod.plugin) {
      fail('plugin.edn은 디렉터리 검사로 확인하세요: qs dev check <dir>')
    } else if (mod.view) {
      const missing = []
      if (typeof mod.id !== 'string' || mod.id.length === 0) missing.push(':id')
      if (typeof mod.title !== 'string' || mod.title.length === 0) missing.push(':title')
      if (typeof mod.type !== 'string') missing.push(':type')
      if (!Array.isArray(mod.placements)) missing.push(':placements')
      if (missing.length > 0) fail(`필수 필드 없음: ${missing.join(', ')}`)
      else ok(`view: ${mod.id} → ${mod.type} (${mod.placements.length} placements)`)
    } else if (mod.container) {
      const missing = []
      if (typeof mod.id !== 'string' || mod.id.length === 0) missing.push(':id')
      if (typeof mod.region !== 'string') missing.push(':region')
      if (typeof mod.layout !== 'string') missing.push(':layout')
      if (missing.length > 0) fail(`필수 필드 없음: ${missing.join(', ')}`)
      else ok(`container: ${mod.id} (${mod.region}/${mod.layout})`)
    } else if (mod.module) {
      const missing = []
      if (typeof mod.id !== 'string' || mod.id.length === 0) missing.push(':id')
      if (typeof mod.title !== 'string' || mod.title.length === 0) missing.push(':title')
      if (typeof mod.version !== 'string' || mod.version.length === 0) missing.push(':version')
      if (!Number.isInteger(mod.api)) missing.push(':api')
      if (missing.length > 0) fail(`필수 필드 없음: ${missing.join(', ')}`)
      else ok(`module: ${mod.id}@${mod.version} (api ${mod.api})`)
      if (mod.host?.source && !existsSync(resolve(dirname(file), mod.host.source))) {
        fail(`:host source 파일이 없습니다: ${mod.host.source}`)
      }
    } else {
      fail(':qs/module, :qs/view, :qs/container 중 하나가 필요합니다')
    }
  } catch (error) {
    fail(`EDN 파싱 실패: ${error.message}`)
  }
  return report(problems, notes)
}

async function parseEdn(file) {
  const { loadString } = await import('nbb')
  const text = await readFile(file, 'utf8')
  const json = await loadString(
    `(let [m (clojure.edn/read-string ${JSON.stringify(text)})]
       (js/JSON.stringify
        (clj->js {:id (:id m)
                  :title (:title m)
                  :type (some-> (:type m) str)
                  :version (:version m)
                  :api (:api m)
                  :entry (:entry m)
                  :source (:source m)
                  :requires (:requires m)
                  :modules (:modules m)
                  :views (:views m)
                  :view-containers (:view-containers m)
                  :placements (:placements m)
                  :region (some-> (:region m) str)
                  :layout (some-> (:layout m) str)
                  :host (:host m)
                  :features (:features m)
                  :categories (:categories m)
                  :tags (:tags m)
                  :contributes (:contributes m)
                  :feature (contains? m :qs/feature)
                  :module (contains? m :qs/module)
                  :view (contains? m :qs/view)
                  :container (contains? m :qs/container)
                  :plugin (contains? m :qs/plugin)})))`,
  )
  return JSON.parse(json)
}

function report(problems, notes) {
  for (const [, message] of notes) console.log(`  ok  ${message}`)
  for (const [level, message] of problems) console.log(`${level === 'error' ? '  ✗ ' : '  ! '} ${message}`)
  const errors = problems.filter(([level]) => level === 'error').length
  const warnings = problems.filter(([level]) => level === 'warn').length
  console.log(`\n${errors === 0 ? 'check passed' : 'check failed'} (${errors} errors, ${warnings} warnings)`)
  if (errors > 0) process.exitCode = 1
}
