import assert from 'node:assert/strict'
import { mkdir, mkdtemp, rm, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { test } from 'node:test'
import { start } from '../../apps/qs/boot.mjs'
import { parseEdn } from '../../packages/qs/lib/edn.js'

const delay = ms => new Promise(resolve => setTimeout(resolve, ms))
const repo = fileURLToPath(new URL('../../', import.meta.url))

test('managed revisions debounce external and editor writes with attribution', { timeout: 20_000 }, async t => {
  const root = await mkdtemp(join(tmpdir(), 'qs-revision-managed-'))
  const notes = join(root, 'spaces/notes')
  const config = {
    profile: 'workbench', host: '127.0.0.1', port: 0, root, clientDir: join(repo, 'apps/qs/public'),
    revisionSpaces: ['notes'],
    revisionQuietMs: 150,
    revisionMaxMs: 1000,
    revisionPollMs: 25,
  }
  let server
  t.after(async () => {
    try { await server?.stop() } finally {
      await rm(root, { recursive: true, force: true })
    }
  })
  await mkdir(notes, { recursive: true })
  await writeFile(join(root, 'spaces.json'), JSON.stringify({ version: 1, spaces: [{ name: 'notes', path: 'spaces/notes' }] }))
  await writeFile(join(notes, 'a.md'), '# A\n')

  server = await start(config)
  const base = () => `http://127.0.0.1:${server.port}`
  const api = async (path, { method = 'GET', edn } = {}) => {
    const response = await fetch(base() + `/v1/spaces/notes/revisions${path}`, {
      method,
      headers: { ...(edn ? { 'content-type': 'application/edn' } : {}) },
      body: edn,
    })
    const text = await response.text()
    return { response, text, data: (() => { try { return parseEdn(text) } catch { return null } })() }
  }
  const status = async () => (await api('/status')).data
  const log = async () => (await api('?limit=10')).data
  const waitFor = async (label, fn) => {
    const deadline = Date.now() + 6000
    while (Date.now() < deadline) {
      const value = await fn()
      if (value) return value
      await delay(50)
    }
    throw new Error(`timed out waiting for ${label}`)
  }

  let result = await api('/init', { method: 'POST', edn: '{:mode :managed}' })
  assert.equal(result.response.status, 200, result.text)
  assert.equal(result.data.mode, 'managed')

  await writeFile(join(notes, 'a.md'), '# A\n\nExternal one.\n')
  await waitFor('external commit', async () => (await status()).commits >= 1)
  let entry = (await log()).commits[0]
  assert.equal(entry.author.name, 'External')
  assert.match(entry.message, /Create|Update/)

  const command = await fetch(`${base()}/api/commands`, {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({
      id: 'editor/save',
      requestId: 'managed-editor-save',
      args: { space: 'notes', path: 'a.md', text: '# A\n\nEditor write.\n' },
      context: { space: 'notes', path: 'a.md' },
    }),
  })
  assert.equal(command.status, 200, await command.text())
  await waitFor('editor commit', async () => (await status()).commits >= 2)
  entry = (await log()).commits[0]
  assert.equal(entry.author.name, 'Quicksilver')

  result = await api('/init', { method: 'POST', edn: '{:mode :manual}' })
  assert.equal(result.data.mode, 'manual')
  const before = (await status()).commits
  await writeFile(join(notes, 'a.md'), '# A\n\nManual mode change.\n')
  await delay(450)
  const manual = await status()
  assert.equal(manual.commits, before)
  assert.equal(manual.uncommitted.length, 1)

  result = await api('/init', { method: 'POST', edn: '{:mode :managed}' })
  assert.equal(result.data.mode, 'managed')
  await waitFor('re-enabled commit', async () => (await status()).commits >= before + 1)
  entry = (await log()).commits[0]
  assert.equal(entry.author.name, 'External')

  await server.stop()
  server = await start(config)
  await writeFile(join(notes, 'a.md'), '# A\n\nAfter restart.\n')
  await waitFor('restart commit', async () => (await status()).commits >= before + 2)
  entry = (await log()).commits[0]
  assert.equal(entry.author.name, 'External')
})
