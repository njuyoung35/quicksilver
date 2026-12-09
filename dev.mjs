/**
 * Development entry: runs the quicksilver server as a plain Node process,
 * without DSH. State goes to a workspace-local root by default so the
 * container's host paths stay untouched.
 */
import { fileURLToPath } from 'node:url'
import { start } from './boot.mjs'
import { clientDirFor, isReady, labDirFor, readMode } from './ui-mode.mjs'

const REPO_DIR = fileURLToPath(new URL('.', import.meta.url))

const port = Number(process.env.QS_PORT ?? 18082)
const uiMode = readMode()
const headless = uiMode === 'headless'
const clientDir = headless ? undefined : (process.env.QS_CLIENT ?? clientDirFor(uiMode))
const config = {
  host: process.env.QS_HOST ?? (headless ? '127.0.0.1' : '0.0.0.0'),
  port,
  root: process.env.QS_ROOT ?? `${REPO_DIR}dev/qs-root`,
  pluginsDir: process.env.QS_PLUGINS ?? `${REPO_DIR}plugins`,
  registryFile: process.env.QS_REGISTRY ?? `${REPO_DIR}registry/index.json`,
  spacesFile: process.env.QS_SPACES ?? (headless ? undefined : `${REPO_DIR}spaces.edn`),
  clientDir,
  labDir: uiMode === 'declarative' ? (process.env.QS_LAB ?? labDirFor(uiMode)) : undefined,
  uiMode,
  disabledFeatures: process.env.QS_DISABLE_FEATURES?.split(',').map(feature => feature.trim()).filter(Boolean),
}

if (!Number.isInteger(port) || port < 1 || port > 65535) {
  console.error(`qs: invalid QS_PORT: ${process.env.QS_PORT}`)
  process.exit(1)
}
if (!process.env.QS_CLIENT && !isReady(uiMode)) {
  console.error(`qs: ${uiMode} client is not built; run: node ui-mode.mjs build`)
  process.exit(1)
}

const handle = await start(config)
console.log(`qs dev server listening on http://${config.host}:${handle.port}/ (ui ${uiMode}, root ${config.root})`)

for (const signal of ['SIGINT', 'SIGTERM']) {
  process.on(signal, async () => {
    await handle.stop()
    process.exit(0)
  })
}
