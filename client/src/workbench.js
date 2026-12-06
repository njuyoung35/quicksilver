import { LitElement, html, nothing } from 'lit'
import { html as staticHtml, unsafeStatic } from 'lit/static-html.js'
import { QsStore } from './store.js'
import * as api from './api.js'
import { parseRoute } from './util.js'
import { tagFor } from './registry.js'
import { evaluateWhen } from './when.js'
import { icon } from './icons.js'
import { resolveFields, missingFields, formFields, normalizeArgs, parentDir, basename } from './command-args.js'

function px (value, fallback) {
  const number = Number(value)
  return Number.isFinite(number) ? number : fallback
}

function containerByRegion (containers, region) {
  return Object.values(containers ?? {}).find((container) => container.region === region) ?? null
}

function containerSize (containers, region) {
  return containerByRegion(containers, region)?.size ?? {}
}

function layoutStyle (containers, overrides = {}) {
  const titlebar = containerSize(containers, 'titlebar')
  const lhs = containerSize(containers, 'lhs')
  const ilhs = containerSize(containers, 'ilhs')
  const bhs = containerSize(containers, 'bhs')
  const statusbar = containerSize(containers, 'statusbar')
  return [
    `--qs-titlebar-h:${px(titlebar.height, 48)}px`,
    `--qs-lhs-w:${px(lhs.width, 48)}px`,
    `--qs-ilhs-w:${px(overrides.ilhsWidth ?? ilhs.width, 280)}px`,
    `--qs-bhs-h:${px(overrides.bhsHeight ?? bhs.height, 240)}px`,
    `--qs-statusbar-h:${px(statusbar.height, 24)}px`,
  ].join(';')
}

function overlayStyle (container) {
  const size = container?.size ?? {}
  const parts = []
  if (size.width) parts.push(`width:${px(size.width, 640)}px`)
  if (size['max-width']) parts.push(`max-width:${px(size['max-width'], 720)}px`)
  if (size['max-height']) parts.push(`max-height:${px(size['max-height'], 480)}px`)
  return parts.join(';')
}

const DEFAULT_MOBILE = {
  breakpoint: 768,
  'hide-containers': ['lhs', 'ilhs', 'bhs', 'rhs'],
  drawer: {
    containers: ['lhs', 'ilhs'],
    'right-containers': ['rhs'],
    edge: 'left',
    'edge-width': 28,
    width: '100%',
    toggle: true,
  },
}

function matchShortcut (event, shortcut) {
  const parts = shortcut.split('-').map((part) => part.toLowerCase())
  const key = parts.pop()
  const mod = parts.includes('mod')
  const ctrl = parts.includes('ctrl')
  const meta = parts.includes('meta')
  const shift = parts.includes('shift')
  const alt = parts.includes('alt')
  const modMatches = mod ? (event.metaKey || event.ctrlKey) : true
  const ctrlMatches = parts.includes('ctrl') ? event.ctrlKey : true
  const metaMatches = parts.includes('meta') ? event.metaKey : true
  return event.key.toLowerCase() === key && modMatches && ctrlMatches && metaMatches &&
    event.shiftKey === shift && event.altKey === alt
}

/** A view container: renders its item/toolbar slots from the container EDN. */
export class QsContainer extends LitElement {
  static properties = {
    container: { attribute: false },
    store: { attribute: false },
    activeView: { attribute: false },
  }

  constructor () {
    super()
    this._activeTab = null
  }

  createRenderRoot () {
    return this
  }

  itemView (item) {
    const tag = tagFor(item?.type)
    return staticHtml`<${unsafeStatic(tag)} .item=${item} .store=${this.store}></${unsafeStatic(tag)}>`
  }

  items () {
    return this.container?.items ?? []
  }

  toolbar () {
    return this.container?.toolbar ?? []
  }

  slots () {
    return this.container?.slots ?? {}
  }

  itemsLayout () {
    return this.slots().items?.layout ?? this.container?.layout ?? 'column'
  }

  toolbarPosition () {
    const configured = this.slots().toolbar?.position
    if (configured) return configured
    return this.itemsLayout() === 'column' ? 'top' : 'end'
  }

  slotStyle (config) {
    const styles = []
    if (config?.gap !== undefined) styles.push(`--qs-slot-gap:${config.gap}px`)
    if (config?.align) styles.push(`align-items:${config.align}`)
    return styles.join(';')
  }

  toolbarView (position) {
    const toolbar = this.toolbar()
    if (toolbar.length === 0) return nothing
    return html`<div class="qs-slot-toolbar" data-position=${position} style=${this.slotStyle(this.slots().toolbar)}>${toolbar.map((item) => this.itemView(item))}</div>`
  }

  itemsView (layout) {
    const items = this.items()
    if (items.length === 0) return nothing
    const direction = layout === 'row' || layout === 'fill' ? 'row' : 'column'
    return html`<div class="qs-slot-items ${direction}" style=${this.slotStyle(this.slots().items)}>${items.map((item) => this.itemView(item))}</div>`
  }

  renderTabs () {
    const items = this.items()
    const toolbar = this.toolbar()
    if (items.length === 0 && toolbar.length === 0) return nothing
    const active = items.find((item) => item.id === this._activeTab) ?? items[0]
    const position = this.toolbarPosition()
    return html`
      <div class="qs-bhs-tabs">
        ${position === 'start' ? this.toolbarView(position) : nothing}
        ${items.map((item) => html`
          <button
            type="button"
            class="qs-tab ${active && item.id === active.id ? 'is-active' : ''}"
            @click=${() => { this._activeTab = item.id; this.requestUpdate() }}
          >${item.title ?? item.id ?? item.type}</button>
        `)}
        ${position === 'end' ? this.toolbarView(position) : nothing}
        <button
          type="button"
          class="qs-tab-close"
          title="Close panel"
          @click=${() => this.dispatchEvent(new CustomEvent('qs-command', { bubbles: true, detail: { command: 'view:toggle-panel', args: {} } }))}
        >${icon('x', { size: 12 })}</button>
      </div>
      <div class="qs-bhs-body">${active ? this.itemView(active) : nothing}</div>
    `
  }

