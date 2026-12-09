/**
 * Quicksilver DSH Host entry.
 *
 * Mounts the Quicksilver Node bundle as one DSH row. The row config selects
 * host/port/root and optional feature data; the product workbench is the
 * installed user surface. There is no per-page UI mode switch.
 */
import { fileURLToPath } from 'node:url'
import { isIP } from 'node:net'
import { start } from './bundles/qs-server/boot.mjs'

const ROOT = fileURLToPath(new URL('.', import.meta.url))
const DEFAULTS = { host: '0.0.0.0', port: 18081, root: '/var/lib/qs' }
const CLIENT_DIR = `${ROOT}bundles/qs-workbench/public`

function readConfig(config) {
  const input = config ?? {}
  if (typeof input !== 'object' || Array.isArray(input)) {
    throw new Error('quicksilver: config must be an object')
  }
  const host = input.host ?? DEFAULTS.host
  const port = input.port ?? DEFAULTS.port
  const root = input.root ?? DEFAULTS.root
  if (typeof host !== 'string' || host.length === 0) throw new Error('quicksilver: host must be a non-empty string')
  if (!Number.isInteger(port) || port < 1 || port > 65535) throw new Error('quicksilver: port must be an integer from 1 to 65535')
  if (typeof root !== 'string' || root.length === 0) throw new Error('quicksilver: root must be a non-empty string')
  for (const key of ['disabledFeatures', 'dataPlugins']) {
    if (input[key] !== undefined && (!Array.isArray(input[key]) || input[key].some(value => typeof value !== 'string' || !value))) {
      throw new Error(`quicksilver: ${key} must be an array of non-empty strings`)
    }
  }
  return { host, port, root, disabledFeatures: input.disabledFeatures, dataPlugins: input.dataPlugins }
}

function shownHost(host) {
  return isIP(host) === 6 ? `[${host}]` : host
}

export async function apply(ctx, config) {
  const settings = readConfig(config)
  const logger = ctx.logger('quicksilver')
  let handle
  try {
    handle = await start({
      ...settings,
      profile: 'workbench',
      clientDir: CLIENT_DIR,
      pluginsDir: `${ROOT}plugins`,
      registryFile: `${ROOT}registry/index.json`,
      spacesFile: `${ROOT}spaces.edn`,
    })
  } catch (error) {
    if (error?.code === 'EADDRINUSE') {
      throw new Error(
        `quicksilver: ${shownHost(settings.host)}:${settings.port} is already in use; set a different "port" on the quicksilver row in the profile's cordis.patch.yml`,
      )
    }
    throw error
  }
  logger.info(`quicksilver on http://${shownHost(settings.host)}:${handle.port}/ (root ${settings.root})`)
  ctx.effect(() => () => handle.stop(), 'quicksilver server')
}
