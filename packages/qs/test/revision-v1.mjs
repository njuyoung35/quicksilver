import assert from 'node:assert/strict'
import { mkdir, mkdtemp, rm, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { test } from 'node:test'
import { Client } from '@modelcontextprotocol/sdk/client/index.js'
import { StdioClientTransport } from '@modelcontextprotocol/sdk/client/stdio.js'
import { start } from '../../../apps/qs/boot.mjs'
import { parseEdn } from '../lib/edn.js'

const rootDir = fileURLToPath(new URL('../../../', import.meta.url))
const mcpBin = join(rootDir, 'packages/qs/bin/qs-mcp.js')

test('revision MCP tools read and snapshot the same v1 store', { timeout: 30_000 }, async t => {
  const scratch = await mkdtemp(join(tmpdir(), 'qs-revision-mcp-'))
  const root = join(scratch, 'data')
  const notes = join(root, 'spaces/notes')
  let server
  let mcp
  t.after(async () => {
    try { await mcp?.close() } finally {
      try { await server?.stop() } finally {
        await rm(scratch, { recursive: true, force: true })
      }
    }
  })
  await mkdir(notes, { recursive: true })
  await writeFile(join(root, 'spaces.json'), JSON.stringify({ version: 1, spaces: [{ name: 'notes', path: 'spaces/notes' }] }))
  await writeFile(join(root, 'auth.edn'), '{:tokens [{:token "rw" :scopes #{:space/read :space/commit}}]}')
  await writeFile(join(notes, 'a.md'), '# MCP note\n')
  server = await start({ profile: 'headless', host: '127.0.0.1', port: 0, root, revisionSpaces: ['notes'] })
  const url = `http://127.0.0.1:${server.port}`
  const response = await fetch(`${url}/v1/spaces/notes/revisions/init`, {
    method: 'POST',
    headers: { authorization: 'Bearer rw', 'content-type': 'application/edn' },
    body: '{:mode :manual}',
  })
  const initText = await response.text()
  assert.equal(response.status, 200, initText)
  const snapshotResponse = await fetch(`${url}/v1/spaces/notes/revisions`, {
    method: 'POST',
    headers: { authorization: 'Bearer rw', 'content-type': 'application/edn' },
    body: '{:operation-id "44444444-4444-4444-8444-444444444444" :message "first"}',
  })
  const snapshotText = await snapshotResponse.text()
  assert.equal(snapshotResponse.status, 200, snapshotText)
  const snapshot = parseEdn(snapshotText)
  assert.match(snapshot.head, /[0-9a-f]{40}/)

  const env = { ...process.env, QS_URL: url, QS_TOKEN: 'rw', QS_SPACE: 'notes', QS_CONFIG: join(scratch, 'mcp-config.json') }
  mcp = new Client({ name: 'revision-mcp-contract', version: '1.0.0' })
  await mcp.connect(new StdioClientTransport({ command: process.execPath, args: [mcpBin], env, cwd: scratch, stderr: 'pipe' }))
  const status = await mcp.callTool({ name: 'qs_revision_status', arguments: { space: 'notes' } })
  assert.ok(!status.isError, JSON.stringify(status.content))
  assert.equal(status.structuredContent.mode, 'manual')
  assert.equal(status.structuredContent.commits, 1)
  const head = status.structuredContent.head
  const log = await mcp.callTool({ name: 'qs_revision_log', arguments: { space: 'notes', limit: 5 } })
  assert.equal(log.structuredContent.commits[0].rev, head)
  const show = await mcp.callTool({ name: 'qs_revision_show', arguments: { space: 'notes', rev: head } })
  assert.equal(show.structuredContent.rev, head)
  const changes = await mcp.callTool({ name: 'qs_revision_changes', arguments: { space: 'notes', rev: head } })
  assert.equal(changes.structuredContent.changes[0].path, 'a.md')
  const diff = await mcp.callTool({ name: 'qs_revision_diff', arguments: { space: 'notes', rev: head, path: 'a.md' } })
  assert.match(diff.structuredContent.diff, /\+# MCP note/)
  const scopedLog = await mcp.callTool({ name: 'qs_revision_log', arguments: { space: 'notes', path: 'a.md' } })
  assert.equal(scopedLog.structuredContent.commits.length, 1)
  await writeFile(join(notes, 'a.md'), '# MCP note changed\n')
  const workingDiff = await mcp.callTool({ name: 'qs_revision_diff', arguments: { space: 'notes', from: 'HEAD', to: 'WORKING', path: 'a.md' } })
  assert.match(workingDiff.structuredContent.diff, /\+# MCP note changed/)
  await writeFile(join(notes, 'a.md'), '# MCP note\n')
  const noop = await mcp.callTool({ name: 'qs_revision_snapshot', arguments: { space: 'notes', message: 'no changes' } })
  assert.ok(!noop.isError, JSON.stringify(noop.content))
  assert.equal(noop.structuredContent.committed, false)
  assert.match(String(noop.structuredContent['operation-id']), /[0-9a-f-]{36}/)
  const receipt = await mcp.callTool({ name: 'qs_revision_receipt', arguments: { space: 'notes', operationId: noop.structuredContent['operation-id'] } })
  assert.equal(receipt.structuredContent.committed, false)
})