  render () {
    const container = this.container
    if (!container) return nothing
    const items = this.items()
    const toolbar = this.toolbar()

    if (container.layout === 'overlay') {
      if (!this.activeView) return nothing
      const active = items.find((item) => item.id === this.activeView)
      if (!active) return nothing
      return html`<div class="qs-overlay-content">${this.itemView(active)}</div>`
    }

    if (container.layout === 'tabs') return this.renderTabs()
    if (items.length === 0 && toolbar.length === 0) return nothing

    const layout = this.itemsLayout()
    const position = this.toolbarPosition()
    const before = position === 'start' || position === 'top'
    const outer = position === 'top' || position === 'bottom' ? 'column' : 'row'
    return html`
      <div class="qs-slot-stack ${outer}">
        ${before ? this.toolbarView(position) : nothing}
        ${this.itemsView(layout)}
        ${before ? nothing : this.toolbarView(position)}
      </div>
    `
  }
}
customElements.define('qs-container', QsContainer)

/** The workbench root: shell layout, data loading, commands and overlays. */
export class QsWorkbench extends LitElement {
  constructor () {
    super()
    this.store = new QsStore()
    this._onStore = () => this.requestUpdate()
    this._onCommand = (event) => this.runCommand(event.detail)
    this._onPopState = () => this.routeFromLocation()
    this._onKeyDown = (event) => this.handleShortcut(event)
    this._onBeforeUnload = (event) => {
      if (!this.store.state.dirty) return
      event.preventDefault()
      event.returnValue = ''
    }
    this._shortcuts = []
    this._activeCommand = null
    this._swipe = null
    this._onResize = () => this.requestUpdate()
    this._onPointerDown = (event) => this.startSwipe(event)
    this._onPointerUp = (event) => this.endSwipe(event)
    this._onPointerCancel = () => { this._swipe = null }
    this._onContextMenu = (event) => this.openContextMenu(event.detail)
    this._onMenuCommand = (event) => this.runMenuCommand(event.detail)
    this._onMenuClose = () => this.closeContextMenu()
    this._onFormSubmit = (event) => this.submitCommandForm(event.detail)
    this._onFormCancel = () => this.cancelCommandForm()
    this._menuAnchor = null
  }

  createRenderRoot () {
    return this
  }

  connectedCallback () {
    super.connectedCallback()
    document.documentElement.dataset.theme = this.store.state.theme
    this.store.addEventListener('change', this._onStore)
    this.addEventListener('qs-command', this._onCommand)
    this.addEventListener('qs-context-menu', this._onContextMenu)
    this.addEventListener('qs-menu-command', this._onMenuCommand)
    this.addEventListener('qs-menu-close', this._onMenuClose)
    this.addEventListener('qs-form-submit', this._onFormSubmit)
    this.addEventListener('qs-form-cancel', this._onFormCancel)
    window.addEventListener('popstate', this._onPopState)
    window.addEventListener('keydown', this._onKeyDown, true)
    window.addEventListener('beforeunload', this._onBeforeUnload)
    window.addEventListener('resize', this._onResize)
    window.addEventListener('pointerdown', this._onPointerDown, true)
    window.addEventListener('pointerup', this._onPointerUp, true)
    window.addEventListener('pointercancel', this._onPointerCancel, true)
    void this.bootstrap()
  }

  disconnectedCallback () {
    this.cancelActive()
    this.store.removeEventListener('change', this._onStore)
    this.removeEventListener('qs-command', this._onCommand)
    this.removeEventListener('qs-context-menu', this._onContextMenu)
    this.removeEventListener('qs-menu-command', this._onMenuCommand)
    this.removeEventListener('qs-menu-close', this._onMenuClose)
    this.removeEventListener('qs-form-submit', this._onFormSubmit)
    this.removeEventListener('qs-form-cancel', this._onFormCancel)
    window.removeEventListener('popstate', this._onPopState)
    window.removeEventListener('keydown', this._onKeyDown, true)
    window.removeEventListener('beforeunload', this._onBeforeUnload)
    window.removeEventListener('resize', this._onResize)
    window.removeEventListener('pointerdown', this._onPointerDown, true)
    window.removeEventListener('pointerup', this._onPointerUp, true)
    window.removeEventListener('pointercancel', this._onPointerCancel, true)
    super.disconnectedCallback()
  }

  async bootstrap () {
    try {
      const catalog = await api.listSpaces()
      const spaces = catalog.spaces
      this.store.update({ spaces, loading: true })
      const route = parseRoute(window.location.pathname)
      const requested = route?.space && spaces.some((entry) => entry.name === route.space) ? route.space : null
      const name = requested ?? catalog.default ?? spaces.find((entry) => entry.name === 'docs')?.name ?? spaces[0]?.name
      if (!name) {
        this.store.update({ loading: false })
        return
      }
      const result = await this.executeCommand('navigation/switch-space', { space: name, path: route?.path || undefined }, { push: false })
      if (result?.ok === false && route?.path) {
        const fallback = await this.executeCommand('navigation/switch-space', { space: name }, { push: false })
        if (fallback?.ok !== false) {
          this.showPageRecovery({ space: name, path: route.path, message: result.error })
        }
      }
    } catch (error) {
      this.fail(error)
    }
  }

  showPageRecovery ({ space, path, message }) {
    if (!path) return
    this.store.update({
      recovery: {
        kind: 'page-not-found',
        space: space ?? this.store.state.space ?? '',
        path,
        message: message ?? `page not found: ${space ?? this.store.state.space}/${path}`,
      },
      error: null,
    })
  }

  clearRecovery () {
    if (this.store.state.recovery) this.store.update({ recovery: null })
  }

  async recoveryAction (action) {
    const recovery = this.store.state.recovery
    if (!recovery) return
    if (action === 'space') {
      const result = await this.executeCommand('navigation/switch-space', { space: recovery.space }, { push: false })
      if (result?.ok !== false) this.clearRecovery()
      return
    }
    if (action === 'picker') {
      void this.executeCommand('picker/open')
      return
    }
    if (action === 'retry') {
      await this.executeCommand('navigation/open-page', { path: recovery.path }, { push: false })
      return
    }
    if (action === 'create') {
      await this.invokeCommand('file:new-file', {
        space: recovery.space,
        parent: parentDir(recovery.path),
        name: basename(recovery.path),
      }, { source: 'recovery' })
      return
    }
    if (action === 'dismiss') this.clearRecovery()
  }

