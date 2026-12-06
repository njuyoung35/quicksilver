import { html, nothing } from 'lit'
import { QSElement } from '../base.js'
import { registerType } from '../registry.js'
import { InputPrefixController, commandNamespace, filterNamespaceEntries, namespaceFilter, namespaceSuggestions } from '../input-prefix.js'
import { evaluateWhen } from '../when.js'

function emitCommand (element, command) {
  element.dispatchEvent(new CustomEvent('qs-command', {
    bubbles: true,
    detail: { command, args: {} },
  }))
}

/** `:palette/command` — command palette rendered inside the overlay container. */
export class QsCommandPalette extends QSElement {
  static properties = {
    item: { attribute: false },
  }

  constructor () {
    super()
    this._query = ''
    this._index = 0
  }

  get commands () {
    const state = this.store?.state ?? {}
    const context = {
      space: state.space ?? '',
      currentPath: state.currentPath ?? '',
      selectionPath: state.explorerSelection?.path ?? '',
      'view.explorer.visible': Boolean(this.store?.state?.workbench),
    }
    return (this.store?.state?.workbench?.commands ?? [])
      .filter((command) => command.palette !== false)
      .filter((command) => !command.when || evaluateWhen(command.when, context))
  }

  get prefixes () {
    return this.store?.state?.workbench?.['input-prefixes'] ?? []
  }

  get prefixController () {
    return new InputPrefixController(this.prefixes)
  }

  parsePrefix () {
    return this.prefixController.parse(this._query)
  }

  get commandNamespaces () {
    return this.store?.state?.workbench?.['command-namespaces'] ?? []
  }

  get namespaces () {
    const parsed = this.parsePrefix()
    if (parsed.mode !== 'namespace') return []
    return this.commandNamespaces.length > 0
      ? filterNamespaceEntries(this.commandNamespaces, parsed.query)
      : namespaceSuggestions(this.commands, parsed.query)
  }

  get namespaceQuery () {
    return namespaceFilter(this._query)
  }

  get filtered () {
    const parsed = this.parsePrefix()
    if (parsed.mode === 'namespace') return []
    const commands = this.commands
    const scoped = this.namespaceQuery
    if (!scoped) {
      const query = this._query.trim().toLowerCase()
      if (!query) return commands
      return commands.filter((command) =>
        `${command.id ?? ''} ${command.title ?? ''} ${command.category ?? ''}`.toLowerCase().includes(query))
    }
    const query = scoped.query.trim().toLowerCase()
    return commands.filter((command) => {
      if (commandNamespace(command.id) !== scoped.namespace) return false
      if (!query) return true
      return `${command.id ?? ''} ${command.title ?? ''} ${command.category ?? ''}`.toLowerCase().includes(query)
    })
  }

  get visibleItems () {
    const parsed = this.parsePrefix()
    return parsed.mode === 'namespace' ? this.namespaces : this.filtered
  }

  firstUpdated () {
    this._focus()
  }

  updated (changed) {
    super.updated(changed)
    if (changed.has('item')) {
      this._query = ''
      this._index = 0
      this._focus()
    }
    const max = this.visibleItems.length - 1
    if (this._index > max) this._index = Math.max(0, max)
  }

  _focus () {
    this.updateComplete.then(() => this.querySelector('input')?.focus())
  }

  close () {
    emitCommand(this, 'overlay/close')
  }

  run (command) {
    if (!command?.id) return
    this.dispatchEvent(new CustomEvent('qs-command', {
      bubbles: true,
      detail: { command: command.id, args: {}, source: 'palette' },
    }))
  }

  commitNamespace (suggestion) {
    const parsed = this.parsePrefix()
    if (parsed.mode !== 'namespace' || !suggestion) return
    this._query = this.prefixController.commit(parsed.definition, suggestion.name)
    this._index = 0
    this.requestUpdate()
    this._focus()
  }

  onKeyDown (event) {
    const parsed = this.parsePrefix()
    const items = this.visibleItems
    const count = items.length
    if (event.key === 'ArrowDown') {
      event.preventDefault()
      if (count > 0) this._index = (this._index + 1) % count
      this.requestUpdate()
    } else if (event.key === 'ArrowUp') {
      event.preventDefault()
      if (count > 0) this._index = (this._index - 1 + count) % count
      this.requestUpdate()
    } else if (event.key === 'Enter' || (event.key === 'Tab' && parsed.mode === 'namespace')) {
      event.preventDefault()
      if (parsed.mode === 'namespace') this.commitNamespace(items[this._index])
      else this.run(items[this._index])
    } else if (event.key === 'Escape') {
      event.preventDefault()
      event.stopPropagation()
      if (parsed.mode === 'namespace') {
        this._query = ''
        this._index = 0
        this.requestUpdate()
      } else {
        this.close()
      }
    }
  }

  inputValue (event) {
    this._query = event.target.value
    this._index = 0
    this.requestUpdate()
  }

  renderNamespaces (parsed, items) {
    return html`
      <div class="qs-overlay-mode">
        <span class="qs-overlay-mode-prefix">${parsed.definition?.prefix ?? '/'}</span>
        <span>Namespaces</span>
        <span class="qs-overlay-mode-hint">${parsed.definition?.hint ?? 'Enter inserts'}</span>
      </div>
      <ul class="qs-overlay-list">
        ${items.map((entry, index) => html`
          <li>
            <button type="button" class="qs-overlay-item ${index === this._index ? 'is-active' : ''}" @click=${() => this.commitNamespace(entry)}>
              <span class="qs-overlay-label">
                <span class="qs-overlay-category">namespace</span>
                <span>${entry.name}</span>
              </span>
              <span class="qs-overlay-shortcut">${entry.count}</span>
            </button>
          </li>
        `)}
        ${items.length === 0 ? html`<li class="qs-overlay-empty">No namespaces</li>` : nothing}
      </ul>
      <div class="qs-overlay-hint">↑↓ 이동 · Enter namespace 삽입 · Esc 뒤로</div>
    `
  }

