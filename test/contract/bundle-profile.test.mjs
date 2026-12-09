import assert from 'node:assert/strict'
import { cp, mkdir, mkdtemp, realpath, rm, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { test } from 'node:test'
import { parseEDNString } from 'edn-data'
import { start } from '../../bundles/qs-server/boot.mjs'

const repo = fileURLToPath(new URL('../../', import.meta.url))
delete process.env.QS_API_TOKEN

test('only selected features and explicitly bound definitions take effect', async t => {
  const scratch = await realpath(tmpdir())
  const root = await mkdtemp(join(scratch, 'qs-composition-'))
  const pluginsDir = join(root, 'plugins')
  const data = join(root, 'data')
  let handle
  t.after(async () => {
    try { await handle?.stop() } finally {
      assert.equal(dirname(root), scratch)
      await rm(root, { recursive: true, force: true })
    }
  })
  await mkdir(pluginsDir)
  for (const plugin of ['qs-mobile', 'qs-objects', 'workbench-shell', 'workbench-explorer', 'workbench-editor', 'workbench-dock', 'workbench-command-palette', 'workbench-palette']) {
    await cp(join(repo, 'plugins', plugin), join(pluginsDir, plugin), { recursive: true })
  }
  for (const id of ['extra-panel', 'unbound']) await mkdir(join(pluginsDir, id))
  await writeFile(join(pluginsDir, 'extra-panel/plugin.edn'), '{:qs/plugin 1 :id "extra-panel" :views ["entry.edn"]}')
  await writeFile(join(pluginsDir, 'extra-panel/entry.edn'), `{:qs/view 1 :id "fixture-button" :title "Fixture" :type :ui/icon-button
    :placements [{:container "titlebar" :slot :toolbar :order 45}]}`)
  await writeFile(join(pluginsDir, 'unbound/plugin.edn'), '{:qs/plugin 1 :id "unbound" :modules ["entry.cljs"]}')
  await writeFile(join(pluginsDir, 'unbound/entry.cljs'), '(throw (js/Error. "file was evaluated"))')
  const base = { root: data, host: '127.0.0.1', port: 0, pluginsDir, profile: 'workbench' }
  const open = settings => start({ ...base, ...settings })
  const fetchPath = (path, options) => fetch(`http://127.0.0.1:${handle.port}${path}`, options)
  const workbench = async () => {
    const response = await fetchPath('/api/workbench')
    assert.equal(response.status, 200)
    return parseEDNString(await response.text(), { mapAs: 'object', keywordAs: 'string' })
  }
  const invoke = async (id) => (await fetchPath('/api/commands', {
    method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ id }),
  })).json()

  await assert.rejects(open({ dataPlugins: ['unbound'] }), /unbound code module unbound\/entry\.cljs/)
  await assert.rejects(open({ dataPlugins: ['unknown'] }), /selected plugin directory missing/)
  await assert.rejects(open({ disabledFeatures: ['unknown-feature'] }), /not available in this profile/)
  handle = await open({ dataPlugins: ['extra-panel'] })
  assert.deepEqual(handle.inspect().features, ['objects-inbox'])
  const preset = await workbench()
  assert.ok(preset.views['objects-inbox'])
  assert.ok(preset.views['fixture-button'])
  assert.equal((await invoke('objects/open-inbox')).ok, true)
  assert.equal(handle.inspect().trace.at(-1).status, 'succeeded')
  await assert.rejects(open({ disabledFeatures: ['objects-inbox'] }), /already running or starting/)
  assert.ok((await workbench()).views['objects-inbox'])
  await handle.stop()
  assert.equal(handle.inspect()['running?'], false)
  assert.equal(handle.inspect().resources, 0)

  handle = await open({ disabledFeatures: ['objects-inbox'] })
  const reduced = await workbench()
  assert.deepEqual(handle.inspect().features, [])
  assert.equal(reduced.views['objects-inbox'], undefined)
  assert.equal(reduced.views['fixture-button'], undefined)
  assert.ok(reduced.views['command-palette'])
  assert.deepEqual(reduced.commands.filter(command => command.id.startsWith('objects/')), [])
  assert.equal((await invoke('objects/open-inbox')).ok, false)
  assert.equal((await fetchPath('/v1/spaces')).status, 200, 'PIM remains available without its optional overlay')
})