  recoveryView () {
    const recovery = this.store.state.recovery
    if (!recovery) return nothing
    const parent = parentDir(recovery.path)
    return html`
      <section class="qs-recovery">
        <div class="qs-recovery-card">
          <div class="qs-recovery-icon">${icon('alert-triangle', { size: 24 })}</div>
          <p class="qs-recovery-kicker">Recovery</p>
          <h1>Page not found</h1>
          <p class="qs-recovery-path"><code>${recovery.space}/${recovery.path}</code></p>
          <p class="qs-recovery-message">${recovery.message}</p>
          <p class="qs-recovery-hint">The URL points to a page that no longer exists. Choose another page, return to the space, or create the missing file.</p>
          <div class="qs-recovery-actions">
            <button type="button" data-command="navigation/switch-space" @click=${() => this.recoveryAction('space')}>${icon('home', { size: 14 })} Go to space</button>
            <button type="button" data-command="picker/open" @click=${() => this.recoveryAction('picker')}>${icon('search', { size: 14 })} Choose page</button>
            <button type="button" data-command="navigation/open-page" @click=${() => this.recoveryAction('retry')}>${icon('refresh', { size: 14 })} Retry</button>
            <button type="button" class="is-primary" data-command="file:new-file" @click=${() => this.recoveryAction('create')}>${icon('file-plus', { size: 14 })} Create page</button>
            <button type="button" class="is-quiet" @click=${() => this.recoveryAction('dismiss')}>Dismiss</button>
          </div>
          ${parent ? html`<p class="qs-recovery-parent">Parent folder: <code>${parent || 'space root'}</code></p>` : nothing}
        </div>
      </section>
    `
  }

  fail (error) {
    const message = String(error?.message ?? error)
    this.store.update({ error: message, loading: false })
    this.store.log(message, 'error')
  }

  async routeFromLocation () {
    const route = parseRoute(window.location.pathname)
    if (!route) return
    if (route.space !== this.store.state.space) {
      const result = await this.executeCommand('navigation/switch-space', { space: route.space, path: route.path || undefined }, { push: false })
      if (result?.ok === false && route.path) {
        const fallback = await this.executeCommand('navigation/switch-space', { space: route.space }, { push: false })
        if (fallback?.ok !== false) this.showPageRecovery({ space: route.space, path: route.path, message: result.error })
      }
    } else if (route.path) {
      await this.executeCommand('navigation/open-page', { path: route.path }, { push: false })
    } else {
      await this.executeCommand('navigation/switch-space', { space: route.space }, { push: false })
    }
  }

  isEditableTarget (element) {
    return Boolean(element?.closest?.('input, textarea, select, [contenteditable="true"], .cm-content, .cm-editor'))
  }

  viewElement (id) {
    return this.querySelector(`[data-qs-scope="view"][data-qs-id="${String(id).replace(/"/g, '\\"')}"]`)
  }

  viewVisible (id) {
    const element = this.viewElement(id)
    if (!element) return false
    if (this.isMobileLayout()) {
      const drawer = element.closest('.qs-drawer')
      if (drawer && !drawer.classList.contains('is-open')) return false
    }
    return true
  }

  targetFromElement (element) {
    const row = element?.closest?.('[data-qs-kind]')
    if (!row) return null
    return {
      kind: row.getAttribute('data-qs-kind'),
      path: row.getAttribute('data-qs-path') ?? '',
      name: row.getAttribute('data-qs-name') ?? '',
    }
  }

  focusStack () {
    const menu = this.store.state.contextMenu
    const stack = []
    if (menu) stack.push({ kind: 'menu', id: 'context-menu', owner: menu.owner, target: menu.target })
    let element = document.activeElement
    while (element && element !== document.documentElement) {
      const kind = element.getAttribute?.('data-qs-scope')
      const id = element.getAttribute?.('data-qs-id')
      if (kind === 'view' || kind === 'container') stack.push({ kind, id, element })
      element = element.parentElement
    }
    if (menu && !stack.some((scope) => scope.kind === 'view' && scope.id === menu.owner)) {
      const owner = this.viewElement(menu.owner)
      if (owner) stack.push({ kind: 'view', id: menu.owner, element: owner })
    }
    stack.push({ kind: 'app', id: 'app' })
    const seen = new Set()
    return stack.filter((scope) => {
      const key = `${scope.kind}:${scope.id}`
      if (seen.has(key)) return false
      seen.add(key)
      return true
    })
  }

  scopeTarget (scope) {
    const state = this.store.state
    if (scope.kind === 'menu') return scope.target ?? null
    if (scope.kind === 'view') {
      if (state.contextMenu?.owner === scope.id) return state.contextMenu.target
      const active = document.activeElement
      const item = scope.element?.contains?.(active) ? this.targetFromElement(active) : null
      if (item) return item
      if (scope.id === 'explorer') return state.explorerSelection ?? { kind: 'root', path: '', name: '' }
    }
    if (scope.kind === 'container' && scope.id === 'ilhs') {
      return state.explorerSelection ?? { kind: 'root', path: '', name: '' }
    }
    return null
  }

  focusedViewId () {
    const stack = this.focusStack()
    return stack.find((scope) => scope.kind === 'view')?.id ?? (this.store.state.contextMenu?.owner ?? null)
  }

  contextValues (target = null, extra = {}) {
    const state = this.store.state
    const active = document.activeElement
    const explorer = this.viewElement('explorer')
    const ilhs = this.querySelector('.qs-ilhs')
    const values = {
      'view.explorer.visible': this.viewVisible('explorer'),
      'view.explorer.focused': Boolean(explorer?.contains?.(active)),
      focusedView: this.focusedViewId(),
      'container.ilhs.focused': Boolean(ilhs?.contains?.(active)),
      inputFocus: this.isEditableTarget(active),
      'editor.textFocus': Boolean(active?.closest?.('.cm-content')),
      'menu.open': Boolean(state.contextMenu),
      'menu.owner': state.contextMenu?.owner ?? '',
      space: state.space ?? '',
      currentPath: state.currentPath ?? '',
      selectionPath: state.explorerSelection?.path ?? '',
      'explorer.target.kind': target?.kind ?? '',
      'explorer.target.path': target?.path ?? '',
      'explorer.selection.kind': state.explorerSelection?.kind ?? '',
      'explorer.selection.path': state.explorerSelection?.path ?? '',
      'explorer.hover.kind': '',
      ...extra,
    }
    for (const id of Object.keys(state.workbench?.views ?? {})) {
      const element = this.viewElement(id)
      values[`view.${id}.visible`] = this.viewVisible(id)
      values[`view.${id}.focused`] = Boolean(element?.contains?.(active))
    }
    return values
  }

  viewBindings (view) {
    return view?.item?.keybindings ?? []
  }

  targetArgs (target) {
    const kind = target?.kind ?? 'root'
    const path = target?.path ?? ''
    return {
      space: this.store.state.space,
      path,
      kind,
      parent: kind === 'folder' ? path : '',
    }
  }

  effectiveShortcut (commandId, view, target) {
    const context = this.contextValues(target)
    for (const binding of this.viewBindings(view)) {
      if (binding.command !== commandId) continue
      if (!evaluateWhen(binding.when, context)) continue
      return binding.key
    }
    return (this.store.state.workbench?.commands ?? []).find((command) => command.id === commandId)?.key ?? null
  }

