/**
 * Quicksilver DSH Host entry.
 *
 * Mounts the quicksilver spaces server (ClojureScript on Node via nbb) as a
 * DSH plugin row. The DSH row config sets `host`, `port`, and `root`; the
 * server stops when the plugin is disabled.
 */
import { fileURLToPath } from 'node:url'
import { isIP } from 'node:net'
import { start } from './boot.mjs'
import { clientDirFor, isReady, normalizeMode, readMode } from './ui-mode.mjs'

/** The bundle directory, used to locate plugins/ and registry/. */
const REPO_DIR = fileURLToPath(new URL('.', import.meta.url))

/** Defaults for a server deployment; a row's config overrides them. */
const DEFAULTS = { host: '0.0.0.0', port: 18081, root: '/var/lib/qs' }

/**
 * Validates the row config.
 * @param config - raw row config from the loader.
 * @returns validated `{ host, port, root }`.
 */
function readConfig(config) {
  const input = config ?? {}
  if (typeof input !== 'object' || Array.isArray(input)) {
    throw new Error('quicksilver: 설정값은 객체여야 합니다 / config must be an object')
  }
  const host = input.host ?? DEFAULTS.host
  const port = input.port ?? DEFAULTS.port
  const root = input.root ?? DEFAULTS.root
  if (typeof host !== 'string' || host.length === 0) {
    throw new Error('quicksilver: host는 비어 있지 않은 문자열이어야 합니다 / host must be a non-empty string')
  }
  if (!Number.isInteger(port) || port < 1 || port > 65535) {
    throw new Error('quicksilver: port는 1~65535 사이의 정수여야 합니다 / port must be an integer from 1 to 65535')
  }
  if (typeof root !== 'string' || root.length === 0) {
    throw new Error('quicksilver: root는 비어 있지 않은 문자열이어야 합니다 / root must be a non-empty string')
  }
  const ui = input.ui ?? {}
  if (typeof ui !== 'object' || Array.isArray(ui)) {
    throw new Error('quicksilver: ui 설정은 객체여야 합니다 / ui config must be an object')
  }
  const uiMode = normalizeMode(ui.mode ?? readMode(), 'ui.mode')
  const clientDir = uiMode === 'headless' ? undefined : (ui.clientDir ?? clientDirFor(uiMode))
  if (uiMode !== 'headless' && (typeof clientDir !== 'string' || clientDir.length === 0)) {
    throw new Error('quicksilver: ui.clientDir는 비어 있지 않은 문자열이어야 합니다 / ui.clientDir must be a non-empty string')
  }
  // The legacy server keeps its build-hint fallback for a missing client/dist.
  // Declarative hosting is explicit, so a missing runtime build fails fast.
  if (uiMode === 'declarative' && !isReady(uiMode) && clientDir === clientDirFor(uiMode)) {
    throw new Error(`quicksilver: declarative client is not built; run "just ui-build" or "node ui-mode.mjs build"`)
  }
  const labDir = uiMode === 'declarative' ? ui.labDir : undefined
  if (labDir !== undefined && (typeof labDir !== 'string' || !labDir.trim())) {
    throw new Error('quicksilver: ui.labDir must be a non-empty string when supplied')
  }
  return { host, port, root, uiMode, clientDir, labDir,
    disabledFeatures: input.disabledFeatures, dataPlugins: input.dataPlugins }
}

/** Brackets IPv6 literals for display. */
function shownHost(host) {
  return isIP(host) === 6 ? `[${host}]` : host
}

/**
 * Starts the spaces server for this plugin's lifetime.
 * @param ctx - the plugin context that owns the server.
 * @param config - raw row config with optional `host`, `port`, and `root`.
 */
export async function apply(ctx, config) {
  const settings = readConfig(config)
  const logger = ctx.logger('quicksilver')
  let handle
  try {
    handle = await start({
      ...settings,
      pluginsDir: `${REPO_DIR}plugins`,
      registryFile: `${REPO_DIR}registry/index.json`,
      spacesFile: `${REPO_DIR}spaces.edn`,
      clientDir: settings.clientDir,
      uiMode: settings.uiMode,
    })
  } catch (error) {
    if (error?.code === 'EADDRINUSE') {
      throw new Error(
        `quicksilver: ${shownHost(settings.host)}:${settings.port} 이(가) 이미 사용 중입니다 / already in use; set a different "port" on the quicksilver row in the profile's cordis.patch.yml`,
      )
    }
    throw error
  }
  logger.info(`spaces server on http://${shownHost(settings.host)}:${handle.port}/ (ui ${settings.uiMode}, root ${settings.root})`)
  ctx.effect(() => () => handle.stop(), 'quicksilver spaces server')
}
