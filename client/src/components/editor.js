import { html } from 'lit'
import { EditorState } from '@codemirror/state'
import { EditorView, drawSelection, dropCursor, highlightActiveLine, highlightActiveLineGutter, keymap, lineNumbers } from '@codemirror/view'
import { defaultKeymap, history, historyKeymap } from '@codemirror/commands'
import { HighlightStyle, bracketMatching, indentOnInput, syntaxHighlighting } from '@codemirror/language'
import { markdown } from '@codemirror/lang-markdown'
import { tags } from '@lezer/highlight'
import { QSElement } from '../base.js'

const markdownHighlight = HighlightStyle.define([
  { tag: [tags.heading1, tags.heading2, tags.heading3], color: 'var(--color-base-content)', fontWeight: '650' },
  { tag: tags.heading, color: 'var(--color-base-content)', fontWeight: '600' },
  { tag: tags.strong, fontWeight: '650' },
  { tag: tags.emphasis, fontStyle: 'italic' },
  { tag: tags.link, color: 'var(--color-primary)' },
  { tag: tags.url, color: 'var(--color-primary)', textDecoration: 'underline' },
  { tag: tags.monospace, color: 'var(--color-secondary)' },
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
  }

  firstUpdated () {
    this._createEditor()
  }

  _createEditor () {
    const host = this.querySelector('.qs-editor-host')
    if (!host) return
    this._view = new EditorView({
      parent: host,
      state: EditorState.create({
        doc: this.store?.state.text ?? '',
        extensions: [
          lineNumbers(),
          highlightActiveLineGutter(),
          highlightActiveLine(),
          history(),
          drawSelection(),
          dropCursor(),
          bracketMatching(),
          indentOnInput(),
          EditorView.lineWrapping,
          markdown(),
          syntaxHighlighting(markdownHighlight),
          editorTheme,
          keymap.of([
            {
              key: 'Mod-s',
              preventDefault: true,
              run: () => {
                this.dispatchEvent(new CustomEvent('qs-command', {
                  bubbles: true,
                  detail: { command: 'page/save', args: {} },
                }))
                return true
              },
            },
            ...defaultKeymap,
            ...historyKeymap,
          ]),
          EditorView.updateListener.of((update) => {
            if (!update.docChanged) return
            this.store?.setText(update.state.doc.toString())
          }),
        ],
      }),
    })
  }

  updated (changed) {
    super.updated(changed)
    if (!this._view) return
    const text = this.store?.state.text ?? ''
    if (this._view.state.doc.toString() !== text) {
      this._view.dispatch({ changes: { from: 0, to: this._view.state.doc.length, insert: text } })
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
