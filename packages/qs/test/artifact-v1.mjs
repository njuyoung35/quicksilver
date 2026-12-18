import assert from 'node:assert/strict'
import { execFile } from 'node:child_process'
import { createHash } from 'node:crypto'
import { mkdir, mkdtemp, readFile, readdir, realpath, rm, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { promisify } from 'node:util'
import { test } from 'node:test'
import { Client } from '@modelcontextprotocol/sdk/client/index.js'
import { StdioClientTransport } from '@modelcontextprotocol/sdk/client/stdio.js'
import { start } from '../../../apps/qs/boot.mjs'
import { parseEdn } from '../lib/edn.js'

const exec = promisify(execFile)
const cliPath = fileURLToPath(new URL('../bin/qs.js', import.meta.url))
const mcpPath = fileURLToPath(new URL('../bin/qs-mcp.js', import.meta.url))
const digest = bytes => `sha256:${createHash('sha256').update(bytes).digest('hex')}`

function compared (observation) {
  const { 'observed-at': _time, 'observation-id': _id, ...value } = observation
  return value
}

test('real v1 file observation agrees across HTTP, CLI and MCP, with offline byte recovery', { timeout: 20_000 }, async t => {
  const tmp = await realpath(tmpdir())
  const scratch = await mkdtemp(join(tmp, 'qs-mrp-v1-'))
  const root = join(scratch, 'server-data')
  const notes = join(root, 'spaces/notes')
  let handle
  let mcp
  t.after(async () => {
    try { await mcp?.close() } finally {
      try { await handle?.stop() } finally {
        assert.equal(dirname(scratch), tmp)
        assert.equal(await realpath(scratch), scratch)
        await rm(scratch, { recursive: true })
      }
    }
  })

  const locator = '자료/原本 note.md'
  const bytes = Buffer.from('\ufeff---\r\ntitle: 자료\r\n---\r\nBefore 🌙\r\n')
  const binary = Buffer.from([0xff, 0, 0x81, 13, 10])
  await mkdir(join(notes, '자료'), { recursive: true })
  await writeFile(join(root, 'auth.edn'), '{:tokens [{:token "artifact-reader" :scopes #{:space/read}}]}')
  const qsConfig = join(scratch, 'cli-config.json')
  await writeFile(qsConfig, '{}\n')
  await writeFile(join(notes, locator), bytes)
  await writeFile(join(notes, 'data.bin'), binary)
  const settings = { profile: 'headless', host: '127.0.0.1', port: 0, root, fileObservationSpaces: ['notes'] }
  handle = await start(settings)

  const env = { ...process.env, QS_URL: `http://127.0.0.1:${handle.port}`, QS_SPACE: 'notes', QS_TOKEN: 'artifact-reader', QS_CONFIG: qsConfig }
  const cli = async (...argv) => JSON.parse((await exec(process.execPath, [cliPath, 'artifact', ...argv], { env, cwd: scratch, timeout: 5000 })).stdout)
  const original = await cli('inspect', locator)
  assert.equal(original.representation.blob.sha256, digest(bytes))
  assert.equal(original['artifact-ref'], null)
  assert.equal(original.revision, null)
  assert.deepEqual(original.locator, { space: 'notes', path: locator })
  const response = await fetch(`${env.QS_URL}/v1/spaces/notes/file-observation?${new URLSearchParams({ path: locator })}`, {
    headers: { Authorization: `Bearer ${env.QS_TOKEN}` },
  })
  assert.equal(response.status, 200)
  assert.deepEqual(compared(parseEdn(await response.text())), compared(original))

  mcp = new Client({ name: 'artifact-contract', version: '1.0.0' })
  const transport = new StdioClientTransport({ command: process.execPath, args: [mcpPath], env, cwd: scratch, stderr: 'pipe' })
  await mcp.connect(transport)
  const reply = await mcp.callTool({ name: 'qs_observe_file', arguments: { path: locator } })
  assert.ok(!reply.isError, JSON.stringify(reply.content))
  assert.deepEqual(compared(reply.structuredContent), compared(original))
  assert.ok(!JSON.stringify(reply).includes('Before'))
  await mcp.close()
  mcp = undefined

  const before = join(scratch, 'before')
  const after = join(scratch, 'after')
  const binaryPackage = join(scratch, 'binary')
  await cli('export', locator, '--out', before)
  await assert.rejects(cli('export', locator, '--out', before))
  await cli('export', 'data.bin', '--out', binaryPackage)
  const edited = Buffer.from(bytes.toString('utf8').replace('Before', 'External edit'))
  await writeFile(join(notes, locator), edited)
  await cli('export', locator, '--out', after)
  assert.deepEqual(await readFile(join(notes, locator)), edited)
  assert.ok(!(await readdir(notes)).includes('.qs'))
  await handle.stop()
  // These commands cannot consult the original server: it is stopped.
  await cli('verify', before)
  const delta = JSON.stringify(await cli('diff', before, after))
  assert.match(delta, /External edit/)
  assert.ok(delta.includes(digest(bytes)) && delta.includes(digest(edited)))
  const restored = join(scratch, 'restored')
  const restoredBinary = join(scratch, 'restored-binary')
  await cli('restore', before, '--out', restored)
  await cli('restore', binaryPackage, '--out', restoredBinary)
  assert.deepEqual(await readFile(join(restored, locator)), bytes)
  assert.deepEqual(await readFile(join(restoredBinary, 'data.bin')), binary)
  await assert.rejects(cli('restore', before, '--out', restored))
  assert.deepEqual(await readFile(join(restored, locator)), bytes)

  handle = await start(settings)
  env.QS_URL = `http://127.0.0.1:${handle.port}`
  assert.equal((await cli('inspect', locator)).representation.blob.sha256, digest(edited))
  assert.ok(!(await readdir(notes)).includes('.qs'))
})