  contextBinding (event) {
    if (this.isEditableTarget(event.target) && !event.ctrlKey && !event.metaKey && !event.altKey) return null
    const menu = this.store.state.contextMenu
    if (menu) {
      const owner = this.viewElement(menu.owner)
      for (const binding of this.viewBindings(owner)) {
        if (!matchShortcut(event, binding.key)) continue
        const target = menu.target
        if (!evaluateWhen(binding.when, this.contextValues(target))) continue
        return { binding, target, args: this.targetArgs(target), source: menu.owner }
      }
    }
    for (const scope of this.focusStack()) {
      if (!['view', 'container'].includes(scope.kind)) continue
      const view = scope.kind === 'view' ? scope.element : null
      const target = this.scopeTarget(scope)
      if (!target) continue
      for (const binding of this.viewBindings(view)) {
        if (!matchShortcut(event, binding.key)) continue
        if (!evaluateWhen(binding.when, this.contextValues(target))) continue
        return { binding, target, args: this.targetArgs(target), source: 'explorer' }
      }
    }
    return null
  }

  buildMenuItems (view, target) {
    const context = this.contextValues(target)
    const commands = this.store.state.workbench?.commands ?? []
    const items = []
    for (const menu of view?.item?.menus ?? []) {
      if (!evaluateWhen(menu.when, context)) continue
      for (const entry of menu.items ?? []) {
        if (entry.separator) {
          if (items.length > 0 && !items[items.length - 1].separator) items.push({ separator: true })
          continue
        }
        if (!evaluateWhen(entry.when, context)) continue
        const command = commands.find((candidate) => candidate.id === entry.command)
        if (!command) continue
        items.push({
          command: command.id,
          title: entry.title ?? command.title ?? command.id,
          key: this.effectiveShortcut(command.id, view, target),
          icon: entry.icon ?? command.icon ?? 'circle',
          danger: Boolean(entry.danger),
          disabled: Boolean(entry.disabled),
          args: this.targetArgs(target),
        })
      }
    }
    while (items.length > 0 && items[items.length - 1].separator) items.pop()
    items.push({ separator: true })
    items.push({ command: 'developer:open-browser-devtools', title: 'Inspect', key: 'Q', icon: 'external-link', args: {} })
    items.push({ command: 'developer:toggle-devtools', title: 'Inspect Quicksilver', key: 'Shift-Q', icon: 'scan-search', args: {} })
    return items
  }

  openContextMenu (detail) {
    const view = detail?.view ? this.viewElement(detail.view) : this.viewElement('explorer')
    if (!view) return
    const target = detail?.target
    if (!target) return
    const items = this.buildMenuItems(view, target)
    if (items.length === 0) return
    this._menuAnchor = detail.anchor ?? document.activeElement
    this._inspectAnchor = detail.anchor ?? document.activeElement
    this.store.update({
      explorerSelection: target,
      contextMenu: {
        owner: view.getAttribute('data-qs-id') ?? 'explorer',
        view: view.getAttribute('data-qs-id') ?? 'explorer',
        target,
        items,
        x: Math.max(4, Math.min(detail.x ?? 8, window.innerWidth - 220)),
        y: Math.max(4, Math.min(detail.y ?? 8, window.innerHeight - Math.min(360, items.length * 34 + 16))),
      },
    })
  }

  closeContextMenu (restoreFocus = true) {
    if (!this.store.state.contextMenu) return
    const anchor = this._menuAnchor
    this._menuAnchor = null
    this.store.update({ contextMenu: null })
    if (restoreFocus && anchor?.isConnected) requestAnimationFrame(() => anchor.focus?.())
  }

  runMenuCommand (detail) {
    if (!detail?.command) return
    const source = this.store.state.contextMenu?.owner ?? 'ui'
    this.closeContextMenu(false)
    void this.invokeCommand(detail.command, detail.args ?? {}, { source })
  }

  clearExplorerMenu () {
    if (this.store.state.contextMenu) this.closeContextMenu()
  }

  domPath (element) {
    if (!element) return ''
    const parts = []
    let node = element
    while (node && node.nodeType === 1 && parts.length < 8) {
      let part = node.tagName.toLowerCase()
      if (node.id) part += `#${node.id}`
      else if (node.classList?.length) part += `.${[...node.classList].slice(0, 3).join('.')}`
      parts.unshift(part)
      node = node.parentElement
    }
    return parts.join(' > ')
  }

  toggleDeveloperTools () {
    if (this.store.state.devtools) {
      this.store.update({ devtools: null })
      return
    }
    const element = this._inspectAnchor ?? document.activeElement
    this._inspectAnchor = null
    if (!element || element === document.body) return
    const rect = element.getBoundingClientRect?.()
    this.store.update({
      devtools: {
        tag: element.tagName?.toLowerCase?.() ?? '',
        classes: [...(element.classList ?? [])].join(' '),
        path: this.domPath(element),
        target: this.store.state.explorerSelection,
        rect: rect ? { x: Math.round(rect.x), y: Math.round(rect.y), width: Math.round(rect.width), height: Math.round(rect.height) } : null,
        html: String(element.outerHTML ?? '').slice(0, 12000),
      },
    })
  }

  openBrowserDevTools () {
    try {
      const electron = globalThis.require?.('electron')
      const windowRef = electron?.remote?.getCurrentWindow?.() ?? electron?.remote?.BrowserWindow?.getFocusedWindow?.()
      const contents = windowRef?.webContents
      if (contents?.openDevTools) {
        contents.openDevTools({ mode: 'detach' })
        this.store.log('opened browser DevTools', 'info')
        return
      }
    } catch (error) {
      this.store.log(`browser DevTools attempt failed: ${error?.message ?? error}`, 'error')
    }
    const message = 'Browser DevTools cannot be opened from a web page; use F12 or Cmd+Opt+I.'
    this.store.log(message, 'error')
    this.fail(new Error(message))
  }

  commandMetadata (id) {
    return (this.store.state.workbench?.commands ?? []).find((command) => command.id === id) ?? null
  }

  currentTarget () {
    return this.store.state.explorerSelection ?? (this.store.state.currentPath
      ? { kind: 'page', path: this.store.state.currentPath, name: this.store.state.currentPath.split('/').pop() }
      : { kind: 'root', path: '', name: '' })
  }

