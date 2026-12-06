import { html, nothing } from 'lit'
import { QSElement } from '../base.js'
import { icon } from '../icons.js'

/**
 * Generic command context menu. Its items are built by the workbench from a
 * view's :menus EDN; the component only handles rendering, focus and keyboard.
 */
export class QsContextMenu extends QSElement {
  static properties = {
    state: { attribute: false },
    store: { attribute: false },
  }

  constructor () {
    super()
    this._onDocumentPointer = (event) => {
      if (!this.contains(event.target)) this.dispatchEvent(new CustomEvent('qs-menu-close', { bubbles: true, composed: true }))
    }
  }

  connectedCallback () {
    super.connectedCallback()
    document.addEventListener('pointerdown', this._onDocumentPointer, true)
  }

  disconnectedCallback () {
    document.removeEventListener('pointerdown', this._onDocumentPointer, true)
    super.disconnectedCallback()
  }

  items () {
    return (this.state?.items ?? []).filter((item) => !item.hidden)
  }

  enabledItems () {
    return [...this.querySelectorAll('.qs-context-item:not(:disabled)')]
  }

  firstUpdated () {
    this.focusFirst()
  }

  updated (changed) {
    super.updated(changed)
    if (changed.has('state')) this.focusFirst()
  }

  focusFirst () {
    const items = this.enabledItems()
    if (items.length > 0) requestAnimationFrame(() => items[0]?.focus())
  }

  close () {
    this.dispatchEvent(new CustomEvent('qs-menu-close', { bubbles: true, composed: true }))
  }

  run (item) {
    if (!item?.command || item.disabled) return
    this.dispatchEvent(new CustomEvent('qs-menu-command', {
      bubbles: true,
      composed: true,
      detail: { command: item.command, args: item.args ?? {} },
    }))
  }

  onKeyDown (event) {
    const items = this.enabledItems()
    const current = items.indexOf(document.activeElement)
    if (event.key === 'Escape') {
      event.preventDefault()
      event.stopPropagation()
      this.close()
      return
    }
    if (event.key === 'Tab') {
      event.preventDefault()
      const direction = event.shiftKey ? -1 : 1
      const next = items[(current + direction + items.length) % items.length]
      next?.focus()
      return
    }
    if (event.key === 'Enter' || event.key === ' ') {
      event.preventDefault()
      if (current >= 0) items[current]?.click()
      return
    }
    if (!['ArrowDown', 'ArrowUp', 'Home', 'End'].includes(event.key)) return
    event.preventDefault()
    if (items.length === 0) return
    let index = current
    if (event.key === 'Home') index = 0
    else if (event.key === 'End') index = items.length - 1
    else if (event.key === 'ArrowDown') index = (current + 1 + items.length) % items.length
    else index = (current - 1 + items.length) % items.length
    items[index]?.focus()
  }

  render () {
    const state = this.state
    if (!state) return nothing
    const style = `left:${state.x ?? 0}px;top:${state.y ?? 0}px`
    return html`
      <div
        class="qs-context-menu"
        role="menu"
        aria-label=${state.label ?? 'Context menu'}
        data-qs-scope="menu"
        data-qs-id="context-menu"
        style=${style}
        @keydown=${(event) => this.onKeyDown(event)}
      >
        ${(state.items ?? []).map((item) => item.separator
          ? html`<div class="qs-context-separator" role="separator"></div>`
          : html`
              <button
                type="button"
                role="menuitem"
                class="qs-context-item ${item.danger ? 'is-danger' : ''}"
                ?disabled=${Boolean(item.disabled)}
                data-command=${item.command ?? ''}
                aria-keyshortcuts=${item.key ?? nothing}
                @click=${() => this.run(item)}
              >
                <span class="qs-context-main">${icon(item.icon ?? 'circle', { size: 14, className: 'qs-context-icon' })}<span class="qs-context-label">${item.title ?? item.command}</span></span>
                ${item.key ? html`<kbd class="qs-context-shortcut">${item.key}</kbd>` : nothing}
              </button>`)}
        ${(state.items ?? []).length === 0 ? html`<p class="qs-context-empty">No actions</p>` : nothing}
      </div>
    `
  }
}
customElements.define('qs-context-menu', QsContextMenu)
