import { html, nothing } from 'lit'
import { QSElement } from '../base.js'
import { buildTree } from '../util.js'
import { icon } from '../icons.js'

const PAGE_RE = /\.(md|markdown)$/i

/**
 * `:explorer/tree` — a file-explorer-like tree for ilhs.
 *
 * Selection is stored in the workbench; focus stays in the DOM. Menus and
 * context keybindings are declared by the view EDN and resolved by the shell.
 */
export class QsExplorer extends QSElement {
  static properties = {
    item: { attribute: false },
  }

  constructor () {
    super()
    this._filter = ''
    this._collapsed = new Set()
    this._focusedPath = null
    this._edit = null
    this._moveSource = null
    this._dragPath = null
    this._dropTarget = null
    this._lastPath = null
    this._focusInput = false
  }

  connectedCallback () {
    super.connectedCallback()
    this.setAttribute('data-qs-scope', 'view')
    this.setAttribute('data-qs-id', this.item?.id ?? 'explorer')
  }

  get showEmptyFolders () {
    const state = this.store?.state
    const moduleId = this.item?.source ?? 'explorer'
    const config = state?.workbench?.config?.[moduleId] ?? {}
    return config['show-empty-folders'] !== false
  }

  get selection () {
    return this.store?.state?.explorerSelection ?? null
  }

  get special () {
    return this.store?.state?.special ?? {}
  }

  specialKind (node) {
    const special = this.special
    if (node?.type === 'folder' && node.path === special.library) return 'library'
    if (node?.type === 'page' && node.path === special.config) return 'config'
    if (node?.type === 'page' && node.path === special['object-model']) return 'model'
    return null
  }

  nodes () {
    return buildTree(this.store?.state?.pages ?? [], this.store?.state?.folders ?? [])
  }

  allNodes (nodes = this.nodes()) {
    const output = []
    const walk = (list) => {
      for (const node of list) {
        output.push(node)
        if (node.children) walk(node.children)
      }
    }
    walk(nodes)
    return output
  }

  findNode (path, nodes = this.nodes()) {
    if (!path) return null
    return this.allNodes(nodes).find((node) => node.path === path) ?? null
  }

  flatVisible (nodes = this.nodes()) {
    const output = []
    const walk = (list) => {
      for (const node of list) {
        output.push(node)
        if (node.type === 'folder' && node.children && !this._collapsed.has(node.path)) walk(node.children)
      }
    }
    walk(nodes)
    if (this._edit?.mode === 'create-page' || this._edit?.mode === 'create-folder') {
      // The draft input is not a command target; skip it for arrow navigation.
    }
    return output
  }

  filtered () {
    const query = this._filter.trim().toLowerCase()
    if (!query) return null
    return (this.store?.state?.pages ?? [])
      .filter((path) => path.toLowerCase().includes(query))
      .map((path) => ({ type: 'page', name: path.split('/').pop(), path }))
  }

  select (node) {
    const target = node ? { kind: node.type === 'folder' ? 'folder' : 'page', path: node.path, name: node.name } : null
    this.store?.update({ explorerSelection: target })
  }

  focusNode (node) {
    if (!node) return
    this._focusedPath = node.path
    this.select(node)
    this.requestUpdate()
    this.updateComplete.then(() => this.rowElement(node.path)?.focus?.())
  }

