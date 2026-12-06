import { html, nothing } from 'lit'
import { QSElement } from '../base.js'
import { icon } from '../icons.js'

/** Quicksilver DOM inspector (not browser DevTools). */
export class QsDevtools extends QSElement {
  static properties = { state: { attribute: false } }

  render () {
    const state = this.state
    if (!state) return nothing
    return html`
      <aside class="qs-devtools" role="dialog" aria-label="Quicksilver inspector">
        <header class="qs-devtools-head">
          <span class="qs-devtools-title">Quicksilver inspector</span>
          <button type="button" class="qs-devtools-close" aria-label="Close Quicksilver inspector" @click=${() => this.dispatchEvent(new CustomEvent('qs-devtools-close', { bubbles: true, composed: true }))}>${icon('x', { size: 14 })}</button>
        </header>
        <dl class="qs-devtools-meta">
          <dt>tag</dt><dd>${state.tag}${state.classes ? `.${state.classes.split(' ').join('.')}` : ''}</dd>
          <dt>selector</dt><dd>${state.path}</dd>
          <dt>rect</dt><dd>${state.rect ? `${state.rect.width}×${state.rect.height} at ${state.rect.x},${state.rect.y}` : '—'}</dd>
          <dt>target</dt><dd>${state.target ? `${state.target.kind} ${state.target.path}` : '—'}</dd>
        </dl>
        <pre class="qs-devtools-html">${state.html}</pre>
      </aside>
    `
  }
}
customElements.define('qs-devtools', QsDevtools)