  initialFieldValue (field, args, state) {
    if (field.initial === 'current-name') {
      const path = args.path || state.currentPath || ''
      return path.split('/').pop() ?? ''
    }
    if (args[field.name] !== undefined) return args[field.name]
    if (field.value !== undefined) return field.value
    if (field.type === 'boolean') return false
    if (field.type === 'folder') return field.allowEmpty && field.value === '' ? '' : ''
    return ''
  }

  openCommandForm ({ command, fields, args, missing, source }) {
    const state = this.store.state
    const target = this.currentTarget()
    const visible = formFields(fields, this.contextValues(target))
    const values = { ...args }
    for (const field of visible) {
      if (values[field.name] === undefined || values[field.name] === '') {
        values[field.name] = this.initialFieldValue(field, args, state)
      }
      if (field.type === 'boolean' && values[field.name] === undefined) values[field.name] = false
    }
    this.store.update({
      commandForm: {
        commandId: command.id,
        title: command.form?.title ?? command.title ?? command.id,
        submit: command.form?.submit ?? 'Run',
        fields: visible,
        values,
        baseArgs: args,
        source,
      },
    })
  }

  submitCommandForm (detail) {
    const form = this.store.state.commandForm
    if (!form) return
    this.store.update({ commandForm: null })
    const args = { ...form.baseArgs, ...(detail?.args ?? {}) }
    void this.invokeCommand(form.commandId, args, { source: form.source })
  }

  cancelCommandForm () {
    if (this.store.state.commandForm) this.store.update({ commandForm: null })
  }

  invokeCommand (id, supplied = {}, options = {}) {
    const command = this.commandMetadata(id)
    if (!command) return this.executeCommand(id, supplied, options)
    const state = this.store.state
    const target = options.target ?? this.currentTarget()
    if (command.when && !evaluateWhen(command.when, this.contextValues(target))) {
      this.store.log(`command unavailable: ${id}`, 'info')
      return Promise.resolve({ ok: false, id, unavailable: true })
    }
    if (!command.form) return this.executeCommand(id, supplied, options)
    const fields = resolveFields(command, state, supplied)
    const missing = missingFields(fields)
    const args = {}
    for (const field of fields) {
      if (field.value !== undefined) args[field.name] = field.value
    }
    if (missing.length === 0) return this.executeCommand(id, args, options)

    if (options.source === 'explorer') {
      const explorer = this.viewElement('explorer')
      if (command.id === 'file:move' && missing.some((field) => field.name === 'targetDir') && explorer?.beginMove) {
        explorer.beginMove({ path: args.path })
        return Promise.resolve({ ok: true, id, pending: true })
      }
      if (['file:new-file', 'file:new-folder', 'file:rename'].includes(command.id) && explorer?.beginArgForm) {
        if (explorer.beginArgForm({ commandId: command.id, command, fields, args, missing, source: 'explorer' })) {
          return Promise.resolve({ ok: true, id, pending: true })
        }
      }
    }
    this.openCommandForm({ command, fields, args, missing, source: options.source ?? 'ui' })
    return Promise.resolve({ ok: true, id, pending: true })
  }

  buildShortcuts () {
    this._shortcuts = (this.store.state.workbench?.commands ?? [])
      .filter((command) => command.key && command.key !== 'Escape')
  }

  scopeAllows (scope, event) {
    const inEditor = Boolean(event.target?.closest?.('qs-texteditor'))
    if (scope === 'editor') return inEditor
    if (scope === 'navigation') return !inEditor
    return true
  }

  mobileConfig () {
    return this.store.state.workbench?.devices?.mobile ?? DEFAULT_MOBILE
  }

  isMobileLayout () {
    const config = this.mobileConfig()
    const breakpoint = Number(config.breakpoint ?? 768)
    const byViewport = typeof matchMedia === 'function' &&
      matchMedia(`(max-width: ${breakpoint}px)`).matches
    return Boolean(this.store.state.environment.mobile || byViewport)
  }

  setDrawer (open) {
    const next = Boolean(open)
    const patch = { drawerOpen: next }
    if (next) patch.rightDrawerOpen = false
    this.store.update(patch)
  }

  setRightDrawer (open) {
    const next = Boolean(open)
    const patch = { rightDrawerOpen: next }
    if (next) patch.drawerOpen = false
    this.store.update(patch)
  }

  closeDrawers () {
    this.store.update({ drawerOpen: false, rightDrawerOpen: false })
  }

  startSwipe (event) {
    if (!this.isMobileLayout() || this.store.state.overlay) return
    if (event.button !== undefined && event.button !== 0) return
    const edge = Number((this.mobileConfig().drawer ?? {})['edge-width'] ?? 28)
    const width = window.innerWidth || 0
    const open = this.store.state.drawerOpen || this.store.state.rightDrawerOpen
    const nearLeft = event.clientX <= edge
    const nearRight = event.clientX >= width - edge
    if (!open && !nearLeft && !nearRight) return
    this._swipe = { x: event.clientX, y: event.clientY }
  }

  endSwipe (event) {
    const swipe = this._swipe
    this._swipe = null
    if (!swipe || !this.isMobileLayout()) return
    const dx = event.clientX - swipe.x
    const dy = event.clientY - swipe.y
    if (Math.abs(dx) < 48 || Math.abs(dx) <= Math.abs(dy)) return
    const edge = Number((this.mobileConfig().drawer ?? {})['edge-width'] ?? 28)
    const width = window.innerWidth || 0
    const leftOpen = this.store.state.drawerOpen
    const rightOpen = this.store.state.rightDrawerOpen
    if (leftOpen && dx <= -48) this.setDrawer(false)
    else if (rightOpen && dx >= 48) this.setRightDrawer(false)
    else if (!leftOpen && !rightOpen) {
      if (dx >= 48 && swipe.x <= edge) this.setDrawer(true)
      else if (dx <= -48 && swipe.x >= width - edge) this.setRightDrawer(true)
    }
  }

  setOverlay (view) {
    const wasOpen = Boolean(this.store.state.overlay)
    const willOpen = Boolean(view)
    if (willOpen && !wasOpen) {
      this._previousFocus = document.activeElement
      document.body.style.overflow = 'hidden'
      this.closeDrawers()
    } else if (!willOpen && wasOpen) {
      document.body.style.overflow = ''
      this._previousFocus?.focus?.()
      this._previousFocus = null
    }
    this.store.update({ overlay: view ?? null })
  }

  closeOverlay () {
    if (this.store.state.overlay) this.setOverlay(null)
  }

