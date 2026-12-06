import { html } from 'lit'
import { QSElement } from '../base.js'
import { registerType } from '../registry.js'
import { icon } from '../icons.js'

const ACTIVITIES = [
  { id: 'explorer', title: 'Explorer', icon: 'files' },
  { id: 'search', title: 'Search', icon: 'search' },
  { id: 'calendar', title: 'Calendar', icon: 'calendar' },
]

/** `:activity/bar` — lhs view container switcher. */
export class QsActivityBar extends QSElement {
  select (activity) {
    this.dispatchEvent(new CustomEvent('qs-activity', {
      bubbles: true,
      composed: true,
      detail: { activity },
    }))
  }

  render () {
    const active = this.store?.state?.activity ?? 'explorer'
    return html`
      <nav class="qs-activity" aria-label="Activity bar">
        <div class="qs-activity-main">
          ${ACTIVITIES.map((entry) => html`
            <button
              type="button"
              class="qs-activity-item ${active === entry.id ? 'is-active' : ''}"
              title=${entry.title}
              aria-label=${entry.title}
              aria-pressed=${active === entry.id ? 'true' : 'false'}
              @click=${() => this.select(entry.id)}
            >${icon(entry.icon, { size: 20 })}</button>
          `)}
        </div>
        <div class="qs-activity-bottom">
          <button
            type="button"
            class="qs-activity-item"
            title="Manage"
            aria-label="Manage"
            @click=${() => this.dispatchEvent(new CustomEvent('qs-command', {
              bubbles: true,
              detail: { command: 'palette/open', args: {} },
            }))}
          >${icon('settings', { size: 19 })}</button>
        </div>
      </nav>
    `
  }
}
customElements.define('qs-activity-bar', QsActivityBar)
registerType('activity/bar', 'qs-activity-bar')
