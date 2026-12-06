import { html } from 'lit'
import { QSElement } from '../base.js'
import { registerType } from '../registry.js'
import { icon } from '../icons.js'

const WEEKDAYS = ['S', 'M', 'T', 'W', 'T', 'F', 'S']
const DATE_IN_PATH = /(?:^|\/)(\d{4})-(\d{2})-(\d{2})(?:[^/]*)$/

function monthStart (date) {
  return new Date(date.getFullYear(), date.getMonth(), 1)
}

/** `:view/calendar` — date-named pages in the primary sidebar. */
export class QsCalendarView extends QSElement {
  constructor () {
    super()
    this._month = monthStart(new Date())
  }

  get datedPages () {
    const map = new Map()
    for (const path of this.store?.state?.pages ?? []) {
      const match = DATE_IN_PATH.exec(path)
      if (match) map.set(`${match[1]}-${match[2]}-${match[3]}`, path)
    }
    return map
  }

  moveMonth (delta) {
    this._month = new Date(this._month.getFullYear(), this._month.getMonth() + delta, 1)
    this.requestUpdate()
  }

  open (path) {
    if (!path) return
    this.dispatchEvent(new CustomEvent('qs-command', {
      bubbles: true,
      detail: {
        command: 'navigation/open-page',
        args: { space: this.store?.state?.space, path },
      },
    }))
  }

  render () {
    const month = this._month
    const first = monthStart(month)
    const days = new Date(month.getFullYear(), month.getMonth() + 1, 0).getDate()
    const offset = first.getDay()
    const dated = this.datedPages
    const today = new Date()
    const cells = []
    for (let i = 0; i < offset; i += 1) cells.push(null)
    for (let day = 1; day <= days; day += 1) cells.push(day)
    return html`
      <div class="qs-calendar">
        <div class="qs-explorer-head">
          <span class="qs-explorer-title">Calendar</span>
          <span class="qs-explorer-count">${dated.size}</span>
        </div>
        <div class="qs-calendar-nav">
          <button type="button" title="Previous month" @click=${() => this.moveMonth(-1)}>${icon('chevron-right', { size: 13, className: 'qs-icon is-flipped' })}</button>
          <strong>${month.toLocaleDateString('en-US', { month: 'long', year: 'numeric' })}</strong>
          <button type="button" title="Next month" @click=${() => this.moveMonth(1)}>${icon('chevron-right', { size: 13 })}</button>
        </div>
        <div class="qs-calendar-week">${WEEKDAYS.map((day) => html`<span>${day}</span>`)}</div>
        <div class="qs-calendar-grid">
          ${cells.map((day) => {
            if (day === null) return html`<span class="qs-calendar-day is-empty"></span>`
            const key = `${month.getFullYear()}-${String(month.getMonth() + 1).padStart(2, '0')}-${String(day).padStart(2, '0')}`
            const path = dated.get(key)
            const isToday = today.getFullYear() === month.getFullYear() &&
              today.getMonth() === month.getMonth() && today.getDate() === day
            return html`<button
              type="button"
              class="qs-calendar-day ${isToday ? 'is-today' : ''} ${path ? 'has-page' : ''}"
              title=${path ?? key}
              ?disabled=${!path}
              @click=${() => this.open(path)}
            >${day}${path ? html`<i></i>` : null}</button>`
          })}
        </div>
        <p class="qs-calendar-hint">Pages named YYYY-MM-DD appear as dates.</p>
      </div>
    `
  }
}
customElements.define('qs-calendar-view', QsCalendarView)
registerType('view/calendar', 'qs-calendar-view')
