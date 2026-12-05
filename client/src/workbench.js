import { LitElement, html, nothing } from 'lit'
import { html as staticHtml, unsafeStatic } from 'lit/static-html.js'
import { QsStore } from './store.js'
import * as api from './api.js'
import { pageUrl, parseRoute } from './util.js'
import { tagFor } from './registry.js'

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

function matchShortcut (event, shortcut) {
  const parts = shortcut.split('-').map((part) => part.toLowerCase())
  const key = parts.pop()
  const mod = parts.includes('mod')
  const shift = parts.includes('shift')
  const alt = parts.includes('alt')
  const hasMod = event.metaKey || event.ctrlKey
  return event.key.toLowerCase() === key && hasMod === mod && event.shiftKey === shift && event.altKey === alt
}

/** A view container: renders its layout mode and the views placed in it. */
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

    if (container.layout === 'tabs') {
      if (items.length === 0 && toolbar.length === 0) return nothing
      const active = items.find((item) => item.id === this._activeTab) ?? items[0]
      return html`
        <div class="qs-bhs-tabs">
          ${items.map((item) => html`
            <button
              type="button"
              class="qs-tab ${active && item.id === active.id ? 'is-active' : ''}"
              @click=${() => { this._activeTab = item.id; this.requestUpdate() }}
            >${item.title ?? item.id ?? item.type}</button>
          `)}
          <button
            type="button"
            class="qs-tab-close"
            title="Close dock"
            @click=${() => this.dispatchEvent(new CustomEvent('qs-command', { bubbles: true, detail: { command: 'dock/toggle', args: {} } }))}
          >×</button>
        </div>
        <div class="qs-bhs-body">${active ? this.itemView(active) : nothing}</div>
      `
    }

    if (items.length === 0 && toolbar.length === 0) return nothing
    const wrapper = container.layout === 'row'
      ? 'qs-row'
      : container.layout === 'fill'
        ? 'qs-fill'
        : 'qs-col'
    return html`<div class=${wrapper}>${items.map((item) => this.itemView(item))}${toolbar.map((item) => this.itemView(item))}</div>`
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
    this._shortcuts = []
  }

  createRenderRoot () {
    return this
  }

  connectedCallback () {
    super.connectedCallback()
    document.documentElement.dataset.theme = this.store.state.theme
    this.store.addEventListener('change', this._onStore)
    this.addEventListener('qs-command', this._onCommand)
    window.addEventListener('popstate', this._onPopState)
    window.addEventListener('keydown', this._onKeyDown)
    void this.bootstrap()
  }

  disconnectedCallback () {
    this.store.removeEventListener('change', this._onStore)
    this.removeEventListener('qs-command', this._onCommand)
    window.removeEventListener('popstate', this._onPopState)
    window.removeEventListener('keydown', this._onKeyDown)
    super.disconnectedCallback()
  }

  async bootstrap () {
    try {
      const spaces = await api.listSpaces()
      this.store.update({ spaces })
      const route = parseRoute(window.location.pathname)
      const requested = route?.space && spaces.some((entry) => entry.name === route.space) ? route.space : null
      const name = requested ?? spaces.find((entry) => entry.name === 'docs')?.name ?? spaces[0]?.name
      if (!name) return
      await this.loadSpace(name, route?.path, { push: false })
    } catch (error) {
      this.fail(error)
    }
  }

  async loadSpace (name, path, options = {}) {
    if (!name) return
    this.store.update({ loading: true, error: null, space: name, overlay: null })
    try {
      const [workbench, tree, overview] = await Promise.all([
        api.getWorkbench(name),
        api.getTree(name),
        api.getOverview(name),
      ])
      const pages = tree.pages ?? []
      this.store.update({ workbench, pages, folders: tree.folders ?? [], overview })
      this.buildShortcuts()
      const target = path || (pages.includes('index.md') ? 'index.md' : pages[0])
      if (target) await this.loadPage(target, { push: options.push ?? false })
      else this.store.update({ currentPath: null, text: '', savedText: '', dirty: false })
    } catch (error) {
      this.fail(error)
    } finally {
      this.store.update({ loading: false })
    }
  }

  async loadPage (path, options = {}) {
    const space = this.store.state.space
    if (!space || !path) return
    try {
      const page = await api.getPage(space, path)
      this.store.update({
        currentPath: path,
        pageMeta: { path, frontmatter: page.frontmatter ?? {} },
        text: page.body ?? '',
        savedText: page.body ?? '',
        dirty: false,
        savedAt: null,
      })
      if (options.push !== false) window.history.pushState({}, '', pageUrl(space, path))
      this.store.log(`opened ${space}/${path}`)
    } catch (error) {
      this.fail(error)
    }
  }

  async save () {
    const state = this.store.state
    if (!state.dirty || !state.currentPath || !state.space) return
    try {
      await api.savePage(state.space, state.currentPath, state.text)
      this.store.update({ savedText: state.text, dirty: false, savedAt: new Date().toISOString() })
      this.store.log(`saved ${state.space}/${state.currentPath}`)
      void api.getOverview(state.space).then((overview) => this.store.update({ overview })).catch(() => {})
    } catch (error) {
      this.fail(error)
    }
  }

  fail (error) {
    const message = String(error?.message ?? error)
    this.store.update({ error: message, loading: false })
    this.store.log(message, 'error')
  }

  routeFromLocation () {
    const route = parseRoute(window.location.pathname)
    if (!route) return
    if (route.space !== this.store.state.space) void this.loadSpace(route.space, route.path, { push: false })
    else if (route.path) void this.loadPage(route.path, { push: false })
  }

  buildShortcuts () {
    this._shortcuts = Object.values(this.store.state.workbench?.views ?? {})
      .map((view) => ({
        key: view.activation?.key,
        command: view.activation?.commands?.[0],
      }))
      .filter((shortcut) => shortcut.key && shortcut.command)
  }

  viewForCommand (command) {
    return Object.values(this.store.state.workbench?.views ?? {})
      .find((view) => (view.activation?.commands ?? []).includes(command)) ?? null
  }

  closeOverlay () {
    if (this.store.state.overlay) this.store.update({ overlay: null })
  }

  handleShortcut (event) {
    if (event.key === 'Escape' && this.store.state.overlay) {
      event.preventDefault()
      this.closeOverlay()
      return
    }
    for (const shortcut of this._shortcuts) {
      if (!matchShortcut(event, shortcut.key)) continue
      event.preventDefault()
      const view = this.viewForCommand(shortcut.command)
      this.store.update({ overlay: view ? (this.store.state.overlay === view.id ? null : view.id) : this.store.state.overlay })
      if (!view) this.runCommand({ command: shortcut.command, args: {} })
      return
    }
  }

  runCommand (detail) {
    const command = detail?.command
    const args = detail?.args ?? {}

    const activation = this.viewForCommand(command)
    if (activation) {
      this.store.update({ overlay: this.store.state.overlay === activation.id ? null : activation.id })
      return
    }

    switch (command) {
      case 'page/save':
        void this.save().finally(() => this.closeOverlay())
        break
      case 'page/open':
        void this.loadPage(args.path).finally(() => this.closeOverlay())
        break
      case 'space/switch':
        void this.loadSpace(args.space, undefined, { push: true }).finally(() => this.closeOverlay())
        break
      case 'dock/toggle':
        this.store.update({ dockOpen: !this.store.state.dockOpen })
        this.closeOverlay()
        break
      case 'theme/toggle': {
        const theme = this.store.state.theme === 'dark' ? 'light' : 'dark'
        document.documentElement.dataset.theme = theme
        localStorage.setItem('qs-theme', theme)
        this.store.update({ theme })
        this.closeOverlay()
        break
      }
      case 'overlay/close':
        this.closeOverlay()
        break
      default:
        this.store.log(`unknown command ${command}`, 'error')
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
    const rhsVisible = Boolean(rhs) && rhs.rules?.collapsed === false && px(rhs.size?.width, 0) > 0

    const containerEl = (container) => container
      ? html`<qs-container .container=${container} .store=${this.store}></qs-container>`
      : nothing

    return html`
      <div class="qs-shell" style=${layoutStyle(containers, state.layoutOverrides)}>
        <header class="qs-titlebar">${containerEl(titlebar)}</header>
        <div class="qs-body">
          <aside class="qs-lhs">${containerEl(lhs)}</aside>
          <aside class="qs-ilhs">${containerEl(ilhs)}</aside>
          ${ilhs?.rules?.resizable !== false && ilhs ? this.resizer('ilhs', 'v') : nothing}
          <main class="qs-main">${containerEl(main)}</main>
          ${rhsVisible ? html`<aside class="qs-rhs">${containerEl(rhs)}</aside>` : nothing}
        </div>
        ${state.dockOpen && bhs
          ? html`
              ${bhs.rules?.resizable !== false ? this.resizer('bhs', 'h') : nothing}
              <footer class="qs-bhs">${containerEl(bhs)}</footer>`
          : nothing}
        <footer class="qs-statusbar">${containerEl(statusbar)}</footer>
        ${state.overlay && overlay
          ? html`
              <div class="qs-overlay-backdrop" @click=${() => this.closeOverlay()}>
                <div class="qs-overlay-panel" style=${overlayStyle(overlay)} @click=${(event) => event.stopPropagation()}>
                  <qs-container .container=${overlay} .store=${this.store} .activeView=${state.overlay}></qs-container>
                </div>
              </div>`
          : nothing}
        ${state.error ? html`<div class="qs-error"><span>${state.error}</span><button type="button" @click=${() => this.store.update({ error: null })}>dismiss</button></div>` : nothing}
        ${state.loading ? html`<div class="qs-loading"></div>` : nothing}
      </div>
    `
  }
}
customElements.define('qs-workbench', QsWorkbench)
