/**
 * Headless smoke test for the built workbench bundle.
 *
 * happy-dom provides the DOM; fetch is stubbed with minimal API responses.
 * It catches the failure mode that bit us once: a render error unmounting the
 * whole React tree (leaving only <div id="root">).
 */
import { Window } from 'happy-dom'

const window = new Window({ url: 'http://qs.local/' })
const { document } = window
document.body.innerHTML = '<div id="root"></div>'

const keys = ['window', 'document', 'navigator', 'localStorage', 'location', 'history', 'HTMLElement', 'Node', 'MutationObserver', 'ResizeObserver', 'getComputedStyle', 'requestAnimationFrame', 'cancelAnimationFrame', 'matchMedia']
for (const key of keys) {
  const value = window[key]
  Object.defineProperty(globalThis, key, { value: typeof value === 'function' ? value.bind(window) : value, configurable: true, writable: true })
}
globalThis.requestAnimationFrame = (callback) => setTimeout(() => callback(Date.now()), 0)
globalThis.cancelAnimationFrame = (id) => clearTimeout(id)
globalThis.matchMedia = window.matchMedia?.bind(window) ?? (() => ({ matches: false, addEventListener() {}, removeEventListener() {} }))
globalThis.Window = window.Window

globalThis.fetch = async (input) => {
  const url = new URL(String(input), 'http://qs.local')
  const json = (data) => new Response(JSON.stringify(data), { status: 200, headers: { 'content-type': 'application/json' } })
  if (url.pathname === '/api/spaces') return json({ spaces: [{ name: 'docs', path: 'docs' }] })
  if (url.pathname === '/api/spaces/docs/pages') return json({ pages: ['index.md', 'adr.md'] })
  if (url.pathname === '/api/spaces/docs/page') return json({ path: url.searchParams.get('path'), frontmatter: { author: 'deepseek' }, body: '# Home\n\n- [ ] task\n' })
  if (url.pathname === '/api/spaces/docs/overview') return json({ space: 'docs', pages: 2, tasks: { open: 1, done: 0 }, links: 0, tags: [] })
  return new Response('not found', { status: 404 })
}

const errors = []
process.on('uncaughtException', (error) => errors.push(error))
process.on('unhandledRejection', (error) => errors.push(error))
window.addEventListener('error', (event) => errors.push(event.error ?? new Error(String(event.message))))

await import('./dist/app.js')
await new Promise((resolve) => setTimeout(resolve, 1200))

const root = document.getElementById('root')
const text = root.textContent ?? ''
const checks = [
  ['root renders children', root.children.length > 0],
  ['shell text present', text.includes('quicksilver')],
  ['page opened', text.includes('index.md') || text.includes('adr.md')],
  ['no error boundary', !text.includes('Workbench error')],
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
