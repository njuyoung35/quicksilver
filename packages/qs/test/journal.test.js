import test from 'node:test'
import assert from 'node:assert/strict'
import { QsError } from '../lib/client.js'
import { parseEdn, stringifyEdn } from '../lib/edn.js'
import { captureJournal, journalReceipt, readJournal } from '../lib/journal.js'

const SPACE = 'synthetic'
const PREVIEW = 'aaaaaaaa-aaaa-4aaa-aaaa-aaaaaaaaaaaa'
const DIGEST = `sha256:${'a'.repeat(64)}`
const OPERATION = 'bbbbbbbb-bbbb-4bbb-bbbb-bbbbbbbbbbbb'

function mockWrite ({ put = receipt => receipt, get = receipt => receipt, mutatePreview = () => {} } = {}) {
  const calls = []
  let transaction
  const client = {
    async preview (space, body) {
      assert.equal(space, SPACE)
      calls.push('preview')
      const request = parseEdn(body)
      mutatePreview(request)
      return { 'preview-id': PREVIEW, digest: DIGEST, request }
    },
    async commit (space, operationId, body) {
      assert.equal(space, SPACE)
      calls.push('commit')
      const request = parseEdn(body)
      assert.deepEqual(request, { 'preview-id': { tag: 'uuid', val: PREVIEW }, 'preview-digest': DIGEST })
      transaction = { ...request, 'transaction-id': operationId, status: 'committed', seq: 1,
        items: [{ status: 'new', 'temp-id': 'journal', ref: ['stable-space', 'r-1'], revision: 'rev:1' }] }
      return put(transaction)
    },
    async getTransaction (space, operationId) {
      assert.equal(space, SPACE)
      assert.equal(operationId, transaction['transaction-id'])
      calls.push('receipt')
      return get(transaction)
    },
  }
  return { client, calls }
}

function entry (id, at, text = id) {
  return {
    record: { type: 'pim/capture', ref: ['stable-space', id], revision: `rev:${id}`, 'recorded-at': new Date('2026-12-09T05:00:00Z'),
      fields: { 'pim/body': text } },
    meta: { provenance: { 'captured-at': new Date(at), 'operation-id': OPERATION } },
  }
}

function pages (expected) {
  const requests = []
  const client = { async query (space, body) {
    assert.equal(space, SPACE)
    const request = parseEdn(body)
    assert.deepEqual(request.where, { types: { set: ['pim/capture'] }, 'tags-all': { set: ['role/journal'] } })
    assert.equal(request.limit, 100)
    requests.push(request.cursor)
    assert.ok(expected.has(request.cursor), `unexpected query cursor: ${request.cursor}`)
    return expected.get(request.cursor)
  } }
  return { client, requests }
}

const page = (items, cursor = null, seq = 42) => ({ items, cursor, 'snapshot-seq': seq })

test('capture preserves exact text and commits the immutable preview with a fresh operation ID', async () => {
  const text = '\uFEFF  동해 🌊 e\u0301\t\r\n\n\u2028\u0000"=\\  '
  const operationIds = new Set()
  let expectedId
  const { client, calls } = mockWrite({
    mutatePreview: request => {
      assert.equal(request.ops.length, 1)
      const [op] = request.ops
      assert.equal(op.op, 'record/create')
      assert.equal(op.record.type, 'pim/capture')
      assert.deepEqual(op.record.fields, { 'pim/body': text, 'pim/tags': { set: ['role/journal'] } })
      assert.equal(op.record['recorded-at'], undefined)
      assert.equal(op.meta.provenance['captured-at'].toISOString(), '2026-03-08T06:30:00.010Z')
      expectedId = op.meta.provenance['operation-id']
    },
  })
  const prepared = tuple => {
    calls.push('prepared')
    assert.deepEqual(tuple, { space: SPACE, 'operation-id': expectedId, 'preview-id': PREVIEW, 'preview-digest': DIGEST })
    operationIds.add(tuple['operation-id'])
  }
  for (let i = 0; i < 2; i++) {
    const result = await captureJournal(client, SPACE, text, '2026-03-08T01:30:00.01-05:00', prepared)
    assert.equal(result['transaction-id'], expectedId)
    assert.equal(result['captured-at'], '2026-03-08T06:30:00.010Z')
    assert.deepEqual(result.items[0].ref, ['stable-space', 'r-1'])
  }
  assert.equal(operationIds.size, 2)
  assert.deepEqual(calls, ['preview', 'prepared', 'commit', 'preview', 'prepared', 'commit'])
})

test('blank or malformed captures never preview; a mismatched preview never commits', async () => {
  const { client, calls } = mockWrite()
  for (const text of ['', '\u0085\t\n  \u00a0', '\ud800']) {
    await assert.rejects(captureJournal(client, SPACE, text, undefined, assert.fail), /nonblank Unicode/)
  }
  for (const at of ['2026-02-29T12:00:00Z', '2026-03-08T01:30:00', '2026-12-09T24:00:00Z', '2026-12-09T01:00:00.0123Z']) {
    await assert.rejects(captureJournal(client, SPACE, 'text', at, assert.fail), /ISO instant/)
  }
  assert.deepEqual(calls, [])
  const corrupt = mockWrite({ mutatePreview: request => { request.ops[0].record.fields['pim/body'] = 'trimmed' } })
  await assert.rejects(captureJournal(corrupt.client, SPACE, '  text  ', undefined, assert.fail), { code: 'invalid-journal-preview' })
  assert.deepEqual(corrupt.calls, ['preview'])
})

