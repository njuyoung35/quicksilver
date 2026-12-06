import { html } from 'lit'
import * as menu from '@zag-js/menu'
import { VanillaMachine, normalizeProps, spreadProps } from '@zag-js/vanilla'
import { QSElement } from '../base.js'
import { registerType } from '../registry.js'
import { icon } from '../icons.js'

let sequence = 0

/** `:titlebar/page-name` — space / path and the unsaved marker. */
export class QsTitlebarPageName extends QSElement {
  render () {
    const state = this.store?.state
    return html`
      <span class="qs-page-name">
        <span class="qs-page-space">${state?.space ?? ''}</span>
        ${state?.currentPath
          ? html`<span class="qs-page-sep"> / </span><span class="qs-page-path">${state.currentPath}</span>`
          : null}
        ${state?.dirty ? html`<span class="qs-unsaved">unsaved</span>` : null}
      </span>
    `
  }
}
customElements.define('qs-titlebar-page-name', QsTitlebarPageName)

/** `:titlebar/space-switcher` — space menu powered by a Zag state machine. */
export class QsTitlebarSpaceSwitcher extends QSElement {
  constructor () {
    super()
    this._id = `qs-space-switcher-${++sequence}`
    this._api = null
    this._machine = null
    this._unsubscribeMachine = null
  }

  connectedCallback () {
    super.connectedCallback()
    this._machine = new VanillaMachine(menu.machine, { id: this._id })
    this._unsubscribeMachine = this._machine.subscribe((service) => {
      this._api = menu.connect(service, normalizeProps)
      this.requestUpdate()
    })
    this._machine.start()
    this._api = menu.connect(this._machine.service, normalizeProps)
    this.requestUpdate()
  }

  disconnectedCallback () {
    this._unsubscribeMachine?.()
    this._machine?.stop()
    super.disconnectedCallback()
  }

  updated () {
    const api = this._api
    if (!api) return
    const trigger = this.querySelector('[data-part="trigger"]')
    const positioner = this.querySelector('[data-part="positioner"]')
    const content = this.querySelector('[data-part="content"]')
    if (trigger) spreadProps(trigger, api.getTriggerProps(), this._id)
    if (positioner) spreadProps(positioner, api.getPositionerProps(), this._id)
    if (content) spreadProps(content, api.getContentProps(), this._id)
    for (const item of this.querySelectorAll('[data-part="item"]')) {
      const value = item.getAttribute('data-value')
      spreadProps(item, api.getItemProps({ value }), `${this._id}:${value}`)
    }
  }

  select (name) {
    this.dispatchEvent(new CustomEvent('qs-command', {
      bubbles: true,
      detail: { command: 'navigation/switch-space', args: { space: name } },
    }))
    this._api?.setOpen(false)
  }

  render () {
    const state = this.store?.state
    const spaces = state?.spaces ?? []
    return html`
      <button data-part="trigger" type="button" class="btn btn-ghost btn-sm gap-1">
        <span class="font-medium">${state?.space ?? 'space'}</span>
        <span class="qs-caret">${icon('chevron-down', { size: 13 })}</span>
      </button>
      <div data-part="positioner" class="qs-menu-positioner">
        <div data-part="content" class="qs-menu">
          ${spaces.map((space) => html`
            <button type="button" data-part="item" data-value=${space.name} class="qs-menu-item" @click=${() => this.select(space.name)}>
              <span>${space.name}</span>
              ${space.name === state?.space ? html`<span class="qs-menu-current">current</span>` : null}
            </button>
          `)}
        </div>
      </div>
    `
  }
}
customElements.define('qs-titlebar-space-switcher', QsTitlebarSpaceSwitcher)
registerType('titlebar/page-name', 'qs-titlebar-page-name')
registerType('titlebar/space-switcher', 'qs-titlebar-space-switcher')
