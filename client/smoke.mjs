/**
 * Headless smoke test for the built Lit workbench bundle.
 *
 * happy-dom provides the DOM; fetch is stubbed. The client boots through the
 * command API (`navigation/switch-space`) and opens overlays through command effects.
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
  'matchMedia', 'Event', 'EventTarget', 'CustomEvent', 'KeyboardEvent', 'PointerEvent', 'Window',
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
  { id: 'navigation/switch-space', palette: false, title: 'Switch space', category: 'Navigation', context: ['space', 'path'] },
  { id: 'navigation/open-page', palette: false, title: 'Open page', category: 'Navigation', context: ['space', 'path'] },
  { id: 'editor/save', title: 'Save page', category: 'Editor', scope: 'editor', key: 'Mod-S', context: ['space', 'path', 'text'] },
  { id: 'palette/open', title: 'Command palette', category: 'View', key: 'Ctrl-/', context: [] },
  { id: 'picker/open', title: 'Go to page', category: 'View', key: 'Mod-K', context: [] },
  { id: 'overlay/close', palette: false, title: 'Close overlay', category: 'View', key: 'Escape', context: [] },
  { id: 'view:toggle-left-sidebar', title: 'Toggle left sidebar', category: 'View', context: [] },
  { id: 'view:toggle-right-sidebar', title: 'Toggle right sidebar', category: 'View', context: [] },
  { id: 'view:toggle-panel', title: 'Toggle panel', category: 'View', context: [] },
  { id: 'view:toggle-theme', title: 'Toggle theme', category: 'View', context: [] },
  { id: 'file:new-file', title: 'New file', category: 'File', form: { title: 'New file', submit: 'Create' }, args: {
    space: { type: 'string', source: 'context', hidden: true, required: true },
    parent: { type: 'folder', label: 'Folder', source: 'context', default: 'current-dir', required: true, 'allow-empty': true },
    name: { type: 'string', label: 'Name', widget: 'text', required: true, 'non-empty': true, placeholder: 'untitled' },
  }, context: ['space', 'path'] },
  { id: 'file:new-folder', title: 'New folder', category: 'File', form: { title: 'New folder', submit: 'Create' }, args: {
    space: { type: 'string', source: 'context', hidden: true, required: true },
    parent: { type: 'folder', label: 'Folder', source: 'context', default: 'current-dir', required: true, 'allow-empty': true },
    name: { type: 'string', label: 'Name', widget: 'text', required: true, 'non-empty': true, placeholder: 'untitled' },
  }, context: ['space', 'path'] },
  { id: 'file:rename', title: 'Rename', category: 'File', form: { title: 'Rename', submit: 'Rename' }, args: {
    space: { type: 'string', source: 'context', hidden: true, required: true },
    path: { type: 'path', label: 'Item', source: 'current-page', required: true, widget: 'file-picker' },
    name: { type: 'string', label: 'New name', widget: 'text', required: true, 'non-empty': true, initial: 'current-name' },
  }, context: ['space', 'path'] },
  { id: 'file:delete', title: 'Move to trash', category: 'File', form: { title: 'Move to trash', submit: 'Move to trash' }, args: {
    space: { type: 'string', source: 'context', hidden: true, required: true },
    path: { type: 'path', label: 'Item', source: 'current-page', required: true, widget: 'file-picker' },
    confirm: { type: 'boolean', label: 'Move to trash?', widget: 'confirm', required: true },
  }, context: ['space', 'path'] },
  { id: 'file:move', title: 'Move to…', category: 'File', form: { title: 'Move page', submit: 'Move' }, args: {
    space: { type: 'string', source: 'context', hidden: true, required: true },
    path: { type: 'path', label: 'Page', source: 'current-page', required: true, widget: 'file-picker' },
    targetDir: { type: 'folder', label: 'Destination', widget: 'folder-picker', required: true, 'allow-empty': true },
  }, context: ['space', 'path'] },
  { id: 'developer:toggle-devtools', title: 'Inspect Quicksilver', category: 'Developer', context: [] },
  { id: 'developer:open-browser-devtools', title: 'Inspect in browser DevTools', category: 'Developer', context: [] },
  { id: 'objects/open-inbox', title: 'Open time inbox', category: 'Objects', key: 'Mod-Shift-T', context: ['space', 'client', 'zone'] },
  { id: 'objects/capture', palette: false, title: 'Capture time entry', category: 'Objects', context: ['space', 'client', 'zone'], args: { text: { type: 'string' } } },
  { id: 'objects/refresh', palette: false, title: 'Refresh object index', category: 'Objects', context: ['space'] },
]

const workbench = {
  space: 'docs',
  api: 1,
  config: { explorer: { 'show-empty-folders': true } },
  provenance: { config: {} },
  views: {},
  commands,
  'command-namespaces': [
    { name: 'editor', count: 1 }, { name: 'file', count: 5 }, { name: 'navigation', count: 2 },
    { name: 'palette', count: 1 }, { name: 'picker', count: 1 }, { name: 'view', count: 4 },
    { name: 'explorer', count: 0 }, { name: 'developer', count: 2 },
  ],
  'input-prefixes': [{
    id: 'command-namespaces', prefix: '/', mode: 'namespace', source: 'command-namespaces',
    placeholder: 'Find a command namespace', commit: '{namespace}: ', hint: 'Enter inserts a namespace',
  }],
  containers: {
    titlebar: {
      id: 'titlebar', region: 'titlebar', layout: 'row', size: { height: 48 }, rules: { toolbar: true },
      slots: { items: { layout: 'row', gap: 8, align: 'center' }, toolbar: { position: 'end', gap: 4 } },
      items: [{ id: 'page-name', type: 'titlebar/page-name', title: 'Page name', source: 'page-name', order: 10 }],
      toolbar: [
        { id: 'toggle-left-button', type: 'ui/icon-button', title: 'Toggle left sidebar', icon: 'sidebar-left', command: ['command', 'view:toggle-left-sidebar'], source: 'toggle-left-button', order: 10 },
        { id: 'toggle-right-button', type: 'ui/icon-button', title: 'Toggle right sidebar', icon: 'sidebar-right', command: ['command', 'view:toggle-right-sidebar'], source: 'toggle-right-button', order: 20 },
        { id: 'toggle-panel-button', type: 'ui/icon-button', title: 'Toggle panel', icon: 'panel-bottom', command: ['command', 'view:toggle-panel'], source: 'toggle-panel-button', order: 30 },
        { id: 'objects-time-button', type: 'ui/icon-button', title: 'Time inbox', icon: 'clock', command: ['command', 'objects/open-inbox'], source: 'objects-time-button', order: 35 },
        { id: 'save-button', type: 'ui/icon-button', title: 'Save', icon: 'save', command: ['command', 'editor/save'], source: 'save-button', order: 40 },
        { id: 'theme-button', type: 'ui/icon-button', title: 'Theme', icon: 'theme', command: ['command', 'view:toggle-theme'], source: 'theme-button', order: 50 },
      ],
    },
    ilhs: {
      id: 'ilhs', region: 'ilhs', layout: 'column', size: { width: 280, 'min-width': 200, 'max-width': 420 }, rules: { resizable: true },
      items: [{
        id: 'explorer', type: 'explorer/tree', title: 'Explorer', source: 'explorer', order: 10,
        menus: [
          { id: 'explorer/folder', when: { op: 'eq', left: { key: 'explorer.target.kind' }, right: { literal: 'folder' } }, items: [
            { command: 'file:new-file' },
            { command: 'file:new-folder' },
            { separator: true },
            { command: 'file:rename' },
            { command: 'file:delete', danger: true },
          ] },
          { id: 'explorer/page', when: "explorer.target.kind == 'page'", items: [
            { command: 'navigation/open-page', title: 'Open' },
            { separator: true },
            { command: 'file:rename' },
            { command: 'file:move', title: 'Move to…' },
            { command: 'file:delete', danger: true },
          ] },
          { id: 'explorer/root', when: "explorer.target.kind == 'root'", items: [
            { command: 'file:new-file' },
            { command: 'file:new-folder' },
          ] },
        ],
        keybindings: [
          { key: 'N', command: 'file:new-file', when: "explorer.target.kind == 'folder' || explorer.target.kind == 'root'" },
          { key: 'Shift-N', command: 'file:new-folder', when: "explorer.target.kind == 'folder' || explorer.target.kind == 'root'" },
          { key: 'r', command: 'file:rename', when: "explorer.target.kind == 'page' || explorer.target.kind == 'folder'" },
          { key: 'Delete', command: 'file:delete', when: "explorer.target.kind == 'page' || explorer.target.kind == 'folder'" },
          { key: 'M', command: 'file:move', when: "explorer.target.kind == 'page'" },
        ],
      }],
      toolbar: [],
    },
    rhs: {
      id: 'rhs', region: 'rhs', layout: 'column', size: { width: 320, 'min-width': 240, 'max-width': 480 }, rules: { resizable: true },
      slots: { items: { layout: 'column', align: 'stretch' }, toolbar: { position: 'top', gap: 4 } },
      items: [{ id: 'rhs-aux', type: 'rhs/aux', title: 'Inspector', order: 10 }],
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
        { id: 'objects-inbox', type: 'objects/inbox', title: 'Time inbox', placeholder: 'Write a time entry…', order: 5 },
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
  pages: ['index.md', 'adr.md', 'Library/Objects.md', 'config.md'],
  folders: ['empty', 'Library'],
  special: { library: 'Library', config: 'config.md', 'object-model': 'Library/Objects.md' },
  tree: [
    { type: 'folder', name: 'empty', path: 'empty', children: [], empty: true },
    { type: 'folder', name: 'Library', path: 'Library', children: [
      { type: 'page', name: 'Objects.md', path: 'Library/Objects.md' },
    ], empty: false },
    { type: 'page', name: 'adr.md', path: 'adr.md' },
    { type: 'page', name: 'config.md', path: 'config.md' },
    { type: 'page', name: 'index.md', path: 'index.md' },
  ],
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

const objectsState = {
  space: 'docs',
  'space-id': 'space-smoke',
  entries: [],
  pages: [{ ref: ['space-smoke', 'page:index.md'], kind: 'page', mime: 'text/markdown', title: 'index', path: 'index.md', mentions: [{ kind: 'mention', handle: 'capture', target: ['space-smoke', 'taxon:capture'], status: 'resolved' }], tags: [] }],
  taxa: [{ ref: ['space-smoke', 'taxon:capture'], kind: 'taxon', title: 'Capture', handle: '@capture' }],
  frames: [],
  mentions: [],
  backlinks: {},
  stats: { entries: 0, pages: 0, taxa: 1, frames: 0 },
}

function commandResponse (id, args, context = {}) {
  switch (id) {
    case 'navigation/switch-space':
      return { ok: true, id, effects: [{ effect: 'store/patch', value: pagePatch }, { effect: 'history/replace', url: '/s/docs/index.md' }] }
    case 'palette/open':
      return { ok: true, id, effects: [{ effect: 'overlay/open', view: 'command-palette' }] }
    case 'picker/open':
      return { ok: true, id, effects: [{ effect: 'overlay/open', view: 'page-picker' }] }
    case 'overlay/close':
      return { ok: true, id, effects: [{ effect: 'overlay/close' }] }
    case 'view:toggle-left-sidebar':
      return { ok: true, id, effects: [{ effect: 'view/toggle', target: 'left' }] }
    case 'view:toggle-right-sidebar':
      return { ok: true, id, effects: [{ effect: 'view/toggle', target: 'right' }] }
    case 'view:toggle-panel':
      return { ok: true, id, effects: [{ effect: 'view/toggle', target: 'panel' }] }
    case 'view:toggle-theme':
      return { ok: true, id, effects: [{ effect: 'theme/toggle' }] }
    case 'file:new-file':
    case 'file:new-folder':
    case 'file:rename':
    case 'file:delete':
    case 'file:move':
      return { ok: true, id, effects: [] }
    case 'developer:toggle-devtools':
      return { ok: true, id, effects: [{ effect: 'developer/toggle-devtools' }] }
    case 'developer:open-browser-devtools':
      return { ok: true, id, effects: [{ effect: 'developer/open-browser-devtools' }] }
    case 'navigation/open-page': {
      if (args?.path === 'missing.md') return { ok: false, id, error: 'page not found: docs/missing.md' }
      const next = args?.path ?? 'index.md'
      return { ok: true, id, effects: [
        { effect: 'store/patch', value: { ...pagePatch, currentPath: next, text: `# ${next}\n`, savedText: `# ${next}\n`, overlay: null } },
        { effect: 'history/push', url: `/s/docs/${next}` },
      ] }
    }
    case 'editor/save':
      return { ok: true, id, effects: [{
        effect: 'save/applied',
        space: context.space ?? 'docs',
        path: context.path ?? 'index.md',
        text: context.text ?? '',
        savedAt: new Date().toISOString(),
      }] }
    case 'objects/open-inbox':
      return { ok: true, id, effects: [
        { effect: 'store/patch', value: { objects: objectsState } },
        { effect: 'overlay/open', view: 'objects-inbox' },
      ] }
    case 'objects/refresh':
      return { ok: true, id, effects: [{ effect: 'store/patch', value: { objects: objectsState } }] }
    case 'objects/capture': {
      const entry = {
        id: 'entry-1',
        ref: ['space-smoke', 'entry-1'],
        kind: 'entry',
        text: args?.text ?? '',
        'recorded-at': '2026-12-06T01:30:00.000Z',
        'recorded-by': context.client ?? 'smoke-client',
        'recorded-zone': context.zone ?? 'UTC',
        mentions: [],
        tags: [],
      }
      objectsState.entries = [entry]
      objectsState.stats = { ...objectsState.stats, entries: 1 }
      return { ok: true, id, effects: [
        { effect: 'store/patch', value: { objects: objectsState } },
        { effect: 'overlay/open', view: 'objects-inbox' },
      ] }
    }
    default:
      return { ok: true, id, effects: [] }
  }
}

const commandRequests = []
globalThis.fetch = async (input, options = {}) => {
  const url = new URL(String(input), 'http://qs.local')
  const json = (data) => new Response(JSON.stringify(data), { status: 200, headers: { 'content-type': 'application/json' } })
  if (url.pathname === '/api/spaces') return json({ spaces: [{ name: 'docs', path: 'docs' }] })
  if (url.pathname === '/api/commands') {
    const body = JSON.parse(options.body ?? '{}')
    commandRequests.push(body)
    return json(commandResponse(body.id, body.args, body.context))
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
  ['statusbar identifies legacy UI', root?.querySelector('.qs-statusbar [data-qs-ui-mode="legacy"]')?.textContent?.trim() === 'legacy'],
  ['page name rendered', bodyText.includes('index.md')],
  ['explorer rendered', root?.querySelector('qs-explorer') !== null],
  ['empty folder rendered', root?.querySelectorAll('.qs-tree-folder').length === 2],
  ['editor rendered', root?.querySelector('qs-texteditor') !== null],
  ['no captured errors', errors.length === 0],
]

const bootstrapRequest = commandRequests.find((request) => request.id === 'navigation/switch-space')
checks.push(
  ['bootstrap does not push history', bootstrapRequest?.context?.push === false],
  ['canonical history URL', window.location.pathname === '/s/docs/index.md'],
)
const cm = root?.querySelector('.cm-content')
const cmBeforePalette = cm?.textContent ?? ''
cm?.dispatchEvent(new window.KeyboardEvent('keydown', { key: '/', ctrlKey: true, bubbles: true, cancelable: true }))
await new Promise((resolve) => setTimeout(resolve, 300))
const paletteRequest = commandRequests.find((request) => request.id === 'palette/open')
const paletteRendered = root?.querySelector('qs-command-palette') !== null
const cmUnchanged = (root?.querySelector('.cm-content')?.textContent ?? '') === cmBeforePalette
const pickerCommand = [...(root?.querySelectorAll('.qs-overlay-item') ?? [])].find((button) => button.textContent.includes('Go to page'))
pickerCommand?.click()
await new Promise((resolve) => setTimeout(resolve, 300))
const pickerRendered = root?.querySelector('qs-page-picker') !== null
window.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))
await new Promise((resolve) => setTimeout(resolve, 200))
const overlayClosed = root?.querySelector('.qs-overlay-panel') === null
// Shortcut scope: editor/save only runs when the editor has focus.
const saveBefore = commandRequests.filter((request) => request.id === 'editor/save').length
const editorContent = root?.querySelector('.cm-content')
const saveEvent = new window.KeyboardEvent('keydown', { key: 's', ctrlKey: true, bubbles: true, cancelable: true })
editorContent?.dispatchEvent(saveEvent)
await new Promise((resolve) => setTimeout(resolve, 250))
const savePrevented = saveEvent.defaultPrevented
const saveAfterEditor = commandRequests.filter((request) => request.id === 'editor/save').length
document.body.dispatchEvent(new window.KeyboardEvent('keydown', { key: 's', ctrlKey: true, bubbles: true }))
await new Promise((resolve) => setTimeout(resolve, 250))
const saveAfterBody = commandRequests.filter((request) => request.id === 'editor/save').length
checks.push(
  ['editor-scoped save runs in editor', saveAfterEditor === saveBefore + 1 && savePrevented],
  ['editor-scoped save is not global', saveAfterBody === saveAfterEditor],
)

// Toolbar slots and view toggles (desktop).
const toolbar = root?.querySelector('.qs-titlebar .qs-slot-toolbar')
const toolbarCount = toolbar?.querySelectorAll('.qs-icon').length ?? 0
await root.executeCommand('view:toggle-left-sidebar')
const leftHidden = root?.querySelector('.qs-body .qs-lhs') === null
await root.executeCommand('view:toggle-left-sidebar')
const leftRestored = root?.querySelector('.qs-body .qs-lhs') !== null
await root.executeCommand('view:toggle-right-sidebar')
const rightShown = root?.querySelector('.qs-body > .qs-rhs') !== null
await root.executeCommand('view:toggle-right-sidebar')
await root.executeCommand('view:toggle-panel')
const panelHidden = root?.querySelector('.qs-bhs') === null
await root.executeCommand('view:toggle-panel')
const panelRestored = root?.querySelector('.qs-bhs') !== null
checks.push(
  ['toolbar slot renders icons', toolbarCount === 6],
  ['left sidebar toggle hides lhs/ilhs', leftHidden && leftRestored],
  ['right sidebar toggle shows rhs', rightShown],
  ['panel toggle hides bhs', panelHidden && panelRestored],
)

// Dirty guard and save race.
root.store.setText('# dirty')
globalThis.confirm = () => false
const blocked = await root.executeCommand('navigation/open-page', { path: 'adr.md' })
checks.push(['dirty navigation blocked', blocked?.reason === 'dirty'])
root.store.setText(text)
root.store.setText('# typing')
const pendingSave = root.executeCommand('editor/save')
root.store.setText('# concurrent edit')
await pendingSave
checks.push(
  ['save race keeps dirty', root.store.state.dirty === true && Boolean(root.store.state.savedAt)],
)

checks.push(
  ['palette request omits page text', paletteRequest?.context?.text === undefined],
  ['palette shortcut bypasses CM comment', cmUnchanged],
  ['command palette opens', paletteRendered],
  ['palette switches to picker', pickerRendered],
  ['overlay closes on Escape', overlayClosed],
)

// Command palette namespace prefix and completion.
await root.executeCommand('palette/open')
await new Promise((resolve) => setTimeout(resolve, 250))
const paletteInput = root?.querySelector('qs-command-palette input')
paletteInput.value = '/ed..'
paletteInput.dispatchEvent(new window.Event('input', { bubbles: true }))
await new Promise((resolve) => setTimeout(resolve, 200))
const namespaceMode = root?.querySelector('.qs-overlay-mode')?.textContent?.includes('Namespaces') === true
const namespaceSuggestion = root?.querySelector('.qs-overlay-item')?.textContent?.includes('editor') === true
paletteInput.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }))
await new Promise((resolve) => setTimeout(resolve, 250))
const committed = paletteInput.value === 'editor: '
const editorCommands = [...root?.querySelectorAll('.qs-overlay-item') ?? []].map((item) => item.textContent.replace(/\s+/g, ' ').trim())
paletteInput.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }))
await new Promise((resolve) => setTimeout(resolve, 200))

// Missing page recovery surface.
root.store.setText(root.store.state.savedText)
await root.executeCommand('navigation/open-page', { path: 'missing.md' })
await new Promise((resolve) => setTimeout(resolve, 250))
const recovery = root?.querySelector('.qs-recovery')
const recoveryPath = recovery?.querySelector('.qs-recovery-path')?.textContent?.trim()
recovery?.querySelector('.is-quiet')?.click()
await new Promise((resolve) => setTimeout(resolve, 200))
const recoveryClosed = root?.querySelector('.qs-recovery') === null

// Command palette opens a schema form for required args.
await root.executeCommand('palette/open')
await new Promise((resolve) => setTimeout(resolve, 250))
const formPaletteInput = root?.querySelector('qs-command-palette input')
formPaletteInput.value = 'New file'
formPaletteInput.dispatchEvent(new window.Event('input', { bubbles: true }))
await new Promise((resolve) => setTimeout(resolve, 200))
root?.querySelector('qs-command-palette .qs-overlay-item')?.click()
await new Promise((resolve) => setTimeout(resolve, 300))
const commandForm = root?.querySelector('qs-command-form')
const nameInput = commandForm?.querySelector('.qs-form-row input')
nameInput.value = 'new-note'
nameInput.dispatchEvent(new window.Event('input', { bubbles: true }))
commandForm?.querySelector('.qs-form-submit')?.click()
await new Promise((resolve) => setTimeout(resolve, 350))
const formRequest = commandRequests.filter((request) => request.id === 'file:new-file').at(-1)
const formClosed = root?.querySelector('qs-command-form') === null
window.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))
await new Promise((resolve) => setTimeout(resolve, 200))

// Explorer context menu and focus-stack shortcut resolution.
const pageRow = root?.querySelector('[data-qs-kind="page"][data-qs-path="adr.md"]')
pageRow?.dispatchEvent(new window.MouseEvent('contextmenu', { bubbles: true, cancelable: true, clientX: 80, clientY: 300 }))
await new Promise((resolve) => setTimeout(resolve, 350))
const pageMenu = root?.querySelector('.qs-context-menu')
const pageMenuText = pageMenu?.textContent?.replace(/\s+/g, ' ').trim() ?? ''
const treeIcons = root?.querySelectorAll('.qs-tree-icon svg').length ?? 0
window.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'Q', shiftKey: true, bubbles: true, cancelable: true }))
await new Promise((resolve) => setTimeout(resolve, 350))
const devtools = root?.querySelector('.qs-devtools')
devtools?.querySelector('.qs-devtools-close')?.click()
await new Promise((resolve) => setTimeout(resolve, 150))
const pageRowAgain = root?.querySelector('[data-qs-kind="page"][data-qs-path="adr.md"]')
pageRowAgain?.dispatchEvent(new window.MouseEvent('contextmenu', { bubbles: true, cancelable: true, clientX: 80, clientY: 300 }))
await new Promise((resolve) => setTimeout(resolve, 300))
window.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'r', bubbles: true, cancelable: true }))
await new Promise((resolve) => setTimeout(resolve, 450))
const renameInput = root?.querySelector('.qs-tree-input')
const renameVisible = renameInput?.value === 'adr.md'
renameInput?.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }))
await new Promise((resolve) => setTimeout(resolve, 200))
const renameClosed = root?.querySelector('.qs-tree-input') === null

const folderRow = root?.querySelector('[data-qs-kind="folder"][data-qs-path="empty"]')
folderRow?.dispatchEvent(new window.MouseEvent('contextmenu', { bubbles: true, cancelable: true, clientX: 80, clientY: 260 }))
await new Promise((resolve) => setTimeout(resolve, 350))
const folderMenuText = root?.querySelector('.qs-context-menu')?.textContent?.replace(/\s+/g, ' ').trim() ?? ''
window.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'n', bubbles: true, cancelable: true }))
await new Promise((resolve) => setTimeout(resolve, 450))
const createInput = root?.querySelector('.qs-tree-input')
const createVisible = createInput?.value === 'untitled.md'
createInput?.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }))
await new Promise((resolve) => setTimeout(resolve, 200))

const filter = root?.querySelector('.qs-tree-filter input')
const newPageBeforeFilter = commandRequests.filter((request) => request.id === 'file:new-file').length
filter?.focus()
filter?.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'n', bubbles: true, cancelable: true }))
await new Promise((resolve) => setTimeout(resolve, 150))
const newPageAfterFilter = commandRequests.filter((request) => request.id === 'file:new-file').length

checks.push(
  ['palette namespace prefix mode', namespaceMode && namespaceSuggestion],
  ['namespace completion inserts editor:', committed && editorCommands.some((text) => text.includes('Save page'))],
  ['missing page shows recovery', recovery !== null && recoveryPath?.includes('docs/missing.md')],
  ['recovery dismiss', recoveryClosed],
  ['palette command form opens and submits', commandForm !== null && formClosed && formRequest?.args?.name === 'new-note'],
  ['explorer icons rendered', treeIcons > 0],
  ['special explorer nodes', root?.querySelectorAll('.qs-tree-row.is-special').length === 3],
  ['explorer page menu', pageMenu !== null && pageMenuText.includes('Open') && pageMenuText.includes('Rename r') && pageMenuText.includes('Inspect Q') && pageMenuText.includes('Inspect Quicksilver Shift-Q')],
  ['Shift+Q opens Quicksilver inspector', devtools !== null],
  ['context menu hides after command', root?.querySelector('.qs-context-menu') === null],
  ['r opens inline rename', renameVisible && renameClosed],
  ['explorer folder menu', folderMenuText.includes('New file N') && folderMenuText.includes('New folder')],
  ['N opens inline create', createVisible],
  ['filter input suppresses context shortcuts', newPageAfterFilter === newPageBeforeFilter],
)

// Object index MVP: Time inbox and capture.
await root.executeCommand('objects/open-inbox')
await new Promise((resolve) => setTimeout(resolve, 300))
const objectsView = root?.querySelector('qs-objects-inbox')
const objectsInput = root?.querySelector('.qs-objects-input')
objectsInput.value = 'hello @capture'
objectsInput.dispatchEvent(new window.Event('input', { bubbles: true }))
await new Promise((resolve) => setTimeout(resolve, 150))
root?.querySelector('.qs-objects-capture')?.click()
await new Promise((resolve) => setTimeout(resolve, 350))
const objectCaptureRequest = commandRequests.filter((request) => request.id === 'objects/capture').at(-1)
const objectEntry = root?.querySelector('.qs-objects-entry')
const objectsPageContext = root?.querySelector('.qs-objects-page-context')
checks.push(
  ['object inbox opens', objectsView !== null],
  ['object capture request carries text', objectCaptureRequest?.args?.text === 'hello @capture'],
  ['object capture carries provenance', typeof objectCaptureRequest?.context?.client === 'string' && typeof objectCaptureRequest?.context?.zone === 'string'],
  ['object capture renders entry', objectEntry?.textContent?.includes('hello @capture') === true],
  ['object page context renders', objectsPageContext?.textContent?.includes('index.md') === true && objectsPageContext?.textContent?.includes('@capture') === true],
)
await root.executeCommand('overlay/close')
await new Promise((resolve) => setTimeout(resolve, 150))

// Mobile layout: drawer closed by default, swipe open/close.
globalThis.matchMedia = (query) => ({
  matches: query.includes('max-width'),
  addEventListener() {},
  removeEventListener() {},
})
window.dispatchEvent(new window.Event('resize'))
await new Promise((resolve) => setTimeout(resolve, 250))
const mobileShell = root?.querySelector('.qs-shell')
const mobileDrawer = root?.querySelector('.qs-drawer')
const mobileMenu = root?.querySelector('.qs-mobile-menu')
mobileMenu?.click()
await new Promise((resolve) => setTimeout(resolve, 200))
const drawerOpened = mobileDrawer?.classList.contains('is-open') === true
root?.dispatchEvent(new window.PointerEvent('pointerdown', { bubbles: true, clientX: 240, clientY: 300 }))
window.dispatchEvent(new window.PointerEvent('pointerup', { clientX: 120, clientY: 305 }))
await new Promise((resolve) => setTimeout(resolve, 200))
const drawerClosed = mobileDrawer?.classList.contains('is-open') === false
root?.dispatchEvent(new window.PointerEvent('pointerdown', { bubbles: true, clientX: window.innerWidth - 5, clientY: 300 }))
window.dispatchEvent(new window.PointerEvent('pointerup', { clientX: window.innerWidth - 140, clientY: 305 }))
await new Promise((resolve) => setTimeout(resolve, 200))
const rightDrawer = root?.querySelector('.qs-drawer-right')
const rightOpened = rightDrawer?.classList.contains('is-open') === true
root?.dispatchEvent(new window.PointerEvent('pointerdown', { bubbles: true, clientX: 100, clientY: 300 }))
window.dispatchEvent(new window.PointerEvent('pointerup', { clientX: 220, clientY: 305 }))
await new Promise((resolve) => setTimeout(resolve, 200))
const rightClosed = rightDrawer?.classList.contains('is-open') === false
checks.push(
  ['mobile shell active', mobileShell?.classList.contains('qs-mobile') === true],
  ['mobile hides dock and rhs', root?.querySelector('.qs-bhs') === null && root?.querySelector('.qs-body > .qs-rhs') === null],
  ['mobile drawer is full width', mobileDrawer?.getAttribute('style')?.includes('--qs-drawer-w:100%') === true],
  ['mobile drawer holds lhs/ilhs', Boolean(mobileDrawer?.querySelector('.qs-lhs')) && Boolean(mobileDrawer?.querySelector('.qs-ilhs'))],
  ['mobile menu opens drawer', drawerOpened],
  ['swipe closes left drawer', drawerClosed],
  ['right edge swipe opens rhs', rightOpened && Boolean(rightDrawer?.querySelector('.qs-rhs'))],
  ['swipe right closes rhs drawer', rightClosed],
  ['edge capture zones present', root?.querySelectorAll('.qs-mobile-edge').length === 2],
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
