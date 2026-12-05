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
  'EventTarget', 'CustomEvent', 'Window',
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
 :config {:explorer {:show-empty-folders true}}
 :provenance {:config {}}
 :layout {:titlebar {:height 48} :lhs {:width 48} :ilhs {:width 280} :bhs {:height 240} :statusbar {:height 24}}
 :regions {:titlebar {:items [{:id "page-name" :type :titlebar/page-name}]}
           :ilhs {:items [{:id "explorer" :type :explorer/tree :source "explorer"}]}
           :main {:items [{:id "editor" :type :view/texteditor}]}
           :bhs {:items [{:id "overview" :type :view/overview}]}
           :statusbar {:items [{:id "space" :type :statusbar/space}]}}}`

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