  renderCommands (parsed) {
    const filtered = this.filtered
    const scoped = this.namespaceQuery
    return html`
      ${scoped ? html`
        <div class="qs-overlay-mode">
          <span class="qs-overlay-mode-prefix">:</span>
          <span>${scoped.namespace}</span>
          <span class="qs-overlay-mode-hint">namespace filter</span>
        </div>` : nothing}
      <ul class="qs-overlay-list">
        ${filtered.map((command, index) => html`
          <li>
            <button type="button" class="qs-overlay-item ${index === this._index ? 'is-active' : ''}" @click=${() => this.run(command)}>
              <span class="qs-overlay-label">
                ${command.category ? html`<span class="qs-overlay-category">${command.category}</span>` : nothing}
                <span>${command.title ?? command.id}</span>
              </span>
              ${command.key ? html`<span class="qs-overlay-shortcut">${command.key}</span>` : nothing}
            </button>
          </li>
        `)}
        ${filtered.length === 0 ? html`<li class="qs-overlay-empty">No commands</li>` : nothing}
      </ul>
      <div class="qs-overlay-hint">↑↓ 이동 · Enter 실행 · / namespace · Esc 닫기</div>
    `
  }

  render () {
    const parsed = this.parsePrefix()
    const placeholder = parsed.mode === 'namespace'
      ? (parsed.definition?.placeholder ?? 'Find a namespace')
      : (this.item?.placeholder ?? 'Type a command')
    return html`
      <div class="qs-overlay-content">
        <input
          class="qs-overlay-input"
          type="text"
          placeholder=${placeholder}
          .value=${this._query}
          @input=${(event) => this.inputValue(event)}
          @keydown=${(event) => this.onKeyDown(event)}
        >
        ${parsed.mode === 'namespace'
          ? this.renderNamespaces(parsed, this.namespaces)
          : this.renderCommands(parsed)}
      </div>
    `
  }
}
customElements.define('qs-command-palette', QsCommandPalette)

/** `:picker/page` — page picker rendered inside the overlay container. */
export class QsPagePicker extends QSElement {
  static properties = {
    item: { attribute: false },
  }

  constructor () {
    super()
    this._query = ''
    this._index = 0
  }

  get pages () {
    return this.store?.state?.pages ?? []
  }

  get filtered () {
    const query = this._query.trim().toLowerCase()
    if (!query) return this.pages
    return this.pages.filter((path) => path.toLowerCase().includes(query))
  }

  firstUpdated () {
    this._focus()
  }

  updated (changed) {
    super.updated(changed)
    if (changed.has('item')) {
      this._query = ''
      this._index = 0
      this._focus()
    }
    const max = this.filtered.length - 1
    if (this._index > max) this._index = Math.max(0, max)
  }

  _focus () {
    this.updateComplete.then(() => this.querySelector('input')?.focus())
  }

  close () {
    emitCommand(this, 'overlay/close')
  }

  open (path) {
    this.dispatchEvent(new CustomEvent('qs-command', {
      bubbles: true,
      detail: { command: 'navigation/open-page', args: { path } },
    }))
  }

  onKeyDown (event) {
    const count = this.filtered.length
    if (event.key === 'ArrowDown') {
      event.preventDefault()
      if (count > 0) this._index = (this._index + 1) % count
      this.requestUpdate()
    } else if (event.key === 'ArrowUp') {
      event.preventDefault()
      if (count > 0) this._index = (this._index - 1 + count) % count
      this.requestUpdate()
    } else if (event.key === 'Enter') {
      event.preventDefault()
      const path = this.filtered[this._index]
      if (path) this.open(path)
    } else if (event.key === 'Escape') {
      event.preventDefault()
      event.stopPropagation()
      this.close()
    }
  }

  render () {
    const filtered = this.filtered
    const current = this.store?.state?.currentPath
    return html`
      <div class="qs-overlay-content">
        <input
          class="qs-overlay-input"
          type="text"
          placeholder=${this.item?.placeholder ?? 'Search pages'}
          .value=${this._query}
          @input=${(event) => { this._query = event.target.value; this._index = 0; this.requestUpdate() }}
          @keydown=${(event) => this.onKeyDown(event)}
        >
        <ul class="qs-overlay-list">
          ${filtered.map((path, index) => html`
            <li>
              <button type="button" class="qs-overlay-item ${index === this._index ? 'is-active' : ''}" @click=${() => this.open(path)}>
                <span>${path.replace(/\.md$/, '')}</span>
                ${path === current ? html`<span class="qs-overlay-shortcut">current</span>` : nothing}
              </button>
            </li>
          `)}
          ${filtered.length === 0 ? html`<li class="qs-overlay-empty">No pages</li>` : nothing}
        </ul>
        <div class="qs-overlay-hint">↑↓ 이동 · Enter 열기 · Esc 닫기</div>
      </div>
    `
  }
}
customElements.define('qs-page-picker', QsPagePicker)
registerType('palette/command', 'qs-command-palette')
registerType('picker/page', 'qs-page-picker')
