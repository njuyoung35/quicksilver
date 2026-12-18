import assert from 'node:assert/strict'
import { execFile } from 'node:child_process'
import { mkdir, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { promisify } from 'node:util'
import { test } from 'node:test'
import { start } from '../../apps/qs/boot.mjs'
import { parseEdn } from '../../packages/qs/lib/edn.js'

const exec = promisify(execFile)
const rootDir = fileURLToPath(new URL('../../', import.meta.url))
const cli = join(rootDir, 'packages/qs/bin/qs.js')

test('real v1 revision API and CLI share one Git-backed store', { timeout: 30_000 }, async t => {
  const scratch = await mkdtemp(join(tmpdir(), 'qs-revision-v1-'))
  const root = join(scratch, 'data')
  const notes = join(root, 'spaces/notes')
  const archive = join(root, 'spaces/archive')
  const body = Buffer.from('\ufeff---\r\ntitle: exact\r\n---\r\nHello 🌙\r\n')
  let server
  t.after(async () => {
    try { await server?.stop() } finally {
      await rm(scratch, { recursive: true, force: true })
    }
  })

  await mkdir(notes, { recursive: true })
  await mkdir(archive, { recursive: true })
  await writeFile(join(root, 'spaces.json'), JSON.stringify({ version: 1, spaces: [
    { name: 'notes', path: 'spaces/notes' },
    { name: 'archive', path: 'spaces/archive' },
  ] }))
  await writeFile(join(root, 'auth.edn'), '{:tokens [{:token "read" :scopes #{:space/read}} {:token "write" :scopes #{:space/read :space/commit}}]}')
  await writeFile(join(notes, 'a.md'), body)

  const settings = { profile: 'headless', host: '127.0.0.1', port: 0, root, revisionSpaces: ['notes'] }
  server = await start(settings)
  const base = () => `http://127.0.0.1:${server.port}/v1/spaces/notes/revisions`
  const api = async (path, { method = 'GET', edn, token = 'read' } = {}) => {
    const response = await fetch(base() + path, {
      method,
      headers: { authorization: `Bearer ${token}`, ...(edn ? { 'content-type': 'application/edn' } : {}) },
      body: edn,
    })
    const text = await response.text()
    let parsed
    try { parsed = parseEdn(text) } catch {}
    return { response, text, data: parsed }
  }
  const env = { ...process.env, QS_URL: base().replace(/\/v1\/spaces\/notes\/revisions$/, ''), QS_TOKEN: 'write', QS_SPACE: 'notes', QS_CONFIG: join(scratch, 'cli-config.json') }
  const cliRun = async (...argv) => JSON.parse((await exec(process.execPath, [cli, 'revision', ...argv], { env, cwd: scratch, timeout: 5000 })).stdout)

  let result = await api('/status')
  assert.equal(result.response.status, 200)
  assert.equal(result.data.mode, 'disabled')

  result = await api('/init', { method: 'POST', edn: '{:mode :manual}', token: 'write' })
  assert.equal(result.response.status, 200)
  assert.equal(result.data.mode, 'manual')

  const operationId = '33333333-3333-4333-8333-333333333333'
  const snapshot = await cliRun('snapshot', '--message', 'first', '--operation-id', operationId)
  assert.equal(snapshot.committed, true)
  assert.match(snapshot.head, /^[0-9a-f]{40}$/)

  result = await api('/status')
  assert.equal(result.data.head, snapshot.head)
  assert.equal(result.data.commits, 1)

  const log = await api('?limit=10')
  assert.equal(log.data.commits.length, 1)
  assert.equal(log.data.commits[0].rev, snapshot.head)
  assert.equal(log.data.commits[0].message, 'first')

  const commit = await api(`/${snapshot.head}`)
  assert.equal(commit.data.rev, snapshot.head)
  assert.equal(commit.data.changes[0].path, 'a.md')

  const changes = await api(`/${snapshot.head}/changes`)
  assert.equal(changes.data.changes[0].status, 'added')

  const invalidRev = await api('/not-a-revision')
  assert.equal(invalidRev.response.status, 400)
  assert.equal(invalidRev.data['error/code'], 'invalid-revision')

  const file = await fetch(`${base()}/${snapshot.head}/files/a.md`, { headers: { authorization: 'Bearer read' } })
  assert.equal(file.status, 200)
  assert.equal(file.headers.get('content-type'), 'application/octet-stream')
  assert.deepEqual(Buffer.from(await file.arrayBuffer()), body)

  const receipt = await api(`/operations/${operationId}`)
  assert.equal(receipt.data.head, snapshot.head)

  const byPath = await api('?path=a.md&limit=10')
  assert.equal(byPath.data.commits.length, 1)
  const edited = Buffer.from('\ufeff---\r\ntitle: exact\r\n---\r\nEdited outside\r\n')
  await writeFile(join(notes, 'a.md'), edited)
  const workingDiff = await api('/diff?from=HEAD&to=WORKING&path=a.md')
  assert.equal(workingDiff.response.status, 200)
  assert.match(workingDiff.text, /\+Edited outside/)
  const emptyBaseDiff = await api('/diff?to=WORKING&path=a.md')
  assert.equal(emptyBaseDiff.response.status, 200)
  assert.match(emptyBaseDiff.text, /\+Edited outside/)
  const cliWorking = await exec(process.execPath, [cli, 'revision', 'diff', '--from', 'HEAD', '--to', 'WORKING', '--path', 'a.md'], { env, cwd: scratch, timeout: 5000 })
  assert.match(cliWorking.stdout, /\+Edited outside/)
  await writeFile(join(notes, 'a.md'), body)
  const cleanStatus = await api('/status')
  assert.deepEqual(cleanStatus.data.uncommitted, [])

  const denied = await api('', { method: 'POST', edn: '{:message "no"}', token: 'read' })
  assert.equal(denied.response.status, 403)
  assert.equal(denied.data['error/code'], 'forbidden')

  const stale = await api('', { method: 'POST', edn: `{:expected-head "${'0'.repeat(40)}" :message "stale"}`, token: 'write' })
  assert.equal(stale.response.status, 409)
  assert.equal(stale.data['error/code'], 'revision-head-mismatch')

  const archiveStatus = await fetch(`http://127.0.0.1:${server.port}/v1/spaces/archive/revisions/status`, {
    headers: { authorization: 'Bearer write' },
  })
  assert.equal(archiveStatus.status, 404)

  const cliStatus = await cliRun('status')
  assert.equal(cliStatus['revision/status'], 1)
  assert.equal(cliStatus.head, snapshot.head)
  const cliLog = await cliRun('log', '--limit', '5')
  assert.equal(cliLog.commits[0].rev, snapshot.head)
  const cliShow = await cliRun('show', snapshot.head)
  assert.equal(cliShow.rev, snapshot.head)
  const out = join(scratch, 'out.md')
  const fileRun = await exec(process.execPath, [cli, 'revision', 'file', snapshot.head, 'a.md', '--out', out], { env, cwd: scratch, timeout: 5000 })
  assert.match(fileRun.stdout, /wrote/)
  assert.deepEqual(await readFile(out), body)
  const diff = await exec(process.execPath, [cli, 'revision', 'diff', snapshot.head, '--path', 'a.md'], { env, cwd: scratch, timeout: 5000 })
  assert.match(diff.stdout, /\+Hello/)

  await server.stop()
  server = await start(settings)
  env.QS_URL = `http://127.0.0.1:${server.port}`
  const restarted = await api('/status')
  assert.equal(restarted.data.head, snapshot.head)
  assert.equal(restarted.data.commits, 1)

  const disabled = await api('/init', { method: 'POST', edn: '{:mode :disabled}', token: 'write' })
  assert.equal(disabled.data.mode, 'disabled')
  const disabledStatus = await api('/status')
  assert.equal(disabledStatus.data.enabled, false)
  const cliEnabled = await cliRun('init', '--mode', 'manual')
  assert.equal(cliEnabled.mode, 'manual')
  assert.equal((await api('/status')).data.head, snapshot.head)
})
