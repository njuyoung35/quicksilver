import assert from 'node:assert/strict'
import { mkdir, mkdtemp, realpath, rm, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { test } from 'node:test'
import { addClassPath, loadString } from 'nbb'

for (const source of ['packages/qs-core/src/', 'packages/qs-host/src/', 'bundles/qs-workbench/src/']) {
  addClassPath(fileURLToPath(new URL(`../../${source}`, import.meta.url)))
}

test('a caller supplies a new point without editing the core validator', async () => {
  const definitions = await loadString(`
    (do (require '[qs.core.registry :as registry])
        (let [value {:format :edn}
              snapshot (registry/snapshot #{:fixture/storage}
                                          [{:point :fixture/storage :id :memory :owner "test" :value value}])]
          (clj->js (registry/definitions-at snapshot :fixture/storage))))`)
  assert.deepEqual(definitions, [{ format: 'edn' }])
})

test('legacy declarations are read without evaluating their implementation; invalid references have owners', async t => {
  const scratch = await realpath(tmpdir())
  const root = await mkdtemp(join(scratch, 'qs-plan-'))
  t.after(async () => {
    assert.equal(dirname(root), scratch)
    await rm(root, { recursive: true, force: true })
  })
  await mkdir(join(root, 'alpha'))
  await writeFile(join(root, 'alpha/plugin.edn'), '{:qs/plugin 1 :id "alpha" :views ["view.edn"] :view-containers ["container.edn"] :modules ["entry.cljs"]}')
  await writeFile(join(root, 'alpha/container.edn'), '{:qs/container 1 :id "main" :region :main :layout :column}')
  const view = '{:qs/view 1 :id "sample" :title "Sample" :type :example/render :placements [{:container "main" :slot :items}]}'
  await writeFile(join(root, 'alpha/view.edn'), view)
  await writeFile(join(root, 'alpha/entry.cljs'), '(throw (js/Error. "a manifest read must not evaluate me"))\n')
  const load = await loadString(`
    (do (require '[qs.workbench.legacy-plan :as plan])
        (fn [dir]
          (let [value (plan/read-plan dir)]
            (clj->js {:ok (:ok? value) :problems (:problems value)
                      :views (mapv :id (plan/views-of value)) :code (plan/code-modules value)}))))`)
  const initial = load(root)
  assert.equal(initial.ok, true)
  assert.deepEqual(initial.views, ['sample'])
  assert.deepEqual(initial.code, [{ dir: join(root, 'alpha'), path: 'entry.cljs', plugin: 'alpha' }])

  await writeFile(join(root, 'alpha/view.edn'), view.replace(':container "main"', ':container "missing"'))
  let invalid = load(root)
  assert.equal(invalid.ok, false)
  assert.equal(invalid.problems[0].code, 'missing-definition')
  assert.deepEqual(invalid.problems[0].owner, { plugin: 'alpha', 'definition-path': 'view.edn' })
  assert.deepEqual(invalid.code, [])

  await writeFile(join(root, 'alpha/view.edn'), view)
  await mkdir(join(root, 'beta'))
  await writeFile(join(root, 'beta/plugin.edn'), '{:qs/plugin 1 :id "beta" :views ["rename.edn"]}')
  await writeFile(join(root, 'beta/rename.edn'), view)
  invalid = load(root)
  assert.equal(invalid.ok, false)
  assert.equal(invalid.problems[0].code, 'duplicate-definition')
  assert.deepEqual(invalid.problems[0].owners, [
    { plugin: 'alpha', 'definition-path': 'view.edn' },
    { plugin: 'beta', 'definition-path': 'rename.edn' },
  ])
  assert.deepEqual(invalid.views, [])
})