  rowElement (path) {
    return [...this.querySelectorAll('[data-qs-item]')].find((row) => row.dataset.qsPath === path) ?? null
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

  parentPath (path) {
    const index = String(path ?? '').lastIndexOf('/')
    return index >= 0 ? path.slice(0, index) : ''
  }

  parentFolder (path) {
    let parent = this.parentPath(path)
    while (parent) {
      const node = this.findNode(parent)
      if (node?.type === 'folder') return node
      parent = this.parentPath(parent)
    }
    return null
  }

  onRowClick (node) {
    if (this._edit) return
    if (this._moveSource) {
      if (node.type === 'folder') this.moveTo(node.path)
      return
    }
    this._focusedPath = node.path
    this.select(node)
    if (node.type === 'page') this.open(node.path)
    else this.toggle(node.path)
    this.requestUpdate()
  }

  onRootClick (event) {
    if (event.target !== event.currentTarget) return
    if (this._moveSource) {
      this.moveTo('')
      return
    }
    this._focusedPath = null
    this.select(null)
    this.requestUpdate()
    this.querySelector('.qs-tree-body')?.focus?.()
  }

  openMenuFor (node, event, anchor = event?.currentTarget) {
    if (!node) return
    event?.preventDefault?.()
    event?.stopPropagation?.()
    this._focusedPath = node.path
    this.select(node)
    this.updateComplete.then(() => anchor?.focus?.())
    const rect = anchor?.getBoundingClientRect?.()
    const x = event?.clientX || rect?.left || 8
    const y = event?.clientY || rect?.bottom || 8
    this.dispatchEvent(new CustomEvent('qs-context-menu', {
      bubbles: true,
      composed: true,
      detail: {
        view: this.item?.id ?? 'explorer',
        target: { kind: node.type === 'folder' ? 'folder' : 'page', path: node.path, name: node.name },
        x,
        y,
        anchor,
      },
    }))
  }

  openRootMenu (event) {
    event.preventDefault()
    event.stopPropagation()
    this.select(null)
    const body = this.querySelector('.qs-tree-body')
    const rect = body?.getBoundingClientRect?.()
    this.dispatchEvent(new CustomEvent('qs-context-menu', {
      bubbles: true,
      composed: true,
      detail: {
        view: this.item?.id ?? 'explorer',
        target: { kind: 'root', path: '', name: '' },
        x: event.clientX || rect?.left || 8,
        y: event.clientY || rect?.bottom || 8,
        anchor: body,
      },
    }))
  }

  onKeyDown (event) {
    if (event.target.matches?.('input')) return
    if (this._moveSource) {
      if (event.key === 'Escape') {
        event.preventDefault()
        this.cancelMove()
      }
      return
    }
    if (event.key === 'Escape') {
      if (this._edit) {
        event.preventDefault()
        this.cancelEdit()
        return
      }
      if (this._filter) {
        event.preventDefault()
        this._filter = ''
        this.requestUpdate()
      }
      return
    }
    const last = this.flatVisible()
    const currentIndex = last.findIndex((node) => node.path === this._focusedPath)
    if (event.key === 'ContextMenu' || (event.shiftKey && event.key === 'F10')) {
      event.preventDefault()
      const node = last[currentIndex] ?? last[0]
      if (node) this.openMenuFor(node, event, this.rowElement(node.path))
      else this.openRootMenu(event)
      return
    }
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp' || event.key === 'Home' || event.key === 'End') {
      if (last.length === 0) return
      event.preventDefault()
      let index = currentIndex
      if (event.key === 'Home') index = 0
      else if (event.key === 'End') index = last.length - 1
      else if (event.key === 'ArrowDown') index = Math.min(last.length - 1, currentIndex + 1)
      else index = currentIndex <= 0 ? 0 : currentIndex - 1
      this.focusNode(last[Math.max(0, index)])
      return
    }
    if (event.key === 'ArrowRight' || event.key === 'ArrowLeft') {
      const node = last[currentIndex]
      if (!node) return
      event.preventDefault()
      if (node.type === 'folder') {
        const open = !this._collapsed.has(node.path)
        if (event.key === 'ArrowRight' && !open) this.toggle(node.path)
        else if (event.key === 'ArrowRight' && open && node.children?.[0]) this.focusNode(node.children[0])
        else if (event.key === 'ArrowLeft' && open) this.toggle(node.path)
        else if (event.key === 'ArrowLeft') {
          const parent = this.parentFolder(node.path)
          if (parent) this.focusNode(parent)
        }
      } else if (event.key === 'ArrowLeft') {
        const parent = this.parentFolder(node.path)
        if (parent) this.focusNode(parent)
      }
      return
    }
    if (event.key === 'Enter') {
      const node = last[currentIndex]
      if (!node) return
      if (node.type === 'folder') {
        event.preventDefault()
        this.toggle(node.path)
      }
    }
  }

