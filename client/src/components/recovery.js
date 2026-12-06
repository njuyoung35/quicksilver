import { html, nothing } from 'lit'
import { QSElement } from '../base.js'
import { parentDir } from '../command-args.js'
import { icon } from '../icons.js'

/** Page-recovery surface shown instead of the main editor for stale URLs. */
export class QsPageRecovery extends QSElement {
  static properties = { recovery: { attribute: false } }

  emit (action) {
    this.dispatchEvent(new CustomEvent('qs-recovery-action', {
      bubbles: true,
      composed: true,
      detail: { action },
    }))
  }

  render () {
    const recovery = this.recovery
    if (!recovery) return nothing
    const parent = parentDir(recovery.path)
    return html`
      <section class="qs-recovery">
        <div class="qs-recovery-card">
          <div class="qs-recovery-icon">${icon('alert-triangle', { size: 24 })}</div>
          <p class="qs-recovery-kicker">Recovery</p>
          <h1>Page not found</h1>
          <p class="qs-recovery-path"><code>${recovery.space}/${recovery.path}</code></p>
          <p class="qs-recovery-message">${recovery.message}</p>
          <p class="qs-recovery-hint">The URL points to a page that no longer exists. Choose another page, return to the space, or create the missing file.</p>
          <div class="qs-recovery-actions">
            <button type="button" data-command="navigation/switch-space" @click=${() => this.emit('space')}>${icon('home', { size: 14 })} Go to space</button>
            <button type="button" data-command="picker/open" @click=${() => this.emit('picker')}>${icon('search', { size: 14 })} Choose page</button>
            <button type="button" data-command="navigation/open-page" @click=${() => this.emit('retry')}>${icon('refresh', { size: 14 })} Retry</button>
            <button type="button" class="is-primary" data-command="file:new-file" @click=${() => this.emit('create')}>${icon('file-plus', { size: 14 })} Create page</button>
            <button type="button" class="is-quiet" @click=${() => this.emit('dismiss')}>Dismiss</button>
          </div>
          ${parent ? html`<p class="qs-recovery-parent">Parent folder: <code>${parent}</code></p>` : nothing}
        </div>
      </section>
    `
  }
}
customElements.define('qs-page-recovery', QsPageRecovery)