  handleShortcut (event) {
    if (this.store.state.commandForm && event.key === 'Escape') {
      event.preventDefault()
      event.stopPropagation()
      this.cancelCommandForm()
      return
    }
    const menu = this.store.state.contextMenu
    if (menu && ['ArrowDown', 'ArrowUp', 'Home', 'End', 'Enter', ' ', 'Tab'].includes(event.key)) {
      return
    }
    if (event.key === 'Escape') {
      if (this.store.state.overlay) {
        event.preventDefault()
        event.stopPropagation()
        void this.executeCommand('overlay/close')
        return
      }
      if (menu) {
        event.preventDefault()
        event.stopPropagation()
        this.closeContextMenu()
        return
      }
      if (this._activeCommand) {
        event.preventDefault()
        event.stopPropagation()
        this.cancelActive()
        return
      }
    }
    if (menu && event.key.toLowerCase() === 'q' &&
        !event.ctrlKey && !event.metaKey && !event.altKey) {
      event.preventDefault()
      event.stopPropagation()
      void this.executeCommand(event.shiftKey ? 'developer:toggle-devtools' : 'developer:open-browser-devtools')
      return
    }
    if (this.isEditableTarget(event.target) &&
        !event.ctrlKey && !event.metaKey && !event.altKey) {
      return
    }
    const binding = this.contextBinding(event)
    if (binding) {
      event.preventDefault()
      event.stopPropagation()
      if (this.store.state.contextMenu) this.closeContextMenu(false)
      void this.invokeCommand(binding.binding.command, binding.args, { source: binding.source, target: binding.target })
      return
    }
    for (const command of this._shortcuts) {
      if (!matchShortcut(event, command.key)) continue
      if (!this.scopeAllows(command.scope, event)) continue
      event.preventDefault()
      event.stopPropagation()
      void this.invokeCommand(command.id, {}, { source: 'app' })
      return
    }
  }

  runCommand (detail) {
    const id = detail?.command
    if (!id) return
    void this.invokeCommand(id, detail.args ?? {}, { source: detail.source ?? (this.store.state.overlay ? 'palette' : 'ui') })
  }

  cancelActive () {
    const active = this._activeCommand
    if (!active) return
    this._activeCommand = null
    active.controller.abort()
    void api.cancelCommand(active.requestId).catch(() => {})
    this.store.update({ loading: false })
    this.store.log(`cancelled ${active.id}`)
  }

  shouldGuardNavigation (id, args) {
    const state = this.store.state
    if (!state.dirty) return false
    if (id === 'navigation/open-page' && args.path === state.currentPath) return false
    if (id !== 'navigation/open-page' && id !== 'navigation/switch-space') return false
    if (typeof globalThis.confirm !== 'function') return true
    return !globalThis.confirm('저장하지 않은 변경이 있습니다. 이동할까요?')
  }

  async executeCommand (id, args = {}, options = {}) {
    const stateBefore = this.store.state
    const metadata = (stateBefore.workbench?.commands ?? []).find((command) => command.id === id)
    if (metadata?.confirm && !args.__confirmed) {
      const message = typeof metadata.confirm === 'string' ? metadata.confirm : (metadata.confirm.message ?? 'Are you sure?')
      if (typeof globalThis.confirm === 'function' && !globalThis.confirm(message)) {
        this.store.log(`cancelled ${id}`, 'info')
        return { ok: false, id, cancelled: true, reason: 'confirm' }
      }
      args = { ...args, __confirmed: true }
    }
    if (this.store.state.contextMenu) this.closeContextMenu()
    if (this.shouldGuardNavigation(id, args)) {
      this.store.log('navigation cancelled: unsaved changes')
      return { ok: false, id, cancelled: true, reason: 'dirty' }
    }
    this.cancelActive()
    const state = this.store.state
    const context = {}
    for (const key of metadata?.context ?? []) {
      if (key === 'space') context.space = state.space
      else if (key === 'path') context.path = state.currentPath
      else if (key === 'text') context.text = state.text
      else if (key === 'client') context.client = state.clientId
      else if (key === 'zone') context.zone = Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC'
    }
    context.dirty = state.dirty
    context.push = options.push !== false
    const requestId = globalThis.crypto?.randomUUID?.() ?? `cmd-${Date.now()}-${Math.random().toString(36).slice(2)}`
    const controller = new AbortController()
    this._activeCommand = { requestId, controller, id }
    try {
      const result = await api.executeCommand(id, args, context, { requestId, signal: controller.signal })
      if (controller.signal.aborted) return { ok: false, id, cancelled: true }
      if (result?.cancelled) {
        this.store.log(`cancelled ${id}`)
        return result
      }
      if (result?.ok === false) {
        const message = result.error ?? `command failed: ${id}`
        this.fail(new Error(message))
        if (id === 'navigation/open-page' && args?.path) {
          this.showPageRecovery({ space: state.space, path: args.path, message })
        }
        return result
      }
      if (id === 'navigation/open-page' || id === 'navigation/switch-space') this.clearRecovery()
      this.applyEffects(result?.effects ?? [])
      return result
    } catch (error) {
      if (error?.name === 'AbortError') return { ok: false, id, cancelled: true }
      this.fail(error)
      return { ok: false, id, error: String(error?.message ?? error) }
    } finally {
      if (this._activeCommand?.requestId === requestId) this._activeCommand = null
    }
  }

  applyEffects (effects) {
    for (const effect of effects) {
      switch (effect.effect) {
        case 'store/patch': {
          const patch = effect.value ?? {}
          this.store.update(patch)
          const selection = this.store.state.explorerSelection
          if (selection?.path && Array.isArray(patch.pages) && Array.isArray(patch.folders)) {
            const known = new Set([...patch.pages, ...patch.folders])
            if (!known.has(selection.path)) this.store.update({ explorerSelection: null })
          }
          if (Object.prototype.hasOwnProperty.call(patch, 'space') ||
              Object.prototype.hasOwnProperty.call(patch, 'currentPath')) {
            this.closeDrawers()
          }
          if (patch.workbench) this.buildShortcuts()
          if (patch.currentPath) this.clearRecovery()
          break
        }
        case 'overlay/open':
          this.setOverlay(effect.view ?? null)
          break
        case 'overlay/close':
          this.closeOverlay()
          break
        case 'developer/toggle-devtools':
          this.toggleDeveloperTools()
          break
        case 'developer/open-browser-devtools':
          this.openBrowserDevTools()
          break
        case 'history/push':
          if (effect.url && effect.url !== window.location.pathname) window.history.pushState({}, '', effect.url)
          break
        case 'history/replace':
          if (effect.url && effect.url !== window.location.pathname) window.history.replaceState({}, '', effect.url)
          break
        case 'view/toggle': {
          const target = effect.target
          if (this.isMobileLayout()) {
            if (target === 'left') this.setDrawer(!this.store.state.drawerOpen)
            else if (target === 'right') this.setRightDrawer(!this.store.state.rightDrawerOpen)
            else if (target === 'panel') this.store.update({ panelOpen: !this.store.state.panelOpen })
          } else if (target === 'left') {
            this.store.update({ leftSidebarOpen: !this.store.state.leftSidebarOpen })
          } else if (target === 'right') {
            this.store.update({ rightSidebarOpen: !this.store.state.rightSidebarOpen })
          } else if (target === 'panel') {
            this.store.update({ panelOpen: !this.store.state.panelOpen })
          }
          break
        }
        case 'theme/toggle': {
          const theme = this.store.state.theme === 'dark' ? 'light' : 'dark'
          document.documentElement.dataset.theme = theme
          localStorage.setItem('qs-theme', theme)
          this.store.update({ theme })
          break
        }
        case 'save/applied':
          if (this.store.state.space === effect.space && this.store.state.currentPath === effect.path) {
            this.store.update({
              savedText: effect.text ?? '',
              dirty: this.store.state.text !== (effect.text ?? ''),
              savedAt: effect.savedAt ?? null,
            })
          }
          break
        case 'notify':
          this.store.log(effect.message ?? '', effect.level ?? 'info')
          break
        default:
          this.store.log(`unknown effect ${effect.effect}`, 'error')
      }
    }
  }