  onFilterKeyDown (event) {
    if (event.key === 'Escape') {
      event.preventDefault()
      this._filter = ''
      this.requestUpdate()
      this.updateComplete.then(() => this.querySelector('.qs-tree-body')?.focus?.())
    } else if (event.key === 'ArrowDown' && this.filtered()?.length) {
      event.preventDefault()
      this.focusNode(this.filtered()[0])
    }
  }

  beginArgForm ({ commandId, command, fields, args, missing }) {
    const nameField = (fields ?? []).find((field) => field.name === 'name')
    if (!nameField) return false
    const mode = commandId === 'file:rename'
      ? 'rename'
      : commandId === 'file:new-folder' ? 'create-folder' : 'create-page'
    if (!['rename', 'create-folder', 'create-page'].includes(mode)) return false
    const path = args?.path ?? ''
    const node = path ? this.findNode(path) : null
    const initial = mode === 'rename'
      ? (node?.name ?? path.split('/').pop() ?? '')
      : mode === 'create-page' ? 'untitled.md' : 'untitled'
    this._edit = {
      commandId,
      baseArgs: { ...(args ?? {}) },
      mode,
      path,
      parent: args?.parent ?? '',
      kind: args?.kind ?? (node?.type === 'folder' ? 'folder' : 'page'),
      value: initial,
    }
    this._focusInput = true
    this.requestUpdate()
    return true
  }

  cancelEdit () {
    this._edit = null
    this._focusInput = false
    this.requestUpdate()
    this.updateComplete.then(() => this.querySelector('.qs-tree-body')?.focus?.())
  }

  submitEdit () {
    const edit = this._edit
    if (!edit) return
    const name = String(edit.value ?? '').trim()
    if (!name) {
      this.cancelEdit()
      return
    }
    const args = { ...(edit.baseArgs ?? {}), name }
    this._edit = null
    this._focusInput = false
    this.store?.update({ explorerSelection: null })
    this.requestUpdate()
    this.updateComplete.then(() => this.querySelector('.qs-tree-body')?.focus?.())
    this.dispatchEvent(new CustomEvent('qs-command', {
      bubbles: true,
      detail: { command: edit.commandId, args, source: 'explorer' },
    }))
  }

  onEditKeyDown (event) {
    if (event.key === 'Enter') {
      event.preventDefault()
      event.stopPropagation()
      this.submitEdit()
    } else if (event.key === 'Escape') {
      event.preventDefault()
      event.stopPropagation()
      this.cancelEdit()
    }
  }

  beginMove (effect) {
    this._moveSource = effect.path ?? ''
    this._edit = null
    this.requestUpdate()
    this.updateComplete.then(() => this.querySelector('.qs-tree-body')?.focus?.())
  }

  cancelMove () {
    this._moveSource = null
    this._dropTarget = null
    this.requestUpdate()
  }

  moveTo (targetDir) {
    if (!this._moveSource) return
    const path = this._moveSource
    this._moveSource = null
    this._dropTarget = null
    this.requestUpdate()
    this.dispatchEvent(new CustomEvent('qs-command', {
      bubbles: true,
      detail: { command: 'file:move', args: { space: this.store?.state?.space, path, targetDir } },
    }))
  }

  onDragStart (event, node) {
    if (node.type !== 'page') return
    this._dragPath = node.path
    event.dataTransfer.effectAllowed = 'move'
    event.dataTransfer.setData('text/plain', node.path)
  }

  onDragOver (event, node) {
    if (!this._dragPath || node.type !== 'folder') return
    event.preventDefault()
    event.stopPropagation()
    event.dataTransfer.dropEffect = 'move'
    this._dropTarget = node.path
    this.requestUpdate()
  }

  onDrop (event, node) {
    if (!this._dragPath || node.type !== 'folder') return
    event.preventDefault()
    event.stopPropagation()
    const path = this._dragPath
    this._dragPath = null
    this._dropTarget = null
    this.requestUpdate()
    this.dispatchEvent(new CustomEvent('qs-command', {
      bubbles: true,
      detail: { command: 'file:move', args: { space: this.store?.state?.space, path, targetDir: node.path } },
    }))
  }

  onRootDragOver (event) {
    if (!this._dragPath) return
    event.preventDefault()
    this._dropTarget = ''
    this.requestUpdate()
  }

