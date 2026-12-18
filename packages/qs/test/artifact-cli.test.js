import assert from 'node:assert/strict'
import { execFile } from 'node:child_process'
import { createHash, randomUUID } from 'node:crypto'
import { lstat, mkdtemp, readFile, realpath, rm, writeFile } from 'node:fs/promises'
import { createServer } from 'node:http'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import test from 'node:test'
import { fileURLToPath } from 'node:url'
import { promisify } from 'node:util'
import { Client as McpClient } from '@modelcontextprotocol/sdk/client/index.js'
import { StdioClientTransport } from '@modelcontextprotocol/sdk/client/stdio.js'
import { QsClient } from '../lib/client.js'

const cli = fileURLToPath(new URL('../bin/qs.js', import.meta.url))
const mcpBin = fileURLToPath(new URL('../bin/qs-mcp.js', import.meta.url))
const exec = promisify(execFile)
const space = 'synthetic + 공간'
const nested = 'nested/한글 +#&%==.md'
const marker = '\uFEFF# exact\r\n🌊 e\u0301\r\n'
const mdBytes = Buffer.from(marker)
const makeHash = data => `sha256:${createHash('sha256').update(data).digest('hex')}`

function ednObservation (path, data, include, options = {}) {
  const id = randomUUID()
  const observedAt = '2026-12-12T14:01:02.003Z'
  const format = path.endsWith('.bin') ? 'application/octet-stream' : 'text/markdown'
  const digest = options.digest ?? makeHash(data)
  const observedSpace = options.space ?? space
  const wire = `{:observation/version 1 :observation-id "${id}" :observed-at "${observedAt}"
    :authority :file :coverage :single-file :artifact-ref nil :revision nil
    :locator {:space ${JSON.stringify(observedSpace)} :path ${JSON.stringify(path)}}
    :representation {:role :original :format "${format}" :format-basis :extension
      :blob {:sha256 "${digest}" :bytes ${data.length}}}
    ${include ? `:content-base64 "${data.toString('base64')}"` : ''}}`
  const meta = {
    'observation/version': 1, 'observation-id': id, 'observed-at': observedAt,
    authority: 'file', coverage: 'single-file', 'artifact-ref': null, revision: null, locator: { space: observedSpace, path },
    representation: { role: 'original', format, 'format-basis': 'extension', blob: { sha256: digest, bytes: data.length } },
  }
  return { wire, meta }
}

async function synthetic (t, handle) {
  const root = await mkdtemp(join(await realpath(tmpdir()), 'qs-artifact-cli-'))
  t.after(() => rm(root, { recursive: true, force: true }))
  const requests = []
  const server = createServer((req, res) => {
    const url = new URL(req.url, 'http://localhost')
    requests.push({ url, method: req.method, auth: req.headers.authorization, raw: req.url })
    const result = handle(url)
    res.writeHead(result.status ?? 200, { 'content-type': 'application/edn' })
    res.end(result.body)
  })
  await new Promise((resolve, reject) => server.once('error', reject).listen(0, '127.0.0.1', resolve))
  t.after(() => new Promise(resolve => { server.close(resolve); server.closeAllConnections() }))
  const env = { QS_URL: `http://127.0.0.1:${server.address().port}`, QS_SPACE: space, QS_TOKEN: 'synthetic-token', QS_CONFIG: join(root, 'not-a-real-config.json') }
  const run = (args, overrides) => exec(process.execPath, [cli, ...args], {
    cwd: root, env: { ...process.env, ...env, ...overrides }, timeout: 8000,
  })
  return { root, env, run, requests }
}

test('CLI inspect omits content, export requests bytes, and offline commands work after process restart', { timeout: 15000 }, async t => {
  const observations = []
  const { root, run, requests } = await synthetic(t, url => {
    const { wire, meta } = ednObservation(url.searchParams.get('path'), mdBytes, url.searchParams.get('include') === 'bytes')
    observations.push(meta)
    return { body: wire }
  })
  const inspected = JSON.parse((await run(['artifact', 'inspect', nested, '--space', space])).stdout)
  assert.deepEqual(inspected, observations[0])
  const pkg = 'new package'
  const exported = JSON.parse((await run(['artifact', 'export', nested, '--out', pkg])).stdout)
  assert.deepEqual(exported, { status: 'exported', package: join(root, pkg), observation: observations[1] })
  assert.equal(requests.length, 2)
  for (const req of requests) {
    assert.equal(req.method, 'GET')
    assert.equal(req.auth, 'Bearer synthetic-token')
    assert.equal(req.url.pathname, `/v1/spaces/${encodeURIComponent(space)}/file-observation`)
    assert.equal(req.url.searchParams.get('path'), nested)
  }
  assert.match(requests[0].raw, /\?path=nested%2F.*\+%2B%23%26%25%3D%3D\.md$/)
  assert.deepEqual([...requests[0].url.searchParams.keys()], ['path'])
  assert.equal(requests[1].url.searchParams.get('include'), 'bytes')
  assert.notEqual(exported.observation['observation-id'], inspected['observation-id'])

  // Any attempt to instantiate a network client here would fail reading this config.
  const poison = join(root, 'broken-config.json')
  await writeFile(poison, 'not valid JSON')
  const offline = { QS_CONFIG: poison }
  const verified = JSON.parse((await run(['artifact', 'verify', pkg], offline)).stdout)
  assert.deepEqual(verified.observation, exported.observation)
  const diff = JSON.parse((await run(['artifact', 'diff', pkg, pkg], offline)).stdout)
  assert.equal(diff['same-content'], true)
  assert.equal(diff['same-locator'], true)
  const restored = JSON.parse((await run(['artifact', 'restore', pkg, '--out', 'new restore'], offline)).stdout)
  assert.deepEqual(await readFile(restored.file), mdBytes)
  assert.equal(restored.file, join(root, 'new restore', ...nested.split('/')))
  await assert.rejects(run(['artifact', 'restore', pkg, '--out', 'new restore'], offline), { stderr: /\[mrr-destination-exists\]/ })
  assert.equal(requests.length, 2)
})

