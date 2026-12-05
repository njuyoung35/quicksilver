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
  console.error(`qs dev: unknown command "${command}"`)
  devHelp()
  process.exitCode = 1
}

function help() {
  console.log(`qs — quicksilver CLI

usage:
  qs dev new <name> [--dir <dir>]   create a plugin from templates/plugin-host
  qs dev check [dir]                validate a plugin package (default: .)
  qs dev list                       list plugin templates

  qd <command>                      alias for qs dev <command>

examples:
  qd new notes-widget
  qd check plugins/hello
`)
}

function devHelp() {
  console.log(`qs dev — developer commands

  new <name> [--dir <dir>]   create a plugin package from a template
  check [dir]                validate package.json, cordis.patch.yml, plugin.edn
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

async function check(argv) {
  const dir = resolve(argv[0] ?? '.')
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
  if (typeof pkg.dsh?.bundle?.patch !== 'string') fail('package.json에 dsh.bundle.patch가 없습니다')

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
  if (!existsSync(indexFile)) warn('index.js(또는 exports["."]) 파일이 없습니다')

  const ednFile = join(dir, 'plugin.edn')
  if (!existsSync(ednFile)) {
    fail('plugin.edn이 없습니다')
  } else {
    try {
      const manifest = await parseEdn(ednFile)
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

async function parseEdn(file) {
  const { loadString } = await import('nbb')
  const text = await readFile(file, 'utf8')
  const json = await loadString(
    `(js/JSON.stringify (clj->js (select-keys (clojure.edn/read-string ${JSON.stringify(text)}) [:id :title :version :api :entry :source :requires])))`,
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
