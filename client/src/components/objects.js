import { html, nothing } from 'lit'
import { QSElement } from '../base.js'
import { registerType } from '../registry.js'
import { icon } from '../icons.js'

function timeLabel (value) {
  if (!value) return ''
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return String(value)
  return date.toLocaleString('ko-KR', {
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false,
  })
}

function refKey (ref) {
  return Array.isArray(ref) ? ref.join('/') : String(ref ?? '')
}

/** `:objects/inbox` — time-anchored entries with @mentions and #tags. */
export class QsObjectsInbox extends QSElement {
  static properties = {
    item: { attribute: false },
  }

  constructor () {
    super()
    this._text = ''
    this._refersTo = ''
  }

  firstUpdated () {
    if (!this.store?.state?.objects) {
      this.dispatchEvent(new CustomEvent('qs-command', {
        bubbles: true,
        detail: { command: 'objects/refresh', args: {} },
      }))
    }
  }

  capture () {
    const text = this._text.trim()
    if (!text) return
    this.dispatchEvent(new CustomEvent('qs-command', {
      bubbles: true,
      detail: {
        command: 'objects/capture',
        args: {
          text,
          'refers-to': this._refersTo.trim() || undefined,
          'recorded-at': new Date().toISOString(),
        },
      },
    }))
    this._text = ''
    this._refersTo = ''
    this.requestUpdate()
  }

  refresh () {
    this.dispatchEvent(new CustomEvent('qs-command', {
      bubbles: true,
      detail: { command: 'objects/refresh', args: {} },
    }))
  }

  onKeyDown (event) {
    if (event.key !== 'Enter' || event.shiftKey) return
    event.preventDefault()
    this.capture()
  }

  mentionChip (mention) {
    const sigil = mention.kind === 'tag' ? '#' : '@'
    const target = mention.target ? refKey(mention.target) : null
    return html`
      <span
        class="qs-objects-mention ${mention.status === 'aspiring' ? 'is-aspiring' : ''}"
        title=${target ? `${sigil}${mention.handle} → ${target}` : `${sigil}${mention.handle} (unresolved)`}
      >${sigil}${mention.handle}</span>
    `
  }

  entryRow (entry) {
    const mentions = entry.mentions ?? []
    const backlinks = this.store?.state?.objects?.backlinks?.[refKey(entry.ref)] ?? []
    const tags = entry.tags ?? []
    return html`
      <li class="qs-objects-entry" data-object-id=${entry.id ?? ''}>
        <div class="qs-objects-entry-head">
          <time class="qs-objects-time">${timeLabel(entry['recorded-at'])}</time>
          <span class="qs-objects-client">${entry['recorded-by'] ?? 'client'}</span>
          ${entry['recorded-zone'] ? html`<span class="qs-objects-zone">${entry['recorded-zone']}</span>` : nothing}
          ${entry['refers-to'] ? html`<span class="qs-objects-refers">→ ${entry['refers-to']}</span>` : nothing}
          ${backlinks.length > 0 ? html`<span class="qs-objects-backlinks" title="Incoming mentions">${backlinks.length} link${backlinks.length === 1 ? '' : 's'}</span>` : nothing}
        </div>
        <p class="qs-objects-text">${entry.text}</p>
        ${mentions.length > 0 || tags.length > 0
          ? html`<div class="qs-objects-mentions">${mentions.map((mention) => this.mentionChip(mention))}</div>`
          : nothing}
      </li>
    `
  }

  pageContext (data) {
    const path = this.store?.state?.currentPath
    if (!path) return nothing
    const page = (data?.pages ?? []).find((candidate) => candidate.path === path)
    if (!page) return nothing
    const backlinks = data?.backlinks?.[refKey(page.ref)] ?? []
    const mentions = page.mentions ?? []
    return html`
      <div class="qs-objects-page-context">
        <div class="qs-objects-page-label">Current page · <code>${page.path}</code></div>
        <div class="qs-objects-page-body">
          ${mentions.length > 0 ? mentions.map((mention) => this.mentionChip(mention)) : html`<span class="qs-objects-page-empty">no @ / # references</span>`}
          ${backlinks.length > 0 ? html`<span class="qs-objects-page-backlinks">${backlinks.length} incoming</span>` : nothing}
        </div>
      </div>
    `
  }

  render () {
    const data = this.store?.state?.objects
    const entries = data?.entries ?? []
    const stats = data?.stats ?? {}
    return html`
      <section class="qs-objects">
        <header class="qs-objects-head">
          <div>
            <p class="qs-objects-kicker">Object index</p>
            <h2 class="qs-objects-title">Time</h2>
          </div>
          <div class="qs-objects-head-actions">
            <span class="qs-objects-stats">${stats.entries ?? entries.length} entries · ${stats.pages ?? 0} pages · ${stats.taxa ?? 0} taxa</span>
            <button type="button" class="qs-objects-refresh" title="Refresh index" aria-label="Refresh index" @click=${() => this.refresh()}>
              ${icon('refresh', { size: 14 })}
            </button>
          </div>
        </header>
        ${this.pageContext(data)}
        <div class="qs-objects-compose">
          <textarea
            class="qs-objects-input"
            rows="2"
            placeholder=${this.item?.placeholder ?? 'Write a time entry…  Use @handle and #tag'}
            .value=${this._text}
            @input=${(event) => { this._text = event.target.value; this.requestUpdate() }}
            @keydown=${(event) => this.onKeyDown(event)}
          ></textarea>
          <div class="qs-objects-compose-foot">
            <input
              class="qs-objects-refers"
              type="text"
              placeholder="refers to (optional)"
              .value=${this._refersTo}
              @input=${(event) => { this._refersTo = event.target.value; this.requestUpdate() }}
            >
            <span class="qs-objects-hint">@ mention · # tag · Enter capture</span>
            <button type="button" class="qs-objects-capture" @click=${() => this.capture()} ?disabled=${!this._text.trim()}>
              ${icon('plus', { size: 14 })} Capture
            </button>
          </div>
        </div>
        ${entries.length === 0
          ? html`<p class="qs-objects-empty">No entries yet. Write the first one above.</p>`
          : html`<ul class="qs-objects-list">${entries.map((entry) => this.entryRow(entry))}</ul>`}
      </section>
    `
  }
}

customElements.define('qs-objects-inbox', QsObjectsInbox)
registerType('objects/inbox', 'qs-objects-inbox')
