import assert from 'node:assert/strict'
import { cp, mkdir, mkdtemp, realpath, rm, symlink, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { test } from 'node:test'
import { parseEDNString } from 'edn-data'

const repo = fileURLToPath(new URL('../../', import.meta.url))
const parse = text => parseEDNString(text, { mapAs: 'object', keywordAs: 'string' })

test('headless composition boots and restores v1 records without workbench source or assets', async t => {
  const scratch = await realpath(tmpdir())
  const root = await mkdtemp(join(scratch, 'qs-headless-'))
  const app = join(root, 'app')
  const data = join(root, 'data')
  let handle
  t.after(async () => {
    try {
      await handle?.stop()
    } finally {
      assert.equal(dirname(root), scratch)
      await rm(root, { recursive: true, force: true })
    }
  })

  // No plugins/qs-workbench, browser source, render.mjs, Java build or UI artifacts.
  for (const source of ['apps/qs/boot.mjs', 'apps/qs/src/qs/main.cljs', 'profiles', 'apps/qs/server.bundle.edn', 'bundles/qs-base', 'bundles/qs-pim', 'bundles/qs-ui', 'bundles/qs-objects', 'packages/qs-core', 'packages/qs-base', 'packages/qs-runtime', 'packages/qs-host', 'packages/qs-pim', 'packages/qs-revision', 'render.mjs']) {
    const dest = join(app, source)
    await mkdir(dirname(dest), { recursive: true })
    await cp(join(repo, source), dest, { recursive: true, filter: (src) => !/[\\/](node_modules|target|test-results|\.shadow-cljs)([\\/]|$)/.test(src) })
  }
  await symlink(join(repo, 'node_modules'), join(app, 'node_modules'), 'junction')
  await mkdir(join(data, 'spaces/notes/Library'), { recursive: true })
  await writeFile(join(data, 'spaces/notes/한글 note.md'), '---\ntitle: Synthetic\n---\nFixture body\n')
  await writeFile(join(data, 'spaces/notes/Library/PIM.md'), [
    '# Synthetic vocabulary',
    '```edn',
    '{:pim/pack 2 :pim/types {:pim/capture {:required #{:body}}}}',
    '```',
  ].join('\n'))
  await writeFile(join(data, 'auth.edn'), `{:tokens [
    {:token "fixture-reader" :subject "reader" :scopes #{:space/read}}
    {:token "fixture-writer" :subject "writer" :scopes #{:space/read :space/prepare :space/commit}}]}`)
  const { start, stop } = await import(pathToFileURL(join(app, 'apps/qs/boot.mjs')).href)
  const config = { profile: 'server', host: '127.0.0.1', port: 0, root: data }
  handle = await start(config)

  const send = (path, options) => fetch(`http://127.0.0.1:${handle.port}${path}`, options)
  const api = async (path, { method = 'GET', body, token = 'fixture-writer', status = 200 } = {}) => {
    const response = await send(path, { method, body, headers: { authorization: `Bearer ${token}`, 'content-type': 'application/edn' } })
    const text = await response.text()
    assert.equal(response.status, status, text)
    assert.match(response.headers.get('content-type'), /^application\/edn/)
    return parse(text)
  }
  const prefix = '/v1/spaces/notes'
  assert.equal((await (await send('/api/health')).json()).ok, true)
  assert.equal((await send('/v1/spaces')).status, 401, 'headless still requires configured credentials')
  assert.equal((await api('/v1/spaces')).spaces[0].name, 'notes')
  const page = await api(`${prefix}/pages/${encodeURIComponent('한글 note.md')}`)
  assert.equal(page.body, 'Fixture body\n')
  assert.equal(page.frontmatter.title, 'Synthetic')
  assert.equal(page.path, '한글 note.md')

  for (const path of ['/', '/s/notes', '/spaces/notes', '/api/workbench', '/api/spaces', '/workbench.css', '/assets/app.js', '/js/main.js']) {
    assert.equal((await send(path)).status, 404, `${path} requires a UI composition`)
  }
  assert.equal((await send('/api/commands', { method: 'POST', body: '{"id":"palette/open"}' })).status, 404)

  const info = await api(prefix)
  const ops = '{:vocabulary {:id :quicksilver/pim :version 2} :ops [{:op :record/create :temp-id "t1" :record {:type :pim/capture :fields {:pim/body "headless fixture"}}}]}'
  await api(`${prefix}/previews`, { method: 'POST', body: ops, token: 'fixture-reader', status: 403 })
  const preview = await api(`${prefix}/previews`, { method: 'POST', body: ops, status: 201 })
  const transaction = '{:preview-id #uuid ' + JSON.stringify(preview['preview-id']) + ' :preview-digest ' + JSON.stringify(preview.digest) + '}'
  const txPath = `${prefix}/transactions/headless-fixture`
  const receipt = await api(txPath, { method: 'PUT', body: transaction, status: 201 })
  const [{ ref, revision }] = receipt.items
  assert.equal(ref[0], info['space/id'])
  await Promise.all([handle.stop(), stop()])

  handle = await start(config)
  assert.equal((await api(prefix))['space/id'], ref[0])
  assert.deepEqual(await api(txPath, { method: 'PUT', body: transaction }), receipt)
  const records = await api(`${prefix}/query`, { method: 'POST', body: '{:where {:types #{:pim/capture}}}' })
  assert.equal(records.items.length, 1)
  assert.deepEqual(records.items[0].record.ref, ref)
  assert.equal(records.items[0].record.revision, revision)
  const { fields } = records.items[0].record
  assert.equal(fields['pim/body'] ?? fields.val?.body, 'headless fixture')
})
