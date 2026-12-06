/**
 * Server smoke: boots the real qs server on an ephemeral port and checks the
 * workbench payload, command effects/history and PWA routes.
 */
import { mkdtemp, rm } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { parseEDNString } from 'edn-data'
import { start } from '../boot.mjs'

const REPO = fileURLToPath(new URL('..', import.meta.url))
const root = await mkdtemp(join(tmpdir(), 'qs-smoke-'))
let handle
for (let attempt = 0; attempt < 5 && !handle; attempt += 1) {
  const port = 20000 + Math.floor(Math.random() * 20000)
  try {
    handle = await start({
      host: '127.0.0.1',
      port,
      root,
      pluginsDir: join(REPO, 'plugins'),
      registryFile: join(REPO, 'registry/index.json'),
      spacesFile: join(REPO, 'spaces.edn'),
      clientDir: join(REPO, 'client/dist'),
    })
  } catch (error) {
    if (!/EADDRINUSE|address already in use/i.test(String(error))) throw error
  }
}
if (!handle) throw new Error('could not bind a smoke-test port')
const base = `http://127.0.0.1:${handle.port}`
const checks = []
const check = (label, passed) => checks.push([label, passed])
const post = async (id, args = {}, context = {}) => {
  const response = await fetch(`${base}/api/commands`, {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ id, args, context }),
  })
  return response.json()
}

try {
  const workbenchResponse = await fetch(`${base}/api/workbench?space=docs`)
  const workbench = parseEDNString(await workbenchResponse.text(), { mapAs: 'object', keywordAs: 'string' })
  check('workbench is EDN', workbenchResponse.headers.get('content-type')?.startsWith('application/edn'))
  check('no diagnostics', Array.isArray(workbench.diagnostics) && workbench.diagnostics.length === 0)
  const commandIds = (workbench.commands ?? []).map((command) => command.id)
  check('command catalog', commandIds.includes('palette/open') && commandIds.includes('editor/save') && commandIds.includes('view:toggle-left-sidebar'))
  check('palette shortcut', (workbench.commands ?? []).find((command) => command.id === 'palette/open')?.key === 'Ctrl-/')
  check('container toolbar slot', workbench.containers?.titlebar?.slots?.toolbar?.position === 'end')
  const toggle = await post('view:toggle-left-sidebar')
  check('view toggle command', toggle.ok === true && (toggle.effects ?? []).some((effect) => effect.effect === 'view/toggle' && effect.target === 'left'))

  const catalog = await (await fetch(`${base}/api/spaces`)).json()
  check('default space', catalog.default === 'monospace')

  const mobile = workbench.devices?.mobile
  check('mobile device layout', mobile?.drawer?.containers?.includes('ilhs') === true && mobile?.drawer?.['right-containers']?.includes('rhs') === true && mobile?.drawer?.width === '100%' && mobile?.['hide-containers']?.includes('bhs') === true)

  const replace = await post('navigation/switch-space', { space: 'docs' }, { push: false })
  const replaceEffects = (replace.effects ?? []).map((effect) => effect.effect)
  check('switch without push replaces history', replaceEffects.includes('history/replace'))
  check('switch loads index', replace.effects?.find((effect) => effect.effect === 'store/patch')?.value?.currentPath === 'index.md')

  const push = await post('navigation/switch-space', { space: 'docs' }, { push: true })
  check('switch with push pushes history', (push.effects ?? []).some((effect) => effect.effect === 'history/push'))

  const empty = await post('navigation/switch-space', { space: 'monospace' }, { push: true })
  check('empty space canonical URL', (empty.effects ?? []).some((effect) => effect.effect === 'history/push' && effect.url === '/s/monospace'))

  const open = await post('navigation/open-page', { path: 'adr.md' }, { space: 'docs', push: false })
  check('page open without push replaces history', (open.effects ?? []).some((effect) => effect.effect === 'history/replace'))

  const noop = await post('editor/save', {}, { space: 'docs', path: '', text: '' })
  check('save without page is a no-op', noop.ok === true && noop.noop === true)
  check('save no-op closes overlay', (noop.effects ?? []).some((effect) => effect.effect === 'overlay/close'))

  const unknown = await post('does/not-exist')
  check('unknown command fails', unknown.ok === false)

  const manifest = await fetch(`${base}/manifest.webmanifest`)
  const serviceWorker = await fetch(`${base}/sw.js`)
  const icon = await fetch(`${base}/assets/pwa/icon-192.png`)
  check('manifest served', manifest.status === 200 && manifest.headers.get('content-type')?.includes('manifest+json'))
  check('service worker served at root scope', serviceWorker.status === 200 && serviceWorker.headers.get('service-worker-allowed') === '/')
  check('PWA icon served', icon.status === 200 && icon.headers.get('content-type') === 'image/png')
} catch (error) {
  checks.push([`server smoke threw: ${error.message}`, false])
} finally {
  await handle.stop()
  await rm(root, { recursive: true, force: true })
}

let failed = false
for (const [label, passed] of checks) {
  if (!passed) failed = true
  console.log(`${passed ? '  ok  ' : '  ✗   '}${label}`)
}
if (failed) {
  console.error('\nserver smoke failed')
  process.exit(1)
}
console.log('\nserver smoke passed')
