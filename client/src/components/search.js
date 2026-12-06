import { html, nothing } from 'lit'
import { QSElement } from '../base.js'
import { registerType } from '../registry.js'
import { icon } from '../icons.js'

/** `:view/search` — page search in the primary sidebar. */
export class QsSearchView extends QSElement {
  constructor () {
    super()
    this._query = ''
  }

  get pages () {
    return this.store?.state?.pages ?? []
  }

  get results () {
    const query = this._query.trim().toLowerCase()
    const pages = this.pages
    if (!query) return pages.slice(0, 80)
    return pages
      .filter((path) => path.toLowerCase().includes(query))
      .slice(0, 80)
  }

  open (path) {
    this.dispatchEvent(new CustomEvent('qs-command', {
      bubbles: true,
      detail: {
        command: 'navigation/open-page',
        args: { space: this.store?.state?.space, path },
      },
    }))
  }

  render () {
    const results = this.results
    return html`
      <div class="qs-search">
        <div class="qs-explorer-head">
          <span class="qs-explorer-title">Search</span>
          <span class="qs-explorer-count">${this.pages.length}</span>
        </div>
        <label class="qs-tree-filter">
          ${icon('search', { size: 13, className: 'qs-tree-search-icon' })}
          <input
            type="search"
            placeholder="Search pages"
            .value=${this._query}
            @input=${(event) => { this._query = event.target.value; this.requestUpdate() }}
          />
        </label>
        <ul class="qs-search-results">
          ${results.length === 0
            ? html`<li class="qs-muted">No pages found</li>`
            : results.map((path) => html`
                <li>
                  <button type="button" class="qs-search-result" @click=${() => this.open(path)}>
                    ${icon('file-text', { size: 13 })}<span>${path}</span>
                  </button>
                </li>
              `)}
        </ul>
        ${nothing}
      </div>
    `
  }
}
customElements.define('qs-search-view', QsSearchView)
registerType('view/search', 'qs-search-view')
