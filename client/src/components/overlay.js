import { html, nothing } from 'lit'
import { QSElement } from '../base.js'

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
    return (this.store?.state?.workbench?.commands ?? [])
      .filter((command) => command.palette !== false)
  }

  get filtered () {
    const query = this._query.trim().toLowerCase()
    if (!query) return this.commands
    return this.commands.filter((command) =>
      `${command.id ?? ''} ${command.title ?? ''} ${command.category ?? ''}`.toLowerCase().includes(query))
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

  run (command) {
    if (!command?.id) return
    this.dispatchEvent(new CustomEvent('qs-command', {
      bubbles: true,
      detail: { command: command.id, args: command.args ?? {} },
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
      this.run(this.filtered[this._index])
    } else if (event.key === 'Escape') {
      event.preventDefault()
      event.stopPropagation()
      this.close()
    }
  }

  render () {
    const filtered = this.filtered
    return html`
      <div class="qs-overlay-content">
        <input
          class="qs-overlay-input"
          type="text"
          placeholder=${this.item?.placeholder ?? 'Type a command'}
          .value=${this._query}
          @input=${(event) => { this._query = event.target.value; this._index = 0; this.requestUpdate() }}
          @keydown=${(event) => this.onKeyDown(event)}
        >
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
        <div class="qs-overlay-hint">↑↓ 이동 · Enter 실행 · Esc 닫기</div>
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
