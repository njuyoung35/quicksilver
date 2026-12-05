import { LitElement } from 'lit'

/**
 * Base for workbench components: light DOM (global Tailwind/daisyUI styles)
 * and a subscription to the QsStore passed as a property.
 */
export class QSElement extends LitElement {
  static properties = {
    store: { attribute: false },
  }

  constructor () {
    super()
    this._onStoreChange = () => this.requestUpdate()
  }

  createRenderRoot () {
    return this
  }

  connectedCallback () {
    super.connectedCallback()
    this._subscribe()
  }

  disconnectedCallback () {
    this._unsubscribe()
    super.disconnectedCallback()
  }

  updated (changed) {
    if (changed.has('store')) {
      this._unsubscribe()
      this._subscribe()
    }
  }

  _subscribe () {
    this.store?.addEventListener('change', this._onStoreChange)
  }

  _unsubscribe () {
    this.store?.removeEventListener('change', this._onStoreChange)
  }
}
