/**
 * The active browser hosting profile for this checkout.
 *
 * The mode is local state (`.qs-ui-mode`, gitignored), not an HTTP or client
 * toggle. `just use <mode>` writes it; `just dev` builds and serves that one
 * profile. A running server must be restarted to change profiles.
 */
import { spawnSync } from 'node:child_process'
import { existsSync, readFileSync, readdirSync, renameSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { DEFAULT_MODE, normalizeMode } from './apps/server/profiles.mjs'

export { DEFAULT_MODE, MODES, normalizeMode } from './apps/server/profiles.mjs'
export const REPO_DIR = fileURLToPath(new URL('.', import.meta.url))
export const MODE_FILE = join(REPO_DIR, '.qs-ui-mode')
export const LEGACY_DIR = join(REPO_DIR, 'client/dist')
export const RUNTIME_DIR = join(REPO_DIR, 'ui-runtime/public')
export const LAB_DIR = join(REPO_DIR, 'ui-runtime/lab-public')

/** Development-only surface; the product readiness check doesn't depend on it. */
export function labDirFor(mode) {
  if (normalizeMode(mode) === 'declarative' && existsSync(join(LAB_DIR, 'index.html'))) return LAB_DIR
}

/** Reads an explicit/env mode first, then the local mode file, then legacy. */
export function readMode(explicit = process.env.QS_UI_MODE) {
  if (typeof explicit === 'string' && explicit.trim() !== '') {
    return normalizeMode(explicit, 'QS_UI_MODE')
  }
  if (existsSync(MODE_FILE)) {
    return normalizeMode(readFileSync(MODE_FILE, 'utf8'), MODE_FILE)
  }
  return DEFAULT_MODE
}

export function writeMode(value) {
  const mode = normalizeMode(value)
  const temporary = `${MODE_FILE}.${process.pid}.tmp`
  writeFileSync(temporary, `${mode}\n`)
  renameSync(temporary, MODE_FILE)
  return mode
}

export function clientDirFor(mode) {
  const profile = normalizeMode(mode)
  if (profile === 'headless') return undefined
  return profile === 'declarative' ? RUNTIME_DIR : LEGACY_DIR
}

export function legacyReady() {
  return existsSync(join(LEGACY_DIR, 'index.html')) &&
    existsSync(join(LEGACY_DIR, 'app.js')) &&
    existsSync(join(LEGACY_DIR, 'app.css'))
}

export function runtimeReady() {
  return existsSync(join(RUNTIME_DIR, 'index.html')) &&
    existsSync(join(RUNTIME_DIR, 'ui-base.css')) &&
    existsSync(join(RUNTIME_DIR, 'workbench.css')) &&
    existsSync(join(RUNTIME_DIR, 'js/main.js'))
}

export function isReady(mode) {
  const profile = normalizeMode(mode)
  if (profile === 'headless') return true
  return profile === 'declarative' ? runtimeReady() : legacyReady()
}

/**
 * This container keeps an optional portable JDK under the workspace cache
 * instead of installing Java system-wide. Use it only when JAVA_HOME is unset;
 * a normal CI/host JDK still wins.
 */
function localJava() {
  const roots = [
    join(REPO_DIR, '.cache/qs-ui-tools'),
    join(REPO_DIR, '../../qs-ui-tools'),
  ]
  for (const root of roots) {
    if (!existsSync(root)) continue
    for (const entry of readdirSync(root, { withFileTypes: true })) {
      if (!entry.isDirectory()) continue
      const home = join(root, entry.name)
      if (existsSync(join(home, 'bin/java'))) {
        return { home, userHome: join(root, 'java-home') }
      }
    }
  }
  return null
}

function buildEnv(profile) {
  const env = { ...process.env }
  if (profile === 'declarative' && !env.JAVA_HOME) {
    const java = localJava()
    if (java) {
      env.JAVA_HOME = java.home
      env.PATH = `${join(java.home, 'bin')}:${env.PATH ?? ''}`
      if (existsSync(java.userHome) && !env.JAVA_TOOL_OPTIONS) {
        env.JAVA_TOOL_OPTIONS = `-Duser.home=${java.userHome}`
      }
    }
  }
  return env
}

/** Builds only the selected profile. It does not start a server. */
export function build(mode) {
  const profile = normalizeMode(mode)
  if (profile === 'headless') return
  const legacy = profile === 'legacy'
  const env = buildEnv(profile)
  const result = legacy
    ? spawnSync(process.execPath, [join(REPO_DIR, 'client/build.mjs')], {
        cwd: REPO_DIR, stdio: 'inherit', env,
      })
    : spawnSync(process.platform === 'win32' ? 'npm.cmd' : 'npm', ['run', 'build'], {
        cwd: join(REPO_DIR, 'ui-runtime'), stdio: 'inherit', env,
      })
  if (result.error) throw result.error
  if (result.status !== 0) process.exit(result.status ?? 1)
  if (!isReady(profile)) {
    throw new Error(`ui-mode: ${profile} build finished but its index/assets are missing`)
  }
}

function usage() {
  console.error(`usage:
  node ui-mode.mjs show             print legacy|declarative|headless
  node ui-mode.mjs status           show mode, readiness and client directory
  node ui-mode.mjs set <mode>       write ${MODE_FILE}
  node ui-mode.mjs build            build the selected profile
  node ui-mode.mjs dir              print the selected client directory`)
}

function main(argv) {
  const [command, argument] = argv
  try {
    switch (command) {
      case 'show':
        console.log(readMode())
        return
      case 'status': {
        const mode = readMode()
        console.log(`mode: ${mode}`)
        console.log(`ready: ${isReady(mode)}`)
        console.log(`client: ${clientDirFor(mode) ?? '(none)'}`)
        return
      }
      case 'set': {
        const mode = writeMode(argument)
        console.log(`UI hosting mode: ${mode}`)
        console.log(`next: just ui-build && just dev   (or restart the DSH row)`)
        return
      }
      case 'build': {
        const mode = readMode()
        if (mode === 'headless') {
          console.log('headless mode has no browser assets to build')
          return
        }
        console.log(`building UI hosting mode: ${mode}`)
        build(mode)
        console.log(`built UI hosting mode: ${mode}`)
        return
      }
      case 'dir':
        console.log(clientDirFor(readMode()) ?? '')
        return
      default:
        usage()
        process.exitCode = 2
    }
  } catch (error) {
    console.error(`ui-mode: ${error.message}`)
    process.exitCode = 1
  }
}

if (process.argv[1] && pathToFileURL(process.argv[1]).href === import.meta.url) {
  main(process.argv.slice(2))
}