  onRootDrop (event) {
    if (!this._dragPath) return
    event.preventDefault()
    const path = this._dragPath
    this._dragPath = null
    this._dropTarget = null
    this.requestUpdate()
    this.dispatchEvent(new CustomEvent('qs-command', {
      bubbles: true,
      detail: { command: 'file:move', args: { space: this.store?.state?.space, path, targetDir: '' } },
    }))
  }

  onDragEnd () {
    this._dragPath = null
    this._dropTarget = null
    this.requestUpdate()
  }

  rowClasses (node, depth) {
    const selected = this.selection?.path === node.path
    const focused = this._focusedPath === node.path
    const active = node.type === 'page' && node.path === this.store?.state?.currentPath
    const special = this.specialKind(node)
    return [
      'qs-tree-row',
      node.type === 'folder' ? 'qs-tree-folder' : '',
      special ? 'is-special' : '',
      selected ? 'is-selected' : '',
      focused ? 'is-focused' : '',
      active ? 'is-active' : '',
      node.empty ? 'is-empty' : '',
      this._moveSource && node.type === 'folder' ? 'is-move-target' : '',
      this._dropTarget === node.path ? 'is-drop-target' : '',
    ].filter(Boolean).join(' ')
  }

  inputRow (depth, label) {
    return html`
      <div class="qs-tree-row qs-tree-edit" style=${`padding-left:${depth * 12 + 8}px`}>
        ${icon(label, { size: 14, className: 'qs-tree-icon' })}
        <input
          class="qs-tree-input"
          .value=${this._edit?.value ?? ''}
          aria-label=${this._edit?.mode === 'rename' ? 'Rename' : 'Name'}
          @input=${(event) => { if (this._edit) this._edit.value = event.target.value }}
          @keydown=${(event) => this.onEditKeyDown(event)}
          @blur=${() => { if (this._edit) this.submitEdit() }}
        />
      </div>
    `
  }

  pageRow (node, depth) {
    return html`
      <button
        type="button"
        role="treeitem"
        aria-selected=${this.selection?.path === node.path ? 'true' : 'false'}
        class=${this.rowClasses(node, depth)}
        style=${`padding-left:${depth * 12 + 8}px`}
        title=${node.path}
        tabindex="-1"
        draggable="true"
        data-qs-item
        data-qs-kind="page"
        data-qs-path=${node.path}
        data-qs-name=${node.name}
        @click=${() => this.onRowClick(node)}
        @focus=${() => { this._focusedPath = node.path; this.select(node); this.requestUpdate() }}
        @contextmenu=${(event) => this.openMenuFor(node, event)}
        @dragstart=${(event) => this.onDragStart(event, node)}
        @dragend=${() => this.onDragEnd()}
      >
        <span class="qs-tree-caret"></span>
        ${icon(this.specialKind(node) === 'model' ? 'library' : 'file-text', { size: 14, className: 'qs-tree-icon' })}
        <span class="qs-tree-label">${node.name.replace(PAGE_RE, '')}</span>
        ${this.specialKind(node) ? html`<span class="qs-tree-badge">${this.specialKind(node)}</span>` : null}
      </button>
    `
  }

