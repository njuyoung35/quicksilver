import assert from 'node:assert/strict'
import { fileURLToPath } from 'node:url'
import { test } from 'node:test'
import { addClassPath, loadString } from 'nbb'

for (const path of ['packages/qs-runtime/src/', 'packages/qs-base/src/']) {
  addClassPath(fileURLToPath(new URL(`../../${path}`, import.meta.url)))
}

test('application failure unwinds reverse ownership and an old app cannot update a new one', async () => {
  const afterFailure = await loadString(`
    (do (require '[qs.runtime.application :as app])
        (let [released (atom [])]
          (try (app/compose!
                (fn [instance]
                  (app/own! instance #(swap! released conj :first))
                  (app/own! instance #(swap! released conj :second))
                  (throw (ex-info "bind failed" {}))))
               (catch :default _ nil))
          (clj->js @released)))`)
  assert.deepEqual(afterFailure, ['second', 'first'])

  const fixture = await loadString(`
    (do (require '[qs.runtime.application :as app] '[qs.commands :as commands]
                 '[qs.cancellation :as cancel])
        (let [a (app/create)
              b (app/create)
              finishers (atom {})
              cancellations (atom [])
              definition (fn [label]
                           {:id "fixture/save" :title "Fixture"
                            :handler (fn [{:keys [token]} _]
                                       (cancel/on-cancel! token #(swap! cancellations conj [label %]))
                                       (js/Promise.
                                        (fn [resolve _] (swap! finishers assoc label resolve))))})
              ca (commands/create! a [(definition "A")])
              cb (commands/create! b [(definition "B")])
              run (fn [runtime] (commands/invoke! runtime "same-request" {} "fixture/save" {}))]
          #js {:runA (fn [] (-> (js/Promise.resolve (run ca)) (.then clj->js)))
               :runB (fn [] (-> (js/Promise.resolve (run cb)) (.then clj->js)))
               :stopA #(app/stop! a) :stopB #(app/stop! b)
               :complete (fn [label] ((get @finishers label) {:fixture label}))
               :readA #(clj->js (app/inspect a)) :readB #(clj->js (app/inspect b))
               :cancelled #(clj->js @cancellations)
               :catalogA #(clj->js (commands/metadata ca))}))`)
  const a = fixture.runA()
  const b = fixture.runB()
  assert.match((await fixture.runA()).error, /already active/)
  fixture.stopA()
  fixture.stopA()
  assert.deepEqual(fixture.catalogA(), [])
  assert.deepEqual(fixture.cancelled(), [['A', 'application-stop']])
  fixture.complete('B')
  fixture.complete('A')
  assert.equal((await b).fixture, 'B')
  assert.equal((await a).cancelled, true)
  assert.deepEqual(fixture.readA(), { 'running?': false, resources: 0, trace: [] })
  assert.deepEqual(fixture.readB().trace.map(event => event.status), ['running', 'succeeded'])
  assert.match((await fixture.runA()).error, /application stopped/)
  fixture.stopB()
})