test('loss of commit response checks the matching receipt, not a second PUT or preview', async () => {
  const { client, calls } = mockWrite({ put: () => { throw new TypeError('fetch failed') } })
  let tuple
  const result = await captureJournal(client, SPACE, 'synthetic text', undefined, prepared => { tuple = prepared })
  assert.equal(result.status, 'committed')
  assert.equal(result['transaction-id'], tuple['operation-id'])
  assert.deepEqual(calls, ['preview', 'commit', 'receipt'])
})

test('missing or mismatched receipt leaves the commit outcome unknown', async () => {
  for (const get of [() => { throw new QsError('transaction not found', { status: 404, code: 'not-found' }) },
    receipt => ({ ...receipt, 'preview-digest': `sha256:${'0'.repeat(64)}` })]) {
    const { client, calls } = mockWrite({ put: () => 'invalid HTTP success body', get })
    let tuple
    await assert.rejects(captureJournal(client, SPACE, 'synthetic text', undefined, prepared => { tuple = prepared }),
      { code: 'journal-commit-unknown', message: /Do not recapture or replay/ })
    assert.deepEqual(calls, ['preview', 'commit', 'receipt'])
    await assert.rejects(journalReceipt(client, SPACE, tuple['operation-id'], PREVIEW, DIGEST), /does not prove the write did not apply/)
    assert.deepEqual(calls, ['preview', 'commit', 'receipt', 'receipt'])
  }
})

test('a structured v1 rejection is not retried or reported as committed', async () => {
  const responses = [
    '{:error/code :preview-expired :error/message "preview expired"}',
    '#:error{:code :preview-expired :message "preview expired"}',
  ]
  for (const body of responses.map(parseEdn)) {
    const { client, calls } = mockWrite({ put: () => { throw new QsError('410 Gone', { status: 410, body }) } })
    await assert.rejects(captureJournal(client, SPACE, 'synthetic text', undefined, () => {}),
      { code: 'preview-expired', message: 'preview expired' })
    assert.deepEqual(calls, ['preview', 'commit'])
  }
})

test('Journal reads all pages before local-day selection across the spring DST boundary', async () => {
  const text = '  동해 🌊\t\r\n\n'
  const p1 = [entry('before', '2026-03-08T04:59:59.999Z'), entry('first', '2026-03-08T05:00:00Z', text),
    ...Array.from({ length: 98 }, (_, i) => entry(`old-${i}`, '2025-01-01T00:00:00Z'))]
  const p2 = [entry('last', '2026-03-09T03:59:59.999Z'), entry('after', '2026-03-09T04:00:00Z')]
  const { client, requests } = pages(new Map([[0, page(p1, 100)], [100, page(p2)]]))
  const result = await readJournal(client, SPACE, 'America/New_York', '2026-03-08')
  assert.deepEqual(requests, [0, 100])
  assert.equal(result['snapshot-seq'], 42)
  assert.deepEqual(result.items.map(item => item.ref[1]), ['first', 'last'])
  assert.deepEqual(result.items.map(item => item['local-date']), ['2026-03-08', '2026-03-08'])
  assert.equal(result.items[0].text, text)
  assert.equal(result.items[0]['captured-at'], '2026-03-08T05:00:00.000Z')
  assert.equal(result.items[0]['recorded-at'], '2026-12-09T05:00:00.000Z')
  assert.deepEqual(parseEdn(stringifyEdn(result)), result)
})

test('local date handles repeated hours and skipped calendar dates', async () => {
  const fall = [entry('before', '2026-11-01T03:59:59.999Z'), entry('earlier', '2026-11-01T05:30:00Z'),
    entry('later', '2026-11-01T06:30:00Z'), entry('last', '2026-11-02T04:59:59.999Z'),
    entry('after', '2026-11-02T05:00:00Z')]
  const found = await readJournal(pages(new Map([[0, page(fall)]])).client, SPACE, 'America/New_York', '2026-11-01')
  assert.deepEqual(found.items.map(item => item.ref[1]), ['earlier', 'later', 'last'])
  const apia = [entry('before', '2011-12-30T09:59:59.999Z'), entry('after', '2011-12-30T10:00:00Z')]
  const client = pages(new Map([[0, page(apia)]])).client
  const all = await readJournal(client, SPACE, 'Pacific/Apia')
  assert.deepEqual(all.items.map(item => item['local-date']), ['2011-12-29', '2011-12-31'])
  assert.deepEqual((await readJournal(client, SPACE, 'Pacific/Apia', '2011-12-30')).items, [])
})

test('Journal rejects an absent or invalid named zone and invalid calendar dates before querying', async () => {
  const client = { query: assert.fail }
  for (const zone of [undefined, '+09:00', 'Not/A_Zone']) {
    await assert.rejects(readJournal(client, SPACE, zone), /IANA time zone/)
  }
  await assert.rejects(readJournal(client, SPACE, 'UTC', '2026-02-29'), /valid YYYY-MM-DD/)
})

test('paged query fails on snapshot drift, skipped cursor or duplicate refs', async () => {
  const first = entry('first', '2026-01-01T00:00:00Z')
  const drift = pages(new Map([[0, page([first], 1)], [1, page([], null, 43)]]))
  await assert.rejects(readJournal(drift.client, SPACE, 'UTC'), { code: 'journal-snapshot-changed' })
  assert.deepEqual(drift.requests, [0, 1])
  const badCursor = pages(new Map([[0, page([first], 10)]]))
  await assert.rejects(readJournal(badCursor.client, SPACE, 'UTC'), { code: 'invalid-journal-query' })
  const duplicate = pages(new Map([[0, page([first], 1)], [1, page([first])]]))
  await assert.rejects(readJournal(duplicate.client, SPACE, 'UTC'), { code: 'invalid-journal-query' })
})
