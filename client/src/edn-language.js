import { HighlightStyle } from '@codemirror/language'
import { clojureLanguage } from '@codincod/codemirror-lang-clojure'
import { tags } from '@lezer/highlight'

const EDN_FENCES = new Set(['edn', 'clojure', 'clj', 'cljc', 'cljs'])

/**
 * The shared Clojure/EDN reader covers EDN, Clojure, ClojureScript and .cljc.
 * It is a Lezer language rather than a hand-written stream tokenizer.
 */
export const ednLanguage = clojureLanguage

export const ednHighlightStyle = HighlightStyle.define([
  { tag: tags.keyword, color: 'var(--color-primary)' },
  { tag: [tags.atom, tags.bool, tags.null], color: 'var(--color-secondary)' },
  { tag: [tags.string, tags.special(tags.string)], color: 'var(--color-success)' },
  { tag: [tags.number, tags.integer, tags.float], color: 'var(--color-warning)' },
  { tag: [tags.comment, tags.lineComment, tags.blockComment], color: 'var(--color-base-content)', opacity: 0.45, fontStyle: 'italic' },
  { tag: [tags.bracket, tags.paren, tags.brace, tags.squareBracket], color: 'var(--color-base-content)', opacity: 0.55 },
  { tag: tags.definition(tags.variableName), color: 'var(--color-primary)' },
  { tag: [tags.variableName, tags.propertyName], color: 'var(--color-base-content)' },
  { tag: tags.namespace, color: 'var(--color-secondary)' },
  { tag: tags.tagName, color: 'var(--color-info)' },
  { tag: tags.processingInstruction, color: 'var(--color-base-content)', opacity: 0.5 },
])

/** Resolve a Markdown fence info string (e.g. ```edn) to Clojure/EDN. */
export function ednCodeLanguage (info) {
  const name = String(info ?? '').trim().split(/\s+/)[0]?.toLowerCase()
  return EDN_FENCES.has(name) ? ednLanguage : null
}
