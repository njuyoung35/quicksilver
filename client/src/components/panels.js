import { html, nothing } from 'lit'
import { QSElement } from '../base.js'
import { registerType } from '../registry.js'

function card (label, value, detail) {
  return html`
    <div class="qs-stat">
      <div class="qs-stat-label">${label}</div>
      <div class="qs-stat-value">${value}</div>
      ${detail ? html`<div class="qs-stat-detail">${detail}</div>` : null}
    </div>
  `
}

/** `:view/overview` — bhs(Dock) Overview tab. */
export class QsViewOverview extends QSElement {
  render () {
    const overview = this.store?.state.overview
    if (!overview) return html`<p class="qs-muted">Loading overview…</p>`
    const tasks = overview.tasks ?? { open: 0, done: 0 }
    const tags = overview.tags ?? []
    return html`
      <div class="qs-overview">
        <div class="qs-stat-grid">
          ${card('Pages', overview.pages ?? 0, `space ${overview.space ?? ''}`)}
          ${card('Tasks', tasks.open + tasks.done, `${tasks.open} open · ${tasks.done} done`)}
          ${card('Links', overview.links ?? 0, 'wiki links')}
          ${card('Tags', tags.length, 'in use')}
        </div>
        ${tags.length > 0
          ? html`<div class="qs-tags">${tags.map((tag) => html`<span class="badge badge-ghost badge-sm">#${tag.tag} <b class="ml-1 opacity-60">${tag.count}</b></span>`)}</div>`
          : nothing}
      </div>
    `
  }
}
customElements.define('qs-view-overview', QsViewOverview)

/** `:view/console` — bhs(Dock) Console tab. */
export class QsViewConsole extends QSElement {
  render () {
    const logs = this.store?.state.logs ?? []
    if (logs.length === 0) return html`<p class="qs-muted">No activity yet.</p>`
    return html`
      <ul class="qs-console">
        ${logs.map((entry) => html`
          <li class="qs-console-line">
            <span class="qs-console-time">${entry.at}</span>
            <span class=${entry.level === 'error' ? 'text-error' : ''}>${entry.message}</span>
          </li>
        `)}
      </ul>
    `
  }
}
customElements.define('qs-view-console', QsViewConsole)

/** `:statusbar/space` */
export class QsStatusbarSpace extends QSElement {
  render () {
    return html`<span class="qs-status-item">${this.store?.state.space ?? '—'}</span>`
  }
}
customElements.define('qs-statusbar-space', QsStatusbarSpace)

/** `:statusbar/save-state` */
export class QsStatusbarSaveState extends QSElement {
  render () {
    const state = this.store?.state
    if (state?.dirty) return html`<span class="qs-status-item qs-unsaved">unsaved</span>`
    if (state?.savedAt) {
      const time = new Date(state.savedAt).toLocaleTimeString('ko-KR', { hour12: false })
      return html`<span class="qs-status-item">saved ${time}</span>`
    }
    return nothing
  }
}
customElements.define('qs-statusbar-save-state', QsStatusbarSaveState)
registerType('view/overview', 'qs-view-overview')
registerType('view/console', 'qs-view-console')
registerType('statusbar/space', 'qs-statusbar-space')
registerType('statusbar/save-state', 'qs-statusbar-save-state')
