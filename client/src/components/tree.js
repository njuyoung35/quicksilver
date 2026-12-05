import { html, nothing } from 'lit'
import { QSElement } from '../base.js'
import { buildTree } from '../util.js'

/** `:lhs/tree` — page tree for the current space. */
export class QsLhsTree extends QSElement {
  constructor () {
    super()
    this._filter = ''
    this._collapsed = new Set()
  }

  createRenderRoot () {
    return this
  }

  toggle (path) {
    if (this._collapsed.has(path)) this._collapsed.delete(path)
    else this._collapsed.add(path)
    this.requestUpdate()
  }

  open (path) {
    this.dispatchEvent(new CustomEvent('qs-command', {
      bubbles: true,
      detail: { command: 'page/open', args: { path } },
    }))
  }

  pageRow (node, depth) {
    const state = this.store?.state
    const active = node.path === state?.currentPath
    return html`
      <button type="button" class="qs-tree-row ${active ? 'is-active' : ''}" style=${`padding-left:${depth * 12 + 8}px`} @click=${() => this.open(node.path)}>
        <span class="qs-tree-glyph">·</span>
        <span class="qs-tree-label">${node.name.replace(/\.md$/, '')}</span>
      </button>
    `
  }

  nodeRow (node, depth) {
    if (node.type === 'page') return this.pageRow(node, depth)
    const open = !this._collapsed.has(node.path)
    return html`
      <div>
        <button type="button" class="qs-tree-row qs-tree-folder" style=${`padding-left:${depth * 12 + 8}px`} @click=${() => this.toggle(node.path)}>
          <span class="qs-tree-glyph">${open ? '▾' : '▸'}</span>
          <span class="qs-tree-label">${node.name}</span>
        </button>
        ${open ? node.children.map((child) => this.nodeRow(child, depth + 1)) : nothing}
      </div>
    `
  }

  render () {
    const pages = this.store?.state.pages ?? []
    const query = this._filter.trim().toLowerCase()
    const tree = buildTree(pages)
    const filtered = query ? pages.filter((path) => path.toLowerCase().includes(query)) : null
    return html`
      <div class="qs-tree">
        <label class="qs-tree-filter">
          <input
            type="search"
            placeholder="Filter pages"
            .value=${this._filter}
            @input=${(event) => { this._filter = event.target.value; this.requestUpdate() }}
          />
        </label>
        <div class="qs-tree-body">
          ${filtered
            ? filtered.map((path) => html`
                <button type="button" class="qs-tree-row" @click=${() => this.open(path)}>
                  <span class="qs-tree-glyph">·</span>
                  <span class="qs-tree-label">${path}</span>
                </button>`)
            : tree.map((node) => this.nodeRow(node, 0))}
          ${pages.length === 0 ? html`<p class="qs-muted">No pages yet.</p>` : nothing}
        </div>
      </div>
    `
  }
}
customElements.define('qs-lhs-tree', QsLhsTree)