  layoutContainer (kind) {
    return containerByRegion(this.store.state.workbench?.containers, kind)
  }

  layoutSpec (kind) {
    return this.layoutContainer(kind)?.size ?? {}
  }

  numberProperty (spec, key, fallback) {
    const value = Number(spec?.[key])
    return Number.isFinite(value) ? value : fallback
  }

  layoutSize (kind) {
    const spec = this.layoutSpec(kind)
    const overrides = this.store.state.layoutOverrides ?? {}
    if (kind === 'ilhs') return overrides.ilhsWidth ?? this.numberProperty(spec, 'width', 280)
    return overrides.bhsHeight ?? this.numberProperty(spec, 'height', 240)
  }

  layoutBounds (kind) {
    const spec = this.layoutSpec(kind)
    const min = kind === 'ilhs'
      ? this.numberProperty(spec, 'min-width', 200)
      : this.numberProperty(spec, 'min-height', 120)
    const max = kind === 'ilhs'
      ? this.numberProperty(spec, 'max-width', 420)
      : this.numberProperty(spec, 'max-height', 480)
    return { min, max }
  }

  clampSize (kind, value) {
    const { min, max } = this.layoutBounds(kind)
    return Math.min(max, Math.max(min, Math.round(value)))
  }

  setLayoutSize (kind, size) {
    const overrides = { ...(this.store.state.layoutOverrides ?? {}) }
    if (kind === 'ilhs') overrides.ilhsWidth = size
    else overrides.bhsHeight = size
    this.store.update({ layoutOverrides: overrides })
  }

  persistLayout () {
    try {
      localStorage.setItem('qs-layout', JSON.stringify(this.store.state.layoutOverrides ?? {}))
    } catch {
      /* storage unavailable */
    }
  }

  resetLayoutSize (kind) {
    const overrides = { ...(this.store.state.layoutOverrides ?? {}) }
    if (kind === 'ilhs') delete overrides.ilhsWidth
    else delete overrides.bhsHeight
    this.store.update({ layoutOverrides: overrides })
    this.persistLayout()
  }

  startResize (kind, event) {
    if (event.button !== undefined && event.button !== 0) return
    event.preventDefault()
    const start = kind === 'ilhs' ? event.clientX : event.clientY
    const initial = this.layoutSize(kind)
    const onMove = (moveEvent) => {
      const raw = (kind === 'ilhs' ? moveEvent.clientX : moveEvent.clientY) - start
      // bhs is bottom-anchored: moving the separator up grows the panel.
      const delta = kind === 'ilhs' ? raw : -raw
      this.setLayoutSize(kind, this.clampSize(kind, initial + delta))
    }
    const onUp = () => {
      window.removeEventListener('pointermove', onMove)
      window.removeEventListener('pointerup', onUp)
      document.body.style.userSelect = ''
      this.persistLayout()
    }
    window.addEventListener('pointermove', onMove)
    window.addEventListener('pointerup', onUp)
    document.body.style.userSelect = 'none'
  }

  onResizeKey (kind, event) {
    const step = event.shiftKey ? 32 : 8
    let delta = 0
    if (kind === 'ilhs') {
      if (event.key === 'ArrowLeft') delta = -step
      else if (event.key === 'ArrowRight') delta = step
    } else {
      if (event.key === 'ArrowUp') delta = step
      else if (event.key === 'ArrowDown') delta = -step
    }
    if (delta === 0) return
    event.preventDefault()
    this.setLayoutSize(kind, this.clampSize(kind, this.layoutSize(kind) + delta))
    this.persistLayout()
  }

  resizer (kind, orientation) {
    const vertical = orientation === 'v'
    return html`
      <div
        class="qs-resizer qs-resizer-${orientation}"
        role="separator"
        aria-orientation=${vertical ? 'vertical' : 'horizontal'}
        aria-label=${vertical ? 'Resize sidebar' : 'Resize dock'}
        aria-valuemin=${this.layoutBounds(kind).min}
        aria-valuemax=${this.layoutBounds(kind).max}
        aria-valuenow=${this.layoutSize(kind)}
        tabindex="0"
        title=${vertical ? '드래그로 너비 조절 · 더블클릭 초기화' : '드래그로 높이 조절 · 더블클릭 초기화'}
        @pointerdown=${(event) => this.startResize(kind, event)}
        @keydown=${(event) => this.onResizeKey(kind, event)}
        @dblclick=${() => this.resetLayoutSize(kind)}
      ></div>
    `
  }