  folderRow (node, depth) {
    const hasChildren = node.children.length > 0
    const open = !this._collapsed.has(node.path)
    return html`
      <div class="qs-tree-folder-wrap">
        <button
          type="button"
          role="treeitem"
          aria-expanded=${hasChildren ? (open ? 'true' : 'false') : 'false'}
          aria-selected=${this.selection?.path === node.path ? 'true' : 'false'}
          class=${this.rowClasses(node, depth)}
          style=${`padding-left:${depth * 12 + 8}px`}
          title=${node.path}
          tabindex="-1"
          data-qs-item
          data-qs-kind="folder"
          data-qs-path=${node.path}
          data-qs-name=${node.name}
          @click=${() => this.onRowClick(node)}
          @focus=${() => { this._focusedPath = node.path; this.select(node); this.requestUpdate() }}
          @contextmenu=${(event) => this.openMenuFor(node, event)}
          @dragover=${(event) => this.onDragOver(event, node)}
          @drop=${(event) => this.onDrop(event, node)}
          @dragleave=${() => { if (this._dropTarget === node.path) { this._dropTarget = null; this.requestUpdate() } }}
        >
          <span class="qs-tree-caret">${hasChildren ? icon(open ? 'chevron-down' : 'chevron-right', { size: 13 }) : nothing}</span>
          ${icon(this.specialKind(node) === 'library' ? 'library' : (open ? 'folder-open' : 'folder'), { size: 14, className: 'qs-tree-icon' })}
          <span class="qs-tree-label">${node.name}</span>
          ${this.specialKind(node) ? html`<span class="qs-tree-badge">${this.specialKind(node)}</span>` : node.empty ? html`<span class="qs-tree-badge">empty</span>` : null}
        </button>
        ${hasChildren && open ? node.children.map((child) => this.nodeRow(child, depth + 1)) : nothing}
        ${this._edit && (this._edit.mode === 'create-page' || this._edit.mode === 'create-folder') && this._edit.parent === node.path
          ? this.inputRow(depth + 1, this._edit.mode === 'create-folder' ? 'folder-plus' : 'file-plus')
          : nothing}
      </div>
    `
  }

  nodeRow (node, depth) {
    if (this._edit?.mode === 'rename' && this._edit.path === node.path) {
      return this.inputRow(depth, node.type === 'folder' ? 'folder' : 'pencil')
    }
    if (node.type === 'page') return this.pageRow(node, depth)
    if (!this.showEmptyFolders && node.empty) return nothing
    return this.folderRow(node, depth)
  }

  updated (changed) {
    super.updated(changed)
    this.setAttribute('data-qs-id', this.item?.id ?? 'explorer')
    if (this._focusInput) {
      this._focusInput = false
      this.updateComplete.then(() => {
        const input = this.querySelector('.qs-tree-input')
        input?.focus?.()
        input?.select?.()
      })
    }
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
    const tree = this.nodes()
    const filtered = this.filtered()
    const hasVisibleTree = tree.some((node) => node.type === 'page' || this.showEmptyFolders || !node.empty)
    const rootEdit = this._edit && (this._edit.mode === 'create-page' || this._edit.mode === 'create-folder') && this._edit.parent === ''

    return html`
      <div class="qs-tree ${this._moveSource ? 'is-move-mode' : ''}">
        <div class="qs-explorer-head">
          <span class="qs-explorer-title">Explorer</span>
          <span class="qs-explorer-count">${pages.length}</span>
        </div>
        <label class="qs-tree-filter">
          ${icon('search', { size: 13, className: 'qs-tree-search-icon' })}
          <input
            type="search"
            placeholder="Filter pages"
            .value=${this._filter}
            @input=${(event) => { this._filter = event.target.value; this.requestUpdate() }}
            @keydown=${(event) => this.onFilterKeyDown(event)}
          />
        </label>
        ${this._moveSource ? html`<div class="qs-tree-hint">${icon('move', { size: 13 })} Move <strong>${this._moveSource}</strong> → folder · Esc cancel</div>` : nothing}
        <div
          class="qs-tree-body ${this._dropTarget === '' ? 'is-drop-target' : ''}"
          role="tree"
          aria-label="Pages"
          tabindex="0"
          @keydown=${(event) => this.onKeyDown(event)}
          @click=${(event) => this.onRootClick(event)}
          @contextmenu=${(event) => this.openRootMenu(event)}
          @dragover=${(event) => this.onRootDragOver(event)}
          @drop=${(event) => this.onRootDrop(event)}
        >
          ${rootEdit ? this.inputRow(0, this._edit.mode === 'create-folder' ? 'folder-plus' : 'file-plus') : nothing}
          ${filtered
            ? filtered.map((node) => this.pageRow(node, 0))
            : tree.map((node) => this.nodeRow(node, 0))}
          ${pages.length === 0 && !hasVisibleTree && !this._edit ? html`<p class="qs-muted">No pages yet. Press N for a new page.</p>` : nothing}
        </div>
      </div>
    `
  }
}
customElements.define('qs-explorer', QsExplorer)
