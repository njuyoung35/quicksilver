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
  { id: 'explorer:new-page', title: 'New page', category: 'Explorer', context: ['space', 'path'] },
  { id: 'explorer:new-folder', title: 'New folder', category: 'Explorer', context: ['space', 'path'] },
  { id: 'explorer:rename', title: 'Rename', category: 'Explorer', context: ['space', 'path'] },
  { id: 'explorer:delete', title: 'Move to trash', category: 'Explorer', confirm: 'Move this item to .trash?', context: ['space', 'path'] },
  { id: 'explorer:move-page', title: 'Move to…', category: 'Explorer', context: ['space', 'path'] },
  { id: 'developer:toggle-devtools', title: 'Inspect Quicksilver', category: 'Developer', context: [] },
  { id: 'developer:open-browser-devtools', title: 'Inspect in browser DevTools', category: 'Developer', context: [] },
]

const workbench = {
  space: 'docs',
  api: 1,
  config: { explorer: { 'show-empty-folders': true } },
  provenance: { config: {} },
  views: {},
  commands,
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
        { id: 'save-button', type: 'ui/icon-button', title: 'Save', icon: 'save', command: ['command', 'editor/save'], source: 'save-button', order: 40 },
        { id: 'theme-button', type: 'ui/icon-button', title: 'Theme', icon: 'theme', command: ['command', 'view:toggle-theme'], source: 'theme-button', order: 50 },
      ],
    },
    ilhs: {
      id: 'ilhs', region: 'ilhs', layout: 'column', size: { width: 280, 'min-width': 200, 'max-width': 420 }, rules: { resizable: true },
      items: [{
        id: 'explorer', type: 'explorer/tree', title: 'Explorer', source: 'explorer', order: 10,
        menus: [
          { id: 'explorer/folder', when: "explorer.target.kind == 'folder'", items: [
            { command: 'explorer:new-page' },
            { command: 'explorer:new-folder' },
            { separator: true },
            { command: 'explorer:rename' },
            { command: 'explorer:delete', danger: true },
          ] },
          { id: 'explorer/page', when: "explorer.target.kind == 'page'", items: [
            { command: 'navigation/open-page', title: 'Open' },
            { separator: true },
            { command: 'explorer:rename' },
            { command: 'explorer:move-page', title: 'Move to…' },
            { command: 'explorer:delete', danger: true },
          ] },
          { id: 'explorer/root', when: "explorer.target.kind == 'root'", items: [
            { command: 'explorer:new-page' },
            { command: 'explorer:new-folder' },
          ] },
        ],
        keybindings: [
          { key: 'N', command: 'explorer:new-page', when: "explorer.target.kind == 'folder' || explorer.target.kind == 'root'" },
          { key: 'Shift-N', command: 'explorer:new-folder', when: "explorer.target.kind == 'folder' || explorer.target.kind == 'root'" },
          { key: 'r', command: 'explorer:rename', when: "explorer.target.kind == 'page' || explorer.target.kind == 'folder'" },
          { key: 'Delete', command: 'explorer:delete', when: "explorer.target.kind == 'page' || explorer.target.kind == 'folder'" },
          { key: 'M', command: 'explorer:move-page', when: "explorer.target.kind == 'page'" },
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
    case 'explorer:new-page':
      return { ok: true, id, effects: [{ effect: 'explorer/edit', mode: 'create-page', view: 'explorer', space: context.space ?? 'docs', parent: args?.parent ?? '' }] }
    case 'explorer:new-folder':
      return { ok: true, id, effects: [{ effect: 'explorer/edit', mode: 'create-folder', view: 'explorer', space: context.space ?? 'docs', parent: args?.parent ?? '' }] }
    case 'explorer:rename':
      return { ok: true, id, effects: [{ effect: 'explorer/edit', mode: 'rename', view: 'explorer', space: context.space ?? 'docs', path: args?.path ?? 'index.md' }] }
    case 'explorer:delete':
      return { ok: true, id, effects: [] }
    case 'explorer:move-page':
      return { ok: true, id, effects: [{ effect: 'explorer/move-mode', view: 'explorer', path: args?.path ?? 'index.md' }] }
    case 'developer:toggle-devtools':
      return { ok: true, id, effects: [{ effect: 'developer/toggle-devtools' }] }
    case 'developer:open-browser-devtools':
      return { ok: true, id, effects: [{ effect: 'developer/open-browser-devtools' }] }
    case 'navigation/open-page': {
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
  ['page name rendered', bodyText.includes('index.md')],
  ['explorer rendered', root?.querySelector('qs-explorer') !== null],
  ['empty folder rendered', root?.querySelectorAll('.qs-tree-folder').length === 1],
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
  ['toolbar slot renders icons', toolbarCount === 5],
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
const newPageBeforeFilter = commandRequests.filter((request) => request.id === 'explorer:new-page').length
filter?.focus()
filter?.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'n', bubbles: true, cancelable: true }))
await new Promise((resolve) => setTimeout(resolve, 150))
const newPageAfterFilter = commandRequests.filter((request) => request.id === 'explorer:new-page').length

checks.push(
  ['palette namespace prefix mode', namespaceMode && namespaceSuggestion],
  ['namespace completion inserts editor:', committed && editorCommands.some((text) => text.includes('Save page'))],
  ['explorer icons rendered', treeIcons > 0],
  ['explorer page menu', pageMenu !== null && pageMenuText.includes('Open') && pageMenuText.includes('Rename r') && pageMenuText.includes('Inspect Q') && pageMenuText.includes('Inspect Quicksilver Shift-Q')],
  ['Shift+Q opens Quicksilver inspector', devtools !== null],
  ['context menu hides after command', root?.querySelector('.qs-context-menu') === null],
  ['r opens inline rename', renameVisible && renameClosed],
  ['explorer folder menu', folderMenuText.includes('New page N') && folderMenuText.includes('New folder')],
  ['N opens inline create', createVisible],
  ['filter input suppresses context shortcuts', newPageAfterFilter === newPageBeforeFilter],
)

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
