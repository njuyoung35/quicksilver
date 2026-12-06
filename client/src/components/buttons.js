import { html, nothing } from 'lit'
import { QSElement } from '../base.js'
import { registerType } from '../registry.js'
import { icon } from '../icons.js'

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

export class QsUiIconButton extends QSElement {
  static properties = { item: { attribute: false } }

  render () {
    const item = this.item ?? {}
    return html`
      <button type="button" class="btn btn-ghost btn-xs btn-square" data-id=${item.id ?? ''} title=${item.title ?? ''} aria-label=${item.title ?? ''} @click=${() => emit(this, item)}>
        ${icon(item.icon ?? 'circle')}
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
registerType('ui/button', 'qs-ui-button')
registerType('ui/icon-button', 'qs-ui-icon-button')
