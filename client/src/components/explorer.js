import { html, nothing } from 'lit'
import { QSElement } from '../base.js'
import { buildTree } from '../util.js'

/**
 * `:explorer/tree` — file tree explorer for the ilhs region.
 *
 * Shows pages and directories. Empty directories are shown by default; the
 * `show-empty-folders` module config (default true) hides them when false.
 */
export class QsExplorer extends QSElement {
  static properties = {
    item: { attribute: false },
  }

  constructor () {
    super()
    this._filter = ''
    this._collapsed = new Set()
    this._lastPath = null
  }

  get showEmptyFolders () {
    const state = this.store?.state
    const moduleId = this.item?.source ?? 'explorer'
    const config = state?.workbench?.config?.[moduleId] ?? {}
    return config['show-empty-folders'] !== false
  }

  toggle (path) {
    if (this._collapsed.has(path)) this._collapsed.delete(path)
    else this._collapsed.add(path)
    this.requestUpdate()
  }

  open (path) {
    this.dispatchEvent(new CustomEvent('qs-command', {
      bubbles: true,
      detail: { command: 'navigation/open-page', args: { path } },
    }))
  }

  pageRow (node, depth) {
    const active = node.path === this.store?.state?.currentPath
    return html`
      <button
        type="button"
        class="qs-tree-row ${active ? 'is-active' : ''}"
        style=${`padding-left:${depth * 12 + 8}px`}
        title=${node.path}
        @click=${() => this.open(node.path)}
      >
        <span class="qs-tree-glyph">·</span>
        <span class="qs-tree-label">${node.name.replace(/\.md$/, '')}</span>
      </button>
    `
  }

  folderRow (node, depth) {
    const hasChildren = node.children.length > 0
    const open = !this._collapsed.has(node.path)
    return html`
      <div>
        <button
          type="button"
          class="qs-tree-row qs-tree-folder ${node.empty ? 'is-empty' : ''}"
          style=${`padding-left:${depth * 12 + 8}px`}
          title=${node.path}
          @click=${() => hasChildren && this.toggle(node.path)}
        >
          <span class="qs-tree-glyph">${hasChildren ? (open ? '▾' : '▸') : '·'}</span>
          <span class="qs-tree-label">${node.name}</span>
          ${node.empty ? html`<span class="qs-tree-badge">empty</span>` : null}
        </button>
        ${hasChildren && open ? node.children.map((child) => this.nodeRow(child, depth + 1)) : nothing}
      </div>
    `
  }

  nodeRow (node, depth) {
    if (node.type === 'page') return this.pageRow(node, depth)
    if (!this.showEmptyFolders && node.empty) return nothing
    return this.folderRow(node, depth)
  }

  updated (changed) {
    super.updated(changed)
    const path = this.store?.state?.currentPath
    if (path && path !== this._lastPath) {
      this._lastPath = path
      this.updateComplete.then(() => {
        this.querySelector('.is-active')?.scrollIntoView?.({ block: 'nearest' })
      })
    }
  }

  render () {
    const state = this.store?.state
    const pages = state?.pages ?? []
    const folders = state?.folders ?? []
    const tree = buildTree(pages, folders)
    const query = this._filter.trim().toLowerCase()
    const filtered = query ? pages.filter((path) => path.toLowerCase().includes(query)) : null
    const hasVisibleTree = tree.some((node) => node.type === 'page' || this.showEmptyFolders || !node.empty)

    return html`
      <div class="qs-tree">
        <div class="qs-explorer-head">
          <span class="qs-explorer-title">Explorer</span>
          <span class="qs-explorer-count">${pages.length}</span>
        </div>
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
            ? filtered.map((path) => this.pageRow({ name: path, path }, 0))
            : tree.map((node) => this.nodeRow(node, 0))}
          ${pages.length === 0 && !hasVisibleTree ? html`<p class="qs-muted">No pages yet.</p>` : nothing}
        </div>
      </div>
    `
  }
}
customElements.define('qs-explorer', QsExplorer)
