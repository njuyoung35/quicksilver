/**
 * Development entry: runs the Quicksilver Node bundle without DSH.
 * `QS_PROFILE=server` starts the data-only composition; the default is the
 * product workbench. There is no UI mode switch in the application.
 */
import { fileURLToPath } from 'node:url'
import { existsSync } from 'node:fs'
import { start } from './boot.mjs'

const ROOT = fileURLToPath(new URL('../../', import.meta.url))
const port = Number(process.env.QS_PORT ?? 18082)
const profile = process.env.QS_PROFILE ?? 'web'
const webProfile = profile === 'web' || profile === 'workbench'
const clientDir = webProfile ? `${ROOT}apps/qs/public` : undefined
const config = {
  host: process.env.QS_HOST ?? (profile === 'server' ? '127.0.0.1' : '0.0.0.0'),
  port,
  profile,
  root: process.env.QS_ROOT ?? `${ROOT}dev/qs-root`,
  pluginsDir: process.env.QS_PLUGINS ?? `${ROOT}plugins`,
  registryFile: process.env.QS_REGISTRY ?? `${ROOT}registry/index.json`,
  spacesFile: process.env.QS_SPACES ?? `${ROOT}spaces.edn`,
  fileObservationSpaces: (process.env.QS_FILE_OBSERVATION_SPACES ?? '')
    .split(',').map(name => name.trim()).filter(Boolean),
  revisionSpaces: (process.env.QS_REVISION_SPACES ?? '')
    .split(',').map(name => name.trim()).filter(Boolean),
  clientDir,
}

if (!Number.isInteger(port) || port < 1 || port > 65535) {
  console.error(`qs: invalid QS_PORT: ${process.env.QS_PORT}`)
  process.exit(1)
}
if (webProfile && !existsSync(`${clientDir}/index.html`)) {
  console.error('qs: workbench bundle is not built; run npm --prefix apps/qs run build:workbench')
  process.exit(1)
}

const handle = await start(config)
console.log(`qs dev server listening on http://${config.host}:${handle.port}/ (profile ${profile}, root ${config.root})`)

for (const signal of ['SIGINT', 'SIGTERM']) {
  process.on(signal, async () => {
    await handle.stop()
    process.exit(0)
  })
}
