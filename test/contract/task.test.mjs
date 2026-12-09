import assert from 'node:assert/strict'
import { mkdtemp, mkdir, rm, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { test } from 'node:test'
import { parseEDNString } from 'edn-data'
import { start } from '../../bundles/qs-server/boot.mjs'

const parse = text => parseEDNString(text, { mapAs: 'object', keywordAs: 'string' })
const field = (item, name) => item.record.fields[`pim/${name}`] ?? item.record.fields.val?.[name]
const code = value => value.val?.code ?? value['error/code']
const uuidText = value => value?.tag === 'uuid' ? value.val : value
const uuid = () => crypto.randomUUID()

test('managed Task derivation preserves its source and rejects forged or stale transitions', async t => {
  delete process.env.QS_API_TOKEN
  const root = await mkdtemp(join(tmpdir(), 'qs-task-'))
  const spaces = join(root, 'spaces')
  const space = join(spaces, 'notes')
  const spaceDef = join(root, 'spaces.edn')
  const config = { profile: 'server', host: '127.0.0.1', port: 0, root, spacesFile: spaceDef }
  let handle
  t.after(async () => {
    try { await handle?.stop() } finally { await rm(root, { recursive: true, force: true }) }
  })
  await mkdir(join(space, 'Library'), { recursive: true })
  await writeFile(spaceDef, `{:version 1 :default "notes" :spaces [{:name "notes" :path ${JSON.stringify(space)}}]}`)
  await writeFile(join(space, 'Library/PIM.md'), `# Synthetic PIM

\`\`\`edn
{:pim/pack 2
 :pim/types {:pim/capture {:required #{:body}}
             :pim/task {:required #{:title}}}}
\`\`\`
`)
  const api = async (path, { method = 'GET', body, status = 200 } = {}) => {
    const response = await fetch(`http://127.0.0.1:${handle.port}${path}`, {
      method,
      headers: body ? { 'content-type': 'application/edn' } : {},
      body,
    })
    const text = await response.text()
    if (status !== null) assert.equal(response.status, status, text)
    return { response, value: parse(text) }
  }
  const commit = async (ops) => {
    const preview = await api('/v1/spaces/notes/previews', { method: 'POST', body: `{:ops [${ops}]}`, status: 201 })
    const id = preview.value['preview-id']
    const transaction = `{:preview-id #uuid ${JSON.stringify(id)} :preview-digest ${JSON.stringify(preview.value.digest)}}`
    const receipt = await api(`/v1/spaces/notes/transactions/${uuid()}`, { method: 'PUT', body: transaction, status: 201 })
    return { preview: preview.value, receipt: receipt.value }
  }
  const query = async (type) => (await api('/v1/spaces/notes/query', {
    method: 'POST', body: `{:where {:types #{${type}}} :limit 100}`,
  })).value

  handle = await start(config)
  const first = await commit('{:op :record/create :temp-id "c1" :record {:type :pim/capture :fields {:pim/body "raw source" :pim/tags #{"role/journal"}}}}')
  const source = first.receipt.items[0]
  assert.equal(source.status, 'new')

  const task = await commit(`{:op :task/derive :temp-id "task" :source ${JSON.stringify(source.ref)} :source-revision ${JSON.stringify(source.revision)} :title "Review source"}`)
  assert.equal(task.receipt.items[0].action, 'task/derive')
  assert.equal(task.receipt.items[0].after, 'open')
  assert.deepEqual(task.receipt.items[0].source, source.ref)
  const taskRef = task.receipt.items[0].ref
  const taskRevision = task.receipt.items[0].revision
  assert.equal(field((await query(':pim/capture')).items[0], 'body'), 'raw source')
  assert.equal((await query(':pim/task')).items.length, 1)

  const done = await commit(`{:op :task/complete :ref ${JSON.stringify(taskRef)} :revision ${JSON.stringify(taskRevision)}}`)
  assert.equal(done.receipt.items[0].action, 'task/complete')
  assert.equal(done.receipt.items[0].after, 'done')
  assert.notEqual(done.receipt.items[0].revision, taskRevision)

  const stale = await api('/v1/spaces/notes/previews', {
    method: 'POST',
    body: `{:ops [{:op :task/complete :ref ${JSON.stringify(taskRef)} :revision ${JSON.stringify(taskRevision)}}]}`,
    status: 409,
  })
  assert.equal(code(stale.value), 'revision-conflict')

  const forged = await api('/v1/spaces/notes/previews', {
    method: 'POST',
    body: `{:ops [{:op :record/patch :ref ${JSON.stringify(taskRef)} :set-fields {:pim/status :done}}]}`,
    status: 409,
  })
  assert.equal(code(forged.value), 'managed-task')

  const forgedMeta = await api('/v1/spaces/notes/previews', {
    method: 'POST',
    body: `{:ops [{:op :record/create :temp-id "fake" :record {:type :pim/task :fields {:pim/title "fake" :pim/status :open}} :meta {:qs/task {:source ${JSON.stringify(source.ref)}}}}]}`,
    status: 409,
  })
  assert.equal(code(forgedMeta.value), 'managed-task')

  // A successful state write leaves a same-write marker; losing its receipt must
  // be reported as unknown rather than replayed as a second mutation.
  const transactionPath = join(space, '.qs/pim/transactions')
  await rm(join(transactionPath, `${done.receipt['transaction-id']}.edn`))
  const unknown = await api(`/v1/spaces/notes/transactions/${done.receipt['transaction-id']}`, { status: 409 })
  assert.equal(code(unknown.value), 'transaction-reconciliation-required')
  const retry = await api(`/v1/spaces/notes/transactions/${done.receipt['transaction-id']}`, {
    method: 'PUT', status: 409,
    body: `{:preview-id #uuid ${JSON.stringify(uuidText(done.receipt['preview-id']))} :preview-digest ${JSON.stringify(done.receipt['preview-digest'])}}`,
  })
  assert.equal(code(retry.value), 'transaction-reconciliation-required')

  await handle.stop()
  handle = await start(config)
  const after = await query(':pim/task')
  assert.equal(field(after.items[0], 'status'), 'done')
  assert.deepEqual(after.items[0].record.ref, taskRef)
})
