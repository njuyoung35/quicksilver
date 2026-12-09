// Standalone integration: node --test test/journal-v1.mjs (requires checkout server dependencies).
import test from 'node:test'
import assert from 'node:assert/strict'
import { execFile, fork } from 'node:child_process'
import { randomUUID } from 'node:crypto'
import { once } from 'node:events'
import { cp, mkdir, mkdtemp, readFile, realpath, rm, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { setTimeout as delay } from 'node:timers/promises'
import { fileURLToPath } from 'node:url'
import { parseEdn } from '../lib/edn.js'

const CLI = fileURLToPath(new URL('../bin/qs.js', import.meta.url))
const SERVER = fileURLToPath(new URL('./fixtures/journal-v1-server.mjs', import.meta.url))
const SPACE = 'journal-fixture'
const SID = 'synthetic-journal-space-v1'
const TOKEN = randomUUID()
const TIME_INBOX = '[{:id "synthetic-ancestor-inbox" :text "do not rewrite this"}]\n'

async function withServer (root, check) {
  const child = fork(SERVER, [root], {
    execArgv: [], env: { QS_API_TOKEN: TOKEN }, stdio: ['ignore', 'ignore', 'pipe', 'ipc'],
  })
  let stderr = ''
  child.stderr.setEncoding('utf8').on('data', chunk => { stderr += chunk })
  const exit = once(child, 'exit')
  try {
    const [ready] = await Promise.race([
      once(child, 'message'),
      exit.then(() => { throw new Error(`Journal test server exited before listening: ${stderr}`) }),
      delay(8000, null, { ref: false }).then(() => { throw new Error(`Journal test server did not listen: ${stderr}`) }),
    ])
    assert.ok(Number.isInteger(ready.port) && ready.port > 0)
    return await check(`http://127.0.0.1:${ready.port}`)
  } finally {
    if (child.connected) child.disconnect()
    const result = await Promise.race([exit, delay(4000, null, { ref: false })])
    if (!result) {
      child.kill('SIGKILL')
      await exit
      throw new Error(`Journal test server did not stop: ${stderr}`)
    }
  }
}

function runCli (root, url, args, input) {
  return new Promise((resolve, reject) => {
    const child = execFile(process.execPath, [CLI, ...args], {
      env: { QS_CONFIG: join(root, 'deliberately-unsaved-cli.json'), QS_URL: url, QS_TOKEN: TOKEN, QS_SPACE: SPACE, TZ: 'UTC' },
      timeout: 10000,
    }, (error, stdout, stderr) => error ? reject(Object.assign(error, { stdout, stderr })) : resolve({ stdout, stderr }))
    child.stdin.on('error', error => { if (error.code !== 'EPIPE') reject(error) })
    child.stdin.end(input)
  })
}

function captureResult ({ stdout, stderr }) {
  const receipt = JSON.parse(stdout)
  const prefix = 'qs: Journal commit prepared '
  assert.ok(stderr.startsWith(prefix))
  const tuple = JSON.parse(stderr.slice(prefix.length))
  assert.equal(receipt.status, 'committed')
  assert.deepEqual(tuple, { space: SPACE, 'operation-id': receipt['transaction-id'],
    'preview-id': receipt['preview-id'], 'preview-digest': receipt['preview-digest'] })
  assert.equal(receipt.items[0].ref[0], SID)
  return { receipt, tuple }
}

function assertCapture (item, capture, text) {
  assert.deepEqual(item.ref, capture.receipt.items[0].ref)
  assert.equal(item.revision, capture.receipt.items[0].revision)
  assert.equal(item.text, text)
  assert.equal(item['captured-at'], capture.receipt['captured-at'])
  assert.equal(item['operation-id'], capture.tuple['operation-id'])
}

async function init (root) {
  const spaceRoot = join(root, 'spaces', SPACE)
  await mkdir(join(spaceRoot, 'Library'), { recursive: true })
  await mkdir(join(spaceRoot, '.qs'), { recursive: true })
  await writeFile(join(root, 'spaces.edn'), `{:version 1 :default "${SPACE}" :spaces [{:name "${SPACE}" :path "spaces/${SPACE}"}]}\n`)
  await writeFile(join(spaceRoot, 'Library', 'Objects.md'), `# Synthetic object model\n\n\`\`\`edn\n{:space/id "${SID}"}\n\`\`\`\n`)
  await writeFile(join(spaceRoot, 'Library', 'PIM.md'), '# Synthetic PIM\n\n```edn\n{:pim/pack 2 :pim/types {:pim/capture {:required #{:body}}}}\n```\n')
  await writeFile(join(spaceRoot, '.qs', 'entries.edn'), TIME_INBOX)
}

const inbox = root => readFile(join(root, 'spaces', SPACE, '.qs', 'entries.edn'), 'utf8')

test('real v1 Journal preserves original text, receipts, local days, restart and native backup restore', { timeout: 40000 }, async t => {
  const scratch = await realpath(await mkdtemp(join(tmpdir(), 'qs-journal-v1-')))
  t.after(() => rm(scratch, { recursive: true, force: true }))
  const root = join(scratch, 'original')
  const restored = join(scratch, 'restored')
  await init(root)
  const file = join(scratch, 'synthetic-note.txt')
  const raw = '\uFEFF  동해 🌊 e\u0301\t= " \\\r\n' + '🌋 '.repeat(9000) + '\r\n  \n'
  const digestText = `sha256:${'3'.repeat(64)}`
  await writeFile(file, raw, 'utf8')

  const state = await withServer(root, async url => {
    const cli = (args, input) => runCli(root, url, args, input)
    await assert.rejects(cli(['journal', 'capture', '--stdin'], '\t\n\u00a0'), { code: 1, stdout: '', stderr: /nonblank Unicode/ })
    const first = captureResult(await cli(['journal', 'capture', '--file', file, '--at', '2026-03-08T01:00:00-05:00']))
    const second = captureResult(await cli(['journal', 'capture', '--stdin', '--at', '2026-03-09T03:59:59.999Z'], digestText))
    const third = captureResult(await cli(['journal', 'capture', '--text=literal=equals', '--at', '2026-03-09T04:00:00Z']))
    assert.equal(first.receipt['captured-at'], '2026-03-08T06:00:00.000Z')
    assert.notEqual(first.receipt['transaction-id'], second.receipt['transaction-id'])

    const query = JSON.parse((await cli(['records', 'query', '--type=pim/capture'])).stdout)
    assert.equal(query.items.length, 3)
    assert.equal(query['snapshot-seq'], 3)
    const onDay = JSON.parse((await cli(['journal', 'list', '--zone', 'America/New_York', '--day', '2026-03-08'])).stdout)
    assert.deepEqual(onDay.items.map(item => item['local-date']), ['2026-03-08', '2026-03-08'])
    assertCapture(onDay.items[0], first, raw)
    assertCapture(onDay.items[1], second, digestText)
    const utc = JSON.parse((await cli(['journal', 'list', '--zone', 'UTC', '--day', '2026-03-08'])).stdout)
    assert.deepEqual(utc.items.map(item => item.ref), [first.receipt.items[0].ref])
    const { stdout: edn } = await cli(['journal', 'export', '--zone', 'America/New_York'])
    const exported = parseEdn(edn)
    assert.equal(exported.version, 1)
    assert.equal(exported['snapshot-seq'], 3)
    assert.equal(exported.items.length, 3)
    assertCapture(exported.items[0], first, raw)
    assertCapture(exported.items[1], second, digestText)
    assertCapture(exported.items[2], third, 'literal=equals')
    assert.equal(exported.items[2]['local-date'], '2026-03-09')
    assert.equal(await inbox(root), TIME_INBOX)
    return { first, edn }
  })

  await withServer(root, async url => {
    const cli = args => runCli(root, url, args)
    const { 'operation-id': id, 'preview-id': preview, 'preview-digest': digest } = state.first.tuple
    const receipt = JSON.parse((await cli(['journal', 'receipt', id, preview, digest])).stdout)
    assert.equal(receipt.seq, 1)
    assert.deepEqual(receipt.items, state.first.receipt.items)
    // A receipt is known to exist; exact generic replay must return it, not append a new entry.
    const replay = JSON.parse((await cli(['commit', preview, digest, '--operation-id', id])).stdout)
    assert.equal(replay.seq, receipt.seq)
    assert.deepEqual(replay.items, receipt.items)
    assert.equal((await cli(['journal', 'export', '--zone', 'America/New_York'])).stdout, state.edn)
  })

  // Restore the synthetic store while offline. The Journal export is not itself a full native backup.
  await cp(root, restored, { recursive: true })
  await withServer(restored, async url => {
    assert.equal((await runCli(restored, url, ['journal', 'export', '--zone', 'America/New_York'])).stdout, state.edn)
    assert.equal(await inbox(restored), TIME_INBOX)
  })
})
