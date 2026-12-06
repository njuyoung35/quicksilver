import { html, nothing } from 'lit'
import { QSElement } from '../base.js'

function commandFromItem (item) {
  const command = item?.command
  if (!Array.isArray(command)) return null
  const isCommand = command[0] === 'command'
  return {
    command: isCommand ? command[1] : command[0],
    args: (isCommand ? command[2] : command[1]) ?? {},
  }
}

function emit (element, item) {
  const detail = commandFromItem(item)
  if (!detail) return
  element.dispatchEvent(new CustomEvent('qs-command', { bubbles: true, detail }))
}

export class QsUiButton extends QSElement {
  static properties = { item: { attribute: false } }

  render () {
    const item = this.item ?? {}
    return html`
      <button type="button" class="btn btn-ghost btn-xs" data-id=${item.id ?? ''} title=${item.title ?? ''} @click=${() => emit(this, item)}>
        ${item.title ?? item.id ?? 'button'}
      </button>
    `
  }
}
customElements.define('qs-ui-button', QsUiButton)

const iconSvg = (name) => {
  switch (name) {
    case 'sidebar-left':
      return html`<svg class="qs-icon" viewBox="0 0 24 24" aria-hidden="true"><rect x="3" y="4" width="18" height="16" rx="2" fill="none" stroke="currentColor" stroke-width="1.6"/><path d="M9 4v16" stroke="currentColor" stroke-width="1.6"/><rect x="4" y="5" width="4" height="14" rx="1" fill="currentColor" opacity="0.22"/></svg>`
    case 'sidebar-right':
      return html`<svg class="qs-icon" viewBox="0 0 24 24" aria-hidden="true"><rect x="3" y="4" width="18" height="16" rx="2" fill="none" stroke="currentColor" stroke-width="1.6"/><path d="M15 4v16" stroke="currentColor" stroke-width="1.6"/><rect x="16" y="5" width="4" height="14" rx="1" fill="currentColor" opacity="0.22"/></svg>`
    case 'panel-bottom':
      return html`<svg class="qs-icon" viewBox="0 0 24 24" aria-hidden="true"><rect x="3" y="4" width="18" height="16" rx="2" fill="none" stroke="currentColor" stroke-width="1.6"/><path d="M3 15h18" stroke="currentColor" stroke-width="1.6"/><rect x="4" y="16" width="16" height="3" rx="1" fill="currentColor" opacity="0.22"/></svg>`
    case 'save':
      return html`<svg class="qs-icon" viewBox="0 0 24 24" aria-hidden="true"><path d="M5 3h11l3 3v15H5z" fill="none" stroke="currentColor" stroke-width="1.6"/><path d="M8 3v6h8V3M8 21v-7h8v7" fill="none" stroke="currentColor" stroke-width="1.6"/></svg>`
    case 'theme':
      return html`<svg class="qs-icon" viewBox="0 0 24 24" aria-hidden="true"><circle cx="12" cy="12" r="4" fill="none" stroke="currentColor" stroke-width="1.6"/><path d="M12 2v2M12 20v2M2 12h2M20 12h2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M19.1 4.9l-1.4 1.4M6.3 17.7l-1.4 1.4" stroke="currentColor" stroke-width="1.6" stroke-linecap="round"/></svg>`
    default:
      return html`<span class="qs-icon-glyph">${(name ?? '?').slice(0, 1)}</span>`
  }
}

export class QsUiIconButton extends QSElement {
  static properties = { item: { attribute: false } }

  render () {
    const item = this.item ?? {}
    return html`
      <button type="button" class="btn btn-ghost btn-xs btn-square" data-id=${item.id ?? ''} title=${item.title ?? ''} aria-label=${item.title ?? ''} @click=${() => emit(this, item)}>
        ${iconSvg(item.icon)}
      </button>
    `
  }
}
customElements.define('qs-ui-icon-button', QsUiIconButton)

export class QsUnknown extends QSElement {
  static properties = { item: { attribute: false } }

  render () {
    const item = this.item ?? {}
    return html`
      <span class="qs-unknown" title=${`Unregistered type: ${item.type ?? '?'}`}>
        ${item.title ?? item.id ?? item.type ?? 'unknown'}
      </span>
    `
  }
}
customElements.define('qs-unknown', QsUnknown)
