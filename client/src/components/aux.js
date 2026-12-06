import { html, nothing } from 'lit'
import { QSElement } from '../base.js'
import { registerType } from '../registry.js'

/** `:rhs/aux` — secondary sidebar inspector (mobile right drawer). */
export class QsRhsAux extends QSElement {
  render () {
    const state = this.store?.state
    const page = state?.pageMeta
    const environment = state?.environment ?? {}
    const overview = state?.overview
    const fields = Object.entries(page?.frontmatter ?? {})
    return html`
      <div class="qs-aux">
        <h2 class="qs-aux-title">Inspector</h2>
        <dl class="qs-aux-list">
          <dt>space</dt><dd>${state?.space ?? '—'}</dd>
          <dt>page</dt><dd>${state?.currentPath ?? '—'}</dd>
          <dt>state</dt><dd>${state?.dirty ? 'unsaved' : 'saved'}</dd>
          <dt>pages</dt><dd>${overview?.pages ?? '—'}</dd>
        </dl>
        ${fields.length > 0
          ? html`
              <h3 class="qs-aux-subtitle">Frontmatter</h3>
              <dl class="qs-aux-list">
                ${fields.map(([key, value]) => html`<dt>${key}</dt><dd>${value}</dd>`)}
              </dl>`
          : nothing}
        <h3 class="qs-aux-subtitle">Environment</h3>
        <dl class="qs-aux-list">
          <dt>mode</dt><dd>${environment.displayMode ?? '—'}</dd>
          <dt>pwa</dt><dd>${environment.pwa ? 'yes' : 'no'}</dd>
          <dt>mobile</dt><dd>${environment.mobile ? 'yes' : 'no'}</dd>
          <dt>platform</dt><dd>${environment.platform || '—'}</dd>
        </dl>
      </div>
    `
  }
}
customElements.define('qs-rhs-aux', QsRhsAux)
registerType('rhs/aux', 'qs-rhs-aux')
