import { html, nothing } from 'lit'
import { QSElement } from '../base.js'
import { registerType } from '../registry.js'
import { icon } from '../icons.js'

function dirname (path) {
  const index = path.lastIndexOf('/')
  return index === -1 ? '' : path.slice(0, index)
}

/** `:view/editor-group` — editor tabs, breadcrumbs and the Markdown editor. */
export class QsEditorGroup extends QSElement {
  get pages () {
    return this.store?.state?.pages ?? []
  }

  navigate (path) {
    this.dispatchEvent(new CustomEvent('qs-command', {
      bubbles: true,
      detail: {
        command: 'navigation/open-page',
        args: { space: this.store?.state?.space, path },
      },
    }))
  }

  step (delta) {
    const state = this.store?.state
    const pages = this.pages
    const index = pages.indexOf(state?.currentPath)
    if (index === -1) return
    const path = pages[index + delta]
    if (path) this.navigate(path)
  }

  breadcrumbs (path) {
    const parts = path.split('/')
    const items = []
    let current = ''
    for (let index = 0; index < parts.length; index += 1) {
      current = current ? `${current}/${parts[index]}` : parts[index]
      items.push({ label: parts[index], path: current, last: index === parts.length - 1 })
    }
    return items
  }

  render () {
    const state = this.store?.state
    const path = state?.currentPath
    const crumbs = path ? this.breadcrumbs(path) : []
    return html`
      <section class="qs-editor-group">
        <header class="qs-editor-tabs">
          ${path
            ? html`<div class="qs-editor-tab is-active" title=${path}>
                ${icon('file-text', { size: 13 })}<span>${path.split('/').pop()}</span>
                ${state?.dirty ? html`<span class="qs-editor-dirty" title="Unsaved">●</span>` : nothing}
              </div>`
            : html`<div class="qs-editor-tab is-empty">No page</div>`}
          <div class="qs-editor-tab-actions">
            <button type="button" title="Previous page" @click=${() => this.step(-1)}>${icon('chevron-left', { size: 14 })}</button>
            <button type="button" title="Next page" @click=${() => this.step(1)}>${icon('chevron-right', { size: 14 })}</button>
          </div>
        </header>
        <nav class="qs-editor-breadcrumbs" aria-label="Breadcrumbs">
          <span class="qs-breadcrumb-root">${state?.space ?? ''}</span>
          ${crumbs.map((crumb) => html`
            <span class="qs-breadcrumb-sep">/</span>
            ${crumb.last
              ? html`<span class="qs-breadcrumb is-current">${crumb.label}</span>`
              : html`<span class="qs-breadcrumb">${crumb.label}</span>`}
          `)}
        </nav>
        <div class="qs-editor-viewport">
          <qs-texteditor .item=${this.item} .store=${this.store}></qs-texteditor>
        </div>
      </section>
    `
  }
}
customElements.define('qs-editor-group', QsEditorGroup)
registerType('view/editor-group', 'qs-editor-group')