  render () {
    const state = this.store.state
    const workbench = state.workbench
    const containers = workbench?.containers ?? {}
    const titlebar = containerByRegion(containers, 'titlebar')
    const lhs = containerByRegion(containers, 'lhs')
    const ilhs = containerByRegion(containers, 'ilhs')
    const rhs = containerByRegion(containers, 'rhs')
    const main = containerByRegion(containers, 'main')
    const bhs = containerByRegion(containers, 'bhs')
    const statusbar = containerByRegion(containers, 'statusbar')
    const overlay = containerByRegion(containers, 'overlay')
    const mobile = this.isMobileLayout()
    const device = this.mobileConfig()
    const drawer = device.drawer ?? {}
    const hidden = mobile ? new Set(device['hide-containers'] ?? []) : new Set()
    const drawerContainers = drawer.containers ?? ['lhs', 'ilhs']
    const rightDrawerContainers = drawer['right-containers'] ?? ['rhs']
    const drawerWidth = drawer.width ?? '100%'
    const edgeWidth = Number(drawer['edge-width'] ?? 28)
    const anyDrawer = state.drawerOpen || state.rightDrawerOpen
    const menuButton = mobile && drawer.toggle !== false

    const containerEl = (container) => container
      ? html`<qs-container .container=${container} .store=${this.store}></qs-container>`
      : nothing

    const drawerEl = mobile
      ? html`
          ${!anyDrawer
            ? html`
                <div class="qs-mobile-edge left" style=${`width:${edgeWidth}px`} aria-hidden="true"></div>
                <div class="qs-mobile-edge right" style=${`width:${edgeWidth}px`} aria-hidden="true"></div>`
            : nothing}
          <div
            id="qs-drawer"
            class="qs-drawer ${state.drawerOpen ? 'is-open' : ''}"
            style=${`--qs-drawer-w:${drawerWidth}`}
            role="navigation"
            aria-label="Sidebar"
            ?inert=${!state.drawerOpen}
          >
            ${drawerContainers.includes('lhs') ? html`<aside class="qs-lhs">${containerEl(lhs)}</aside>` : nothing}
            ${drawerContainers.includes('ilhs') ? html`<aside class="qs-ilhs" data-qs-scope="container" data-qs-id="ilhs">${containerEl(ilhs)}</aside>` : nothing}
          </div>
          ${rightDrawerContainers.length > 0
            ? html`
                <div
                  id="qs-right-drawer"
                  class="qs-drawer qs-drawer-right ${state.rightDrawerOpen ? 'is-open' : ''}"
                  style=${`--qs-drawer-w:${drawerWidth}`}
                  role="navigation"
                  aria-label="Inspector"
                  ?inert=${!state.rightDrawerOpen}
                >
                  <button class="qs-drawer-close" type="button" aria-label="Close inspector" @click=${() => this.setRightDrawer(false)}>${icon('x', { size: 14 })}</button>
                  ${rightDrawerContainers.includes('rhs') ? html`<aside class="qs-rhs">${containerEl(rhs)}</aside>` : nothing}
                </div>`
            : nothing}
          ${anyDrawer ? html`<div class="qs-drawer-backdrop" @click=${() => this.closeDrawers()}></div>` : nothing}
        `
      : state.leftSidebarOpen
        ? html`
            <div class="qs-drawer">
              <aside class="qs-lhs">${containerEl(lhs)}</aside>
              <aside class="qs-ilhs" data-qs-scope="container" data-qs-id="ilhs">${containerEl(ilhs)}</aside>
            </div>
            ${ilhs?.rules?.resizable !== false && ilhs ? this.resizer('ilhs', 'v') : nothing}
          `
        : nothing

    return html`
      <div class="qs-shell ${mobile ? 'qs-mobile' : ''}" style=${layoutStyle(containers, state.layoutOverrides)}>
        <header class="qs-titlebar">
          ${menuButton
            ? html`<button
                type="button"
                class="qs-mobile-menu"
                aria-label=${state.drawerOpen ? 'Close sidebar' : 'Open sidebar'}
                aria-controls="qs-drawer"
                aria-expanded=${state.drawerOpen ? 'true' : 'false'}
                @click=${() => this.setDrawer(!state.drawerOpen)}
              >${icon('menu', { size: 18 })}</button>`
            : nothing}
          ${containerEl(titlebar)}
        </header>
        <div class="qs-body">
          ${drawerEl}
          <main class="qs-main">${state.recovery ? this.recoveryView() : containerEl(main)}</main>
          ${!mobile && state.rightSidebarOpen && rhs && !hidden.has('rhs')
            ? html`<aside class="qs-rhs">${containerEl(rhs)}</aside>`
            : nothing}
        </div>
        ${bhs && !hidden.has('bhs') && state.panelOpen
          ? html`
              ${bhs.rules?.resizable !== false && !mobile ? this.resizer('bhs', 'h') : nothing}
              <footer class="qs-bhs">${containerEl(bhs)}</footer>`
          : nothing}
        <footer class="qs-statusbar">${containerEl(statusbar)}</footer>
        ${state.overlay && overlay
          ? html`
              <div class="qs-overlay-backdrop" @click=${() => void this.executeCommand('overlay/close')}>
                <div class="qs-overlay-panel" role="dialog" aria-modal="true" aria-label="Workbench overlay" style=${overlayStyle(overlay)} @click=${(event) => event.stopPropagation()}>
                  <qs-container .container=${overlay} .store=${this.store} .activeView=${state.overlay}></qs-container>
                </div>
              </div>`
          : nothing}
        ${state.commandForm
          ? html`<qs-command-form .state=${state.commandForm} .store=${this.store}></qs-command-form>`
          : nothing}
        ${state.devtools
          ? html`<aside class="qs-devtools" role="dialog" aria-label="Developer tools">
              <header class="qs-devtools-head">
                <span class="qs-devtools-title">Quicksilver inspector</span>
                <button type="button" class="qs-devtools-close" aria-label="Close developer tools" @click=${() => this.store.update({ devtools: null })}>${icon('x', { size: 14 })}</button>
              </header>
              <dl class="qs-devtools-meta">
                <dt>tag</dt><dd>${state.devtools.tag}${state.devtools.classes ? `.${state.devtools.classes.split(' ').join('.')}` : ''}</dd>
                <dt>selector</dt><dd>${state.devtools.path}</dd>
                <dt>rect</dt><dd>${state.devtools.rect ? `${state.devtools.rect.width}×${state.devtools.rect.height} at ${state.devtools.rect.x},${state.devtools.rect.y}` : '—'}</dd>
                <dt>target</dt><dd>${state.devtools.target ? `${state.devtools.target.kind} ${state.devtools.target.path}` : '—'}</dd>
              </dl>
              <pre class="qs-devtools-html">${state.devtools.html}</pre>
            </aside>`
          : nothing}
        ${state.contextMenu
          ? html`<qs-context-menu .state=${state.contextMenu} .store=${this.store}></qs-context-menu>`
          : nothing}
        ${state.error ? html`<div class="qs-error"><span>${state.error}</span><button type="button" @click=${() => this.store.update({ error: null })}>dismiss</button></div>` : nothing}
        ${state.loading ? html`<div class="qs-loading"></div>` : nothing}
      </div>
    `
  }

}
customElements.define('qs-workbench', QsWorkbench)
