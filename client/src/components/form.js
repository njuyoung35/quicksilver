import { html, nothing } from 'lit'
import { QSElement } from '../base.js'
import { registerType } from '../registry.js'
import { icon } from '../icons.js'

/** `:form/command` — schema-driven modal for required command arguments. */
export class QsCommandForm extends QSElement {
  static properties = {
    state: { attribute: false },
  }

  constructor () {
    super()
    this._values = {}
    this._error = ''
  }

  connectedCallback () {
    super.connectedCallback()
    this._syncValues()
  }

  updated (changed) {
    super.updated(changed)
    if (changed.has('state')) {
      this._syncValues()
      this.updateComplete.then(() => this.querySelector('input, select, textarea')?.focus())
    }
  }

  _syncValues () {
    this._values = { ...(this.state?.values ?? {}) }
    this._error = ''
  }

  fieldValue (field) {
    return this._values[field.name] ?? field.value ?? ''
  }

  setField (field, value) {
    this._values = { ...this._values, [field.name]: value }
    this.requestUpdate()
  }

  folderOptions () {
    const state = this.store?.state ?? {}
    return [{ value: '', label: 'space root' }, ...(state.folders ?? []).map((path) => ({ value: path, label: path }))]
  }

  fileOptions () {
    const state = this.store?.state ?? {}
    return [...new Set([...(state.folders ?? []), ...(state.pages ?? [])])]
      .sort()
      .map((path) => ({ value: path, label: path }))
  }

  selectValue (event) {
    return event.target.value
  }

  validate () {
    for (const field of this.state?.fields ?? []) {
      const value = this._values[field.name]
      if (field.required && (value === undefined || value === null || (field.nonEmpty && String(value).trim() === ''))) {
        return `${field.label} is required`
      }
      if (field.widget === 'confirm' && value !== true) return 'Confirmation is required'
    }
    return ''
  }

  submit () {
    const error = this.validate()
    if (error) {
      this._error = error
      this.requestUpdate()
      return
    }
    this.dispatchEvent(new CustomEvent('qs-form-submit', {
      bubbles: true,
      composed: true,
      detail: { command: this.state.commandId, args: { ...this._values } },
    }))
  }

  cancel () {
    this.dispatchEvent(new CustomEvent('qs-form-cancel', { bubbles: true, composed: true }))
  }

  onKeyDown (event) {
    if (event.key === 'Escape') {
      event.preventDefault()
      event.stopPropagation()
      this.cancel()
    } else if (event.key === 'Enter' && !event.target.matches?.('textarea')) {
      event.preventDefault()
      this.submit()
    }
  }

  field (field) {
    const value = this.fieldValue(field)
    const common = `data-field="${field.name}"`
    if (field.widget === 'confirm') {
      return html`
        <label class="qs-form-check">
          <input type="checkbox" .checked=${value === true} @change=${(event) => this.setField(field, event.target.checked)}>
          <span>${field.label}</span>
        </label>
      `
    }
    if (field.widget === 'folder-picker') {
      return html`
        <label class="qs-form-row">
          <span>${field.label}</span>
          <select .value=${value} @change=${(event) => this.setField(field, event.target.value)}>
            ${this.folderOptions().map((option) => html`<option value=${option.value} ?selected=${option.value === value}>${option.label}</option>`)}
          </select>
        </label>
      `
    }
    if (field.widget === 'file-picker' || field.widget === 'path') {
      return html`
        <label class="qs-form-row">
          <span>${field.label}</span>
          <select .value=${value} @change=${(event) => this.setField(field, event.target.value)}>
            ${this.fileOptions().map((option) => html`<option value=${option.value} ?selected=${option.value === value}>${option.label}</option>`)}
          </select>
        </label>
      `
    }
    if (field.widget === 'select') {
      return html`
        <label class="qs-form-row">
          <span>${field.label}</span>
          <select .value=${value} @change=${(event) => this.setField(field, event.target.value)}>
            ${(field.options ?? []).map((option) => html`<option value=${option.value ?? option} ?selected=${(option.value ?? option) === value}>${option.label ?? option}</option>`)}
          </select>
        </label>
      `
    }
    return html`
      <label class="qs-form-row">
        <span>${field.label}</span>
        <input
          type="text"
          .value=${value}
          placeholder=${field.placeholder ?? ''}
          @input=${(event) => this.setField(field, event.target.value)}
        >
      </label>
    `
  }

  render () {
    const state = this.state
    if (!state) return nothing
    return html`
      <div class="qs-form-backdrop" @click=${() => this.cancel()}>
        <section class="qs-command-form" role="dialog" aria-modal="true" aria-label=${state.title ?? 'Command arguments'} @click=${(event) => event.stopPropagation()} @keydown=${(event) => this.onKeyDown(event)}>
          <header class="qs-form-head">
            <span>${icon('command', { size: 15 })}</span>
            <strong>${state.title ?? 'Command arguments'}</strong>
            <button type="button" class="qs-form-close" aria-label="Cancel" @click=${() => this.cancel()}>${icon('x', { size: 14 })}</button>
          </header>
          <div class="qs-form-body">
            ${(state.fields ?? []).map((field) => this.field(field))}
            ${this._error ? html`<p class="qs-form-error">${this._error}</p>` : nothing}
          </div>
          <footer class="qs-form-actions">
            <button type="button" @click=${() => this.cancel()}>Cancel</button>
            <button type="button" class="qs-form-submit" @click=${() => this.submit()}>${state.submit ?? 'Run'}</button>
          </footer>
        </section>
      </div>
    `
  }
}
customElements.define('qs-command-form', QsCommandForm)
registerType('form/command', 'qs-command-form')
