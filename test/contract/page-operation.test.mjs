import assert from 'node:assert/strict'
import { fileURLToPath } from 'node:url'
import { test } from 'node:test'
import { addClassPath, loadString } from 'nbb'

test('page operation consumes a reader and preserves the plain page result without starting HTTP', async () => {
  addClassPath(fileURLToPath(new URL('../../packages/qs-base/src/', import.meta.url)))
  addClassPath(fileURLToPath(new URL('../../packages/qs-pim/src/', import.meta.url)))
  const outcome = await loadString(`
    (do (require '[qs.page :as page])
        (let [calls (atom [])
              reader (fn [space path]
                       (swap! calls conj [space path])
                       (when (= path "record.md")
                         (merge {:path path} (page/parse-frontmatter "---\\ntitle: Fixture\\n---\\nRaw body"))))]
          (clj->js {:page (page/read-one reader {:space "notes" :path "record.md"})
                    :absent (page/read-one reader {:space "notes" :path "absent.md"})
                    :invalid (page/read-one reader {:space "notes" :path nil})
                    :calls @calls})))`)
  assert.deepEqual(outcome, {
    page: { path: 'record.md', frontmatter: { title: 'Fixture' }, 'frontmatter-text': 'title: Fixture', body: 'Raw body' },
    absent: null,
    invalid: null,
    calls: [['notes', 'record.md'], ['notes', 'absent.md']],
  })
})
