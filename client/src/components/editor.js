import { html } from 'lit'
import { EditorState, Transaction } from '@codemirror/state'
import { EditorView, drawSelection, dropCursor, highlightActiveLine, highlightActiveLineGutter, keymap, lineNumbers } from '@codemirror/view'
import { defaultKeymap, history, historyKeymap } from '@codemirror/commands'
import { HighlightStyle, bracketMatching, foldGutter, foldKeymap, indentOnInput, syntaxHighlighting } from '@codemirror/language'
import { markdown } from '@codemirror/lang-markdown'
import { tags } from '@lezer/highlight'
import { QSElement } from '../base.js'
import { registerType } from '../registry.js'
import { ednFenceHighlighting, ednRainbowBrackets, headingFoldService } from '../edn-editor.js'

const markdownHighlight = HighlightStyle.define([
  { tag: [tags.heading1, tags.heading2, tags.heading3], color: 'var(--color-base-content)', fontWeight: '650' },
  { tag: tags.heading, color: 'var(--color-base-content)', fontWeight: '600' },
  { tag: tags.strong, fontWeight: '650' },
  { tag: tags.emphasis, fontStyle: 'italic' },
  { tag: tags.link, color: 'var(--color-primary)' },
  { tag: tags.url, color: 'var(--color-primary)', textDecoration: 'underline' },
  { tag: tags.monospace, color: 'var(--color-secondary)' },
  { tag: tags.keyword, color: 'var(--color-primary)' },
  { tag: tags.string, color: 'var(--color-success)' },
  { tag: tags.number, color: 'var(--color-warning)' },
  { tag: [tags.bool, tags.null], color: 'var(--color-secondary)' },
  { tag: tags.comment, color: 'var(--color-base-content)', opacity: 0.45, fontStyle: 'italic' },
  { tag: tags.bracket, color: 'var(--color-base-content)', opacity: 0.72 },
  { tag: tags.operator, color: 'var(--color-secondary)' },
  { tag: tags.meta, color: 'var(--color-info)' },
  { tag: tags.variableName, color: 'var(--color-base-content)' },
  { tag: tags.quote, color: 'var(--color-base-content)', opacity: 0.75 },
  { tag: tags.list, color: 'var(--color-primary)' },
  { tag: tags.strikethrough, textDecoration: 'line-through' },
  { tag: tags.processingInstruction, color: 'var(--color-base-content)', opacity: 0.45 },
])

const editorTheme = EditorView.theme({
  '&': {
    height: '100%',
    backgroundColor: 'var(--color-base-100)',
    color: 'var(--color-base-content)',
  },
  '&.cm-focused': { outline: 'none' },
  '.cm-scroller': {
    fontFamily: 'var(--font-mono, ui-monospace, SFMono-Regular, Menlo, monospace)',
    fontSize: '14px',
    lineHeight: '1.7',
  },
  '.cm-content': { padding: '20px 0 96px', maxWidth: '920px', margin: '0 auto' },
  '.cm-line': { padding: '0 20px' },
  '.cm-gutters': {
    backgroundColor: 'var(--color-base-100)',
    color: 'var(--color-base-content)',
    border: 'none',
    opacity: '0.4',
  },
  '.cm-activeLine': { backgroundColor: 'color-mix(in oklab, var(--color-base-200) 65%, transparent)' },
  '.cm-activeLineGutter': { backgroundColor: 'transparent' },
  '.cm-cursor': { borderLeftColor: 'var(--color-primary)' },
  '.cm-selectionBackground, &.cm-focused .cm-selectionBackground': {
    backgroundColor: 'color-mix(in oklab, var(--color-primary) 26%, transparent)',
  },
})

/** `:view/texteditor` — CodeMirror 6 editor. */
export class QsTextEditor extends QSElement {
  constructor () {
    super()
    this._view = null
    this._lastPath = null
  }

  connectedCallback () {
    super.connectedCallback()
    this.setAttribute('data-qs-scope', 'view')
    this.setAttribute('data-qs-id', this.item?.id ?? 'texteditor')
  }

  firstUpdated () {
    this._createEditor()
  }

  _extensions () {
    const config = this.store?.state?.workbench?.config?.texteditor ?? {}
    const extensions = []
    if (config['line-numbers'] !== false) {
      extensions.push(lineNumbers(), highlightActiveLineGutter(), foldGutter())
    }
    extensions.push(
      highlightActiveLine(),
      history(),
      drawSelection(),
      dropCursor(),
      bracketMatching(),
      indentOnInput(),
      markdown(),
      headingFoldService,
      ednFenceHighlighting,
      ednRainbowBrackets,
      syntaxHighlighting(markdownHighlight),
      editorTheme,
      keymap.of([...defaultKeymap, ...historyKeymap, ...foldKeymap]),
      EditorView.updateListener.of((update) => {
        if (!update.docChanged) return
        this.store?.setText(update.state.doc.toString())
      }),
    )
    if (config.wrapping !== false) extensions.push(EditorView.lineWrapping)
    return extensions
  }

  _createEditor () {
    const host = this.querySelector('.qs-editor-host')
    if (!host) return
    this._lastPath = this.store?.state.currentPath ?? null
    this._view = new EditorView({
      parent: host,
      state: EditorState.create({
        doc: this.store?.state.text ?? '',
        extensions: this._extensions(),
      }),
    })
  }

  updated (changed) {
    super.updated(changed)
    if (!this._view) return
    const state = this.store?.state
    const path = state?.currentPath ?? null
    const text = state?.text ?? ''
    if (path !== this._lastPath) {
      // Page switches create a fresh state so undo never restores the previous page.
      this._lastPath = path
      this._view.setState(EditorState.create({ doc: text, extensions: this._extensions() }))
      return
    }
    if (this._view.state.doc.toString() !== text) {
      this._view.dispatch({
        changes: { from: 0, to: this._view.state.doc.length, insert: text },
        annotations: Transaction.addToHistory.of(false),
      })
    }
  }

  disconnectedCallback () {
    this._view?.destroy()
    this._view = null
    super.disconnectedCallback()
  }

  render () {
    return html`<div class="qs-editor-host"></div>`
  }
}
customElements.define('qs-texteditor', QsTextEditor)
registerType('view/texteditor', 'qs-texteditor')
