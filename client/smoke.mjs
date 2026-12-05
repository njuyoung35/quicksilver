/**
 * Headless smoke test for the built Lit workbench bundle.
 *
 * happy-dom provides the DOM; fetch is stubbed. The client boots through the
 * command API (`space/switch`) and opens overlays through command effects.
 */
import { Window } from 'happy-dom'

const window = new Window({ url: 'http://qs.local/' })
const { document } = window
document.body.innerHTML = '<qs-workbench></qs-workbench>'

const keys = [
  'window', 'document', 'navigator', 'localStorage', 'location', 'history',
  'customElements', 'HTMLElement', 'HTMLInputElement', 'Element', 'Node',
  'DocumentFragment', 'CSSStyleSheet', 'MutationObserver', 'ResizeObserver',
  'getComputedStyle', 'requestAnimationFrame', 'cancelAnimationFrame',
  'matchMedia', 'Event', 'EventTarget', 'CustomEvent', 'KeyboardEvent', 'Window',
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

const commands = [
  { id: 'space/switch', palette: false, title: 'Switch space', category: 'Navigation' },
  { id: 'page/open', palette: false, title: 'Open page', category: 'Navigation' },
  { id: 'page/save', title: 'Save page', category: 'Page', key: 'Mod-S' },
  { id: 'palette/open', title: 'Command palette', category: 'View', key: 'Mod-Shift-P' },
  { id: 'picker/open', title: 'Go to page', category: 'View', key: 'Mod-K' },
  { id: 'overlay/close', palette: false, title: 'Close overlay', category: 'View', key: 'Escape' },
  { id: 'dock/toggle', title: 'Toggle dock', category: 'View' },
  { id: 'theme/toggle', title: 'Toggle theme', category: 'View' },
]

const workbench = {
  space: 'docs',
  api: 1,
  config: { explorer: { 'show-empty-folders': true } },
  provenance: { config: {} },
  views: {},
  commands,
  containers: {
    titlebar: {
      id: 'titlebar', region: 'titlebar', layout: 'row', size: { height: 48 }, rules: { toolbar: true },
      items: [{ id: 'page-name', type: 'titlebar/page-name', title: 'Page name', source: 'page-name', order: 10 }],
      toolbar: [],
    },
    ilhs: {
      id: 'ilhs', region: 'ilhs', layout: 'column', size: { width: 280, 'min-width': 200, 'max-width': 420 }, rules: { resizable: true },
      items: [{ id: 'explorer', type: 'explorer/tree', title: 'Explorer', source: 'explorer', order: 10 }],
      toolbar: [],
    },
    main: {
      id: 'main', region: 'main', layout: 'fill', size: {},
      items: [{ id: 'texteditor', type: 'view/texteditor', title: 'Text editor', order: 10 }],
      toolbar: [],
    },
    bhs: {
      id: 'bhs', region: 'bhs', layout: 'tabs', size: { height: 240, 'min-height': 120, 'max-height': 480 }, rules: { resizable: true },
      items: [{ id: 'overview', type: 'view/overview', title: 'Overview', order: 10 }],
      toolbar: [],
    },
    statusbar: {
      id: 'statusbar', region: 'statusbar', layout: 'row', size: { height: 24 },
      items: [{ id: 'space', type: 'statusbar/space', title: 'Space' }],
      toolbar: [],
    },
    overlay: {
      id: 'overlay', region: 'overlay', layout: 'overlay', size: { width: 640, 'max-width': 720, 'max-height': 480 }, rules: { modal: true },
      items: [
        { id: 'command-palette', type: 'palette/command', title: 'Command palette', placeholder: 'Type a command', order: 10 },
        { id: 'page-picker', type: 'picker/page', title: 'Go to page', placeholder: 'Search pages', order: 20 },
      ],
      toolbar: [],
    },
  },
}

const text = '# Home\n\n- [ ] task\n'
const pagePatch = {
  space: 'docs',
  workbench,
  pages: ['index.md', 'adr.md'],
  folders: ['empty'],
  overview: { space: 'docs', pages: 2, tasks: { open: 1, done: 0 }, links: 0, tags: [] },
  currentPath: 'index.md',
  pageMeta: { path: 'index.md', frontmatter: { author: 'deepseek' } },
  text,
  savedText: text,
  dirty: false,
  savedAt: null,
  overlay: null,
  error: null,
  loading: false,
}

function commandResponse (id, args) {
  switch (id) {
    case 'space/switch':
      return { ok: true, id, effects: [{ effect: 'store/patch', value: pagePatch }, { effect: 'history/push', url: '/s/docs/index.md' }] }
    case 'palette/open':
      return { ok: true, id, effects: [{ effect: 'overlay/open', view: 'command-palette' }] }
    case 'picker/open':
      return { ok: true, id, effects: [{ effect: 'overlay/open', view: 'page-picker' }] }
    case 'overlay/close':
      return { ok: true, id, effects: [{ effect: 'overlay/close' }] }
    case 'page/open': {
      const next = args?.path ?? 'index.md'
      return { ok: true, id, effects: [
        { effect: 'store/patch', value: { ...pagePatch, currentPath: next, text: `# ${next}\n`, savedText: `# ${next}\n`, overlay: null } },
        { effect: 'history/push', url: `/s/docs/${next}` },
      ] }
    }
    case 'page/save':
      return { ok: true, id, effects: [{ effect: 'store/patch', value: { savedText: args?.text ?? text, dirty: false } }] }
    default:
      return { ok: true, id, effects: [] }
  }
}

globalThis.fetch = async (input, options = {}) => {
  const url = new URL(String(input), 'http://qs.local')
  const json = (data) => new Response(JSON.stringify(data), { status: 200, headers: { 'content-type': 'application/json' } })
  if (url.pathname === '/api/spaces') return json({ spaces: [{ name: 'docs', path: 'docs' }] })
  if (url.pathname === '/api/commands') {
    const body = JSON.parse(options.body ?? '{}')
    return json(commandResponse(body.id, body.args))
  }
  return new Response('not found', { status: 404 })
}

const errors = []
process.on('uncaughtException', (error) => errors.push(error))
process.on('unhandledRejection', (error) => errors.push(error))
window.addEventListener('error', (event) => errors.push(event.error ?? new Error(String(event.message))))

await import('./dist/app.js')
await new Promise((resolve) => setTimeout(resolve, 1200))

const root = document.querySelector('qs-workbench')
const bodyText = root?.textContent ?? ''
const checks = [
  ['workbench mounted', root !== null && root.children.length > 0],
  ['page name rendered', bodyText.includes('index.md')],
  ['explorer rendered', root?.querySelector('qs-explorer') !== null],
  ['empty folder rendered', root?.querySelectorAll('.qs-tree-folder').length === 1],
  ['editor rendered', root?.querySelector('qs-texteditor') !== null],
  ['no captured errors', errors.length === 0],
]

window.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'P', metaKey: true, shiftKey: true, bubbles: true }))
await new Promise((resolve) => setTimeout(resolve, 300))
const paletteRendered = root?.querySelector('qs-command-palette') !== null
const pickerCommand = [...(root?.querySelectorAll('.qs-overlay-item') ?? [])].find((button) => button.textContent.includes('Go to page'))
pickerCommand?.click()
await new Promise((resolve) => setTimeout(resolve, 300))
const pickerRendered = root?.querySelector('qs-page-picker') !== null
window.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))
await new Promise((resolve) => setTimeout(resolve, 200))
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