test('client rejects unbounded/malformed success responses and surfaces typed EDN HTTP errors', { timeout: 15000 }, async t => {
  const { root, env, requests } = await synthetic(t, url => {
    switch (url.searchParams.get('path')) {
      case 'big.md': return { body: 'x'.repeat(32 * 1024 + 1) }
      case 'big.bin': return { body: Buffer.alloc(3 * 1024 * 1024, 0x78) }
      case 'bad-encoding.md': return { body: Buffer.from([0x22, 0xff, 0x22]) }
      case 'changed.md': return { status: 409, body: '{:error/code :file-changing :error/message "file changed while reading"}' }
      case 'unexpected-bytes.md': return { body: ednObservation('unexpected-bytes.md', mdBytes, true).wire }
      case 'wrong-space.md': return { body: ednObservation('wrong-space.md', mdBytes, false, { space: 'other' }).wire }
      default: return { body: '{:observation/version 1}' }
    }
  })
  const c = new QsClient({ url: env.QS_URL, token: env.QS_TOKEN, space })
  await assert.rejects(c.observeFile(undefined, 'big.md'), { code: 'observation-response-too-large' })
  await assert.rejects(c.observeFile(space, 'big.bin', { include: 'bytes' }), { code: 'observation-response-too-large' })
  for (const path of ['bad-encoding.md', 'unexpected-bytes.md', 'wrong-space.md', 'invalid-shape.md']) {
    await assert.rejects(c.observeFile(space, path), { code: 'invalid-file-observation' })
  }
  await assert.rejects(c.observeFile(space, 'changed.md'), { status: 409, code: 'file-changing', message: 'file changed while reading' })
  await assert.rejects(c.observeFile(space, 'unused.md', { include: 'preview' }), { code: 'invalid-observation-request' })
  await assert.rejects(lstat(join(root, 'not-a-real-config.json')), { code: 'ENOENT' })
  assert.equal(requests.length, 7)
})

test('network export verifies digest independently and accepts the full 2 MiB exact-byte boundary', { timeout: 15000 }, async t => {
  const data = Buffer.alloc(2 * 1024 * 1024, 0xab)
  data[0] = 0
  data[data.length - 1] = 0xff
  const { root, run } = await synthetic(t, url => {
    const path = url.searchParams.get('path')
    return { body: ednObservation(path, data, true, { digest: path === 'bad.bin' ? `sha256:${'0'.repeat(64)}` : undefined }).wire }
  })
  await assert.rejects(run(['artifact', 'export', 'bad.bin', '--out', 'invalid']), { stderr: /\[observation-checksum-mismatch\]/ })
  await assert.rejects(lstat(join(root, 'invalid')), { code: 'ENOENT' })
  const exported = JSON.parse((await run(['artifact', 'export', 'good.bin', '--out', 'export'])).stdout)
  assert.equal(exported.observation.representation.blob.sha256, makeHash(data))
  assert.deepEqual(await readFile(join(exported.package, 'data')), data)
})

test('MCP qs_observe_file exposes only metadata and never requests bytes', { timeout: 15000 }, async t => {
  let expected
  const { root, env, requests } = await synthetic(t, url => {
    const path = url.searchParams.get('path')
    if (path === 'private.md') return { status: 403, body: '{:error/code :forbidden :error/message "denied"}' }
    const result = ednObservation(path, mdBytes, path === 'leaky.md')
    if (path === nested) expected = result.meta
    return { body: result.wire }
  })
  const transport = new StdioClientTransport({ command: process.execPath, args: [mcpBin], env, cwd: root, stderr: 'pipe' })
  const client = new McpClient({ name: 'synthetic-test', version: '1' })
  t.after(() => client.close())
  await client.connect(transport)
  const { tools } = await client.listTools()
  const observationTool = tools.find(({ name }) => name === 'qs_observe_file')
  assert.deepEqual(Object.keys(observationTool.inputSchema.properties).sort(), ['path', 'space'])
  assert.deepEqual(observationTool.inputSchema.required, ['path'])
  const result = await client.callTool({ name: 'qs_observe_file', arguments: { path: nested, include: 'bytes' } })
  assert.equal(result.isError, undefined)
  assert.deepEqual(result.structuredContent, expected)
  assert.equal(Object.hasOwn(result.structuredContent, 'content-base64'), false)
  const denied = await client.callTool({ name: 'qs_observe_file', arguments: { space, path: 'private.md' } })
  assert.equal(denied.isError, true)
  assert.match(denied.content[0].text, /\[forbidden\].*denied/)
  const leaky = await client.callTool({ name: 'qs_observe_file', arguments: { path: 'leaky.md' } })
  assert.equal(leaky.isError, true)
  assert.match(leaky.content[0].text, /\[invalid-file-observation\]/)
  assert.ok(!JSON.stringify(leaky).includes(mdBytes.toString('base64')))
  assert.equal(requests.length, 3)
  assert.ok(requests.every(({ url }) => !url.searchParams.has('include')))
})
