import React, { useEffect, useRef } from 'react'
import { Compartment, EditorState } from '@codemirror/state'
import { EditorView, drawSelection, dropCursor, highlightActiveLine, highlightActiveLineGutter, keymap, lineNumbers } from '@codemirror/view'
import { defaultKeymap, history, historyKeymap } from '@codemirror/commands'
import { HighlightStyle, bracketMatching, indentOnInput, syntaxHighlighting } from '@codemirror/language'
import { markdown } from '@codemirror/lang-markdown'
import { tags } from '@lezer/highlight'

/** Markdown syntax colors by semantic token, not literal values. */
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

function themeExtension (theme) {
  return EditorView.theme(
    {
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
      '.cm-content': { padding: '20px 0 96px', maxWidth: '880px', margin: '0 auto' },
      '.cm-line': { padding: '0 16px' },
      '.cm-gutters': {
        backgroundColor: 'var(--color-base-100)',
        color: 'var(--color-base-content)',
        border: 'none',
        opacity: '0.4',
      },
      '.cm-activeLine': {
        backgroundColor: 'color-mix(in oklab, var(--color-base-200) 65%, transparent)',
      },
      '.cm-activeLineGutter': { backgroundColor: 'transparent' },
      '.cm-cursor': { borderLeftColor: 'var(--color-primary)' },
      '.cm-selectionBackground, &.cm-focused .cm-selectionBackground': {
        backgroundColor: 'color-mix(in oklab, var(--color-primary) 26%, transparent)',
      },
      '.cm-placeholder': { color: 'var(--color-base-content)', opacity: '0.35' },
    },
    { dark: theme === 'dark' },
  )
}

/** CodeMirror 6 host. The editor owns transient state; text flows out as data. */
export function EditorPane ({ value, onChange, onSave, theme }) {
  const hostRef = useRef(null)
  const viewRef = useRef(null)
  const themeCompartment = useRef(new Compartment())
  const onChangeRef = useRef(onChange)
  const onSaveRef = useRef(onSave)

  useEffect(() => { onChangeRef.current = onChange }, [onChange])
  useEffect(() => { onSaveRef.current = onSave }, [onSave])

  useEffect(() => {
    const view = new EditorView({
      parent: hostRef.current,
      state: EditorState.create({
        doc: value ?? '',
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
          themeCompartment.current.of(themeExtension(theme)),
          keymap.of([
            {
              key: 'Mod-s',
              preventDefault: true,
              run: () => {
                onSaveRef.current?.()
                return true
              },
            },
            ...defaultKeymap,
            ...historyKeymap,
          ]),
          EditorView.updateListener.of((update) => {
            if (update.docChanged) onChangeRef.current?.(update.state.doc.toString())
          }),
        ],
      }),
    })
    viewRef.current = view
    return () => {
      view.destroy()
      viewRef.current = null
    }
    // The view is created once; value updates flow through the effect below.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  useEffect(() => {
    const view = viewRef.current
    if (!view) return
    const current = view.state.doc.toString()
    if (current !== (value ?? '')) {
      view.dispatch({ changes: { from: 0, to: current.length, insert: value ?? '' } })
    }
  }, [value])

  useEffect(() => {
    const view = viewRef.current
    if (!view) return
    view.dispatch({ effects: themeCompartment.current.reconfigure(themeExtension(theme)) })
  }, [theme])

  return <div ref={hostRef} className="h-full min-h-0" />
}
