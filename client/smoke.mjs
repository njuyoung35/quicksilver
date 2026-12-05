/**
 * Headless smoke test for the built Lit workbench bundle.
 *
 * happy-dom provides the DOM; fetch is stubbed with minimal API responses,
 * including an EDN workbench payload. It fails if the shell cannot mount.
 */
import { Window } from 'happy-dom'

const window = new Window({ url: 'http://qs.local/' })
const { document } = window
document.body.innerHTML = '<qs-workbench></qs-workbench>'

const keys = [
  'window', 'document', 'navigator', 'localStorage', 'location', 'history',
  'customElements', 'HTMLElement', 'HTMLInputElement', 'Element', 'Node', 'DocumentFragment',
  'CSSStyleSheet', 'MutationObserver', 'ResizeObserver', 'getComputedStyle',
  'requestAnimationFrame', 'cancelAnimationFrame', 'matchMedia', 'Event',
  'EventTarget', 'CustomEvent', 'KeyboardEvent', 'Window',
]
for (const key of keys) {
  const value = window[key]
  Object.defineProperty(globalThis, key, {
    value: typeof value === 'function' ? value.bind(window) : value,
    configurable: true,
    writable: true,
  })
}
globalThis.requestAnimationFrame = (callback) => setTimeout(() => callback(Date.now()), 0)
globalThis.cancelAnimationFrame = (id) => clearTimeout(id)
globalThis.matchMedia = window.matchMedia?.bind(window) ?? (() => ({ matches: false, addEventListener() {}, removeEventListener() {} }))

const workbenchEdn = `{:qs/workbench 1 :space "docs" :api 1
 :config {:explorer {:show-empty-folders true} :space-switcher {:show true}}
 :provenance {:config {}}
 :views {"page-name" {:id "page-name" :title "Page name" :type :titlebar/page-name}
         "explorer" {:id "explorer" :title "Explorer" :type :explorer/tree}
         "command-palette" {:id "command-palette" :title "Command palette" :type :palette/command :activation {:commands ["palette/open"] :key "Mod-Shift-P"}}
         "page-picker" {:id "page-picker" :title "Go to page" :type :picker/page :activation {:commands ["picker/open"] :key "Mod-K"}}}
 :containers {"titlebar" {:id "titlebar" :region :titlebar :layout :row :size {:height 48} :rules {:toolbar true}
                          :items [{:id "page-name" :type :titlebar/page-name :title "Page name" :order 10}] :toolbar []}
              "ilhs" {:id "ilhs" :region :ilhs :layout :column :size {:width 280 :min-width 200 :max-width 420} :rules {:resizable true}
                      :items [{:id "explorer" :type :explorer/tree :title "Explorer" :source "explorer" :order 10}] :toolbar []}
              "main" {:id "main" :region :main :layout :fill :size {}
                      :items [{:id "texteditor" :type :view/texteditor :title "Text editor" :order 10}] :toolbar []}
              "bhs" {:id "bhs" :region :bhs :layout :tabs :size {:height 240 :min-height 120 :max-height 480} :rules {:resizable true}
                     :items [{:id "overview" :type :view/overview :title "Overview" :order 10}] :toolbar []}
              "statusbar" {:id "statusbar" :region :statusbar :layout :row :size {:height 24}
                           :items [{:id "space" :type :statusbar/space :title "Space"}] :toolbar []}
              "overlay" {:id "overlay" :region :overlay :layout :overlay :size {:width 640} :rules {:modal true}
                         :items [{:id "command-palette" :type :palette/command :title "Command palette" :placeholder "Type a command"
                                  :commands [{:id "page/save" :title "Save page"} {:id "picker/open" :title "Go to page"}]
                                  :activation {:commands ["palette/open"] :key "Mod-Shift-P"} :order 10}
                                 {:id "page-picker" :type :picker/page :title "Go to page" :placeholder "Search pages"
                                  :activation {:commands ["picker/open"] :key "Mod-K"} :order 20}] :toolbar []}}}`

globalThis.fetch = async (input) => {
  const url = new URL(String(input), 'http://qs.local')
  const json = (data) => new Response(JSON.stringify(data), { status: 200, headers: { 'content-type': 'application/json' } })
  const text = (body) => new Response(body, { status: 200, headers: { 'content-type': 'application/edn' } })
  if (url.pathname === '/api/spaces') return json({ spaces: [{ name: 'docs', path: 'docs' }] })
  if (url.pathname === '/api/spaces/docs/pages') return json({ pages: ['index.md', 'adr.md'] })
  if (url.pathname === '/api/spaces/docs/tree') return json({ space: 'docs', folders: ['empty'], pages: ['index.md', 'adr.md'] })
  if (url.pathname === '/api/spaces/docs/page') return json({ path: url.searchParams.get('path'), frontmatter: { author: 'deepseek' }, body: '# Home\n\n- [ ] task\n' })
  if (url.pathname === '/api/spaces/docs/overview') return json({ space: 'docs', pages: 2, tasks: { open: 1, done: 0 }, links: 0, tags: [] })
  if (url.pathname === '/api/workbench') return text(workbenchEdn)
  return new Response('not found', { status: 404 })
}

const errors = []
process.on('uncaughtException', (error) => errors.push(error))
process.on('unhandledRejection', (error) => errors.push(error))
window.addEventListener('error', (event) => errors.push(event.error ?? new Error(String(event.message))))

await import('./dist/app.js')
await new Promise((resolve) => setTimeout(resolve, 1200))

const root = document.querySelector('qs-workbench')
const text = root?.textContent ?? ''
const checks = [
  ['workbench mounted', root !== null && root.children.length > 0],
  ['page name rendered', text.includes('index.md')],
  ['explorer rendered', root?.querySelector('qs-explorer') !== null],
  ['empty folder rendered', root?.querySelectorAll('.qs-tree-folder').length === 1],
  ['editor rendered', root?.querySelector('qs-texteditor') !== null],
  ['no captured errors', errors.length === 0],
]

// Overlay regression: command palette -> picker -> Esc.
window.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'P', metaKey: true, shiftKey: true, bubbles: true }))
await new Promise((resolve) => setTimeout(resolve, 250))
const paletteRendered = root?.querySelector('qs-command-palette') !== null
const pickerCommand = [...(root?.querySelectorAll('.qs-overlay-item') ?? [])].find((button) => button.textContent.includes('Go to page'))
pickerCommand?.click()
await new Promise((resolve) => setTimeout(resolve, 250))
const pickerRendered = root?.querySelector('qs-page-picker') !== null
window.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))
await new Promise((resolve) => setTimeout(resolve, 150))
const overlayClosed = root?.querySelector('.qs-overlay-panel') === null
checks.push(
  ['command palette opens', paletteRendered],
  ['palette switches to picker', pickerRendered],
  ['overlay closes on Escape', overlayClosed],
)

let failed = false
for (const [label, passed] of checks) {
  if (!passed) failed = true
  console.log(`${passed ? '  ok  ' : '  ✗   '}${label}`)
}
for (const error of errors) console.log(`\n${error?.stack ?? error}`)
if (failed) {
  console.error('\nclient smoke failed')
  process.exit(1)
}
console.log('\nclient smoke passed')
