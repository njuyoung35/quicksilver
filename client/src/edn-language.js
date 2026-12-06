import { StreamLanguage } from '@codemirror/language'

const EDN_FENCES = new Set(['edn', 'clojure', 'clj', 'cljc', 'cljs'])

function readString (stream, state) {
  while (!stream.eol()) {
    const ch = stream.next()
    if (ch === '\\') {
      if (!stream.eol()) stream.next()
      continue
    }
    if (ch === '"') {
      state.inString = false
      return 'string'
    }
  }
  state.inString = true
  return 'string'
}

/**
 * Small EDN/Clojure stream language for fenced code blocks.
 *
 * It covers the shapes that matter in an EDN page: comments, strings, chars,
 * keywords, symbols, numbers, booleans/nil, brackets, reader macros and
 * metadata markers. It is intentionally small; the Markdown page remains the
 * source of truth.
 */
export const ednLanguage = StreamLanguage.define({
  name: 'edn',
  startState: () => ({ inString: false }),
  token (stream, state) {
    if (state.inString) return readString(stream, state)
    if (stream.eatSpace()) return null

    const ch = stream.peek()

    if (ch === ',') {
      stream.next()
      return null
    }
    if (ch === ';') {
      stream.skipToEnd()
      return 'comment'
    }
    if (ch === '"') {
      stream.next()
      return readString(stream, state)
    }
    if (ch === '\\') {
      stream.next()
      stream.eatWhile(/\S/)
      return 'string'
    }
    if (ch === '(' || ch === ')' || ch === '[' || ch === ']' || ch === '{' || ch === '}') {
      stream.next()
      return 'bracket'
    }
    if (ch === '#') {
      stream.next()
      if (stream.peek() === '{' || stream.peek() === '(') {
        stream.next()
        return 'bracket'
      }
      if (stream.peek() === '"') {
        stream.next()
        return readString(stream, state)
      }
      if (stream.peek() === '_' || stream.peek() === '?' || stream.peek() === ':') {
        stream.next()
        return 'meta'
      }
      return 'meta'
    }
    if (ch === "'" || ch === '`' || ch === '@' || ch === '^' || ch === '~') {
      stream.next()
      if (ch === '~' && stream.peek() === '@') stream.next()
      return 'operator'
    }
    if (ch === ':') {
      stream.next()
      stream.eatWhile(/[^\s,[\]{}()";]/)
      return 'keyword'
    }
    if (stream.match(/^(?:true|false)(?=[\s,\[\]{}()";]|$)/)) return 'bool'
    if (stream.match(/^nil(?=[\s,\[\]{}()";]|$)/)) return 'null'
    if (stream.match(/^[+-]?(?:0[xX][0-9a-fA-F]+|\d+(?:\/\d+)?(?:\.\d+)?(?:[eE][+-]?\d+)?)(?:[NM])?/)) {
      return 'number'
    }
    if (stream.match(/[^\s,[\]{}()";]+/)) return 'variableName'
    return null
  },
})

/** Resolve a Markdown fence info string (e.g. ```edn) to the EDN language. */
export function ednCodeLanguage (info) {
  const name = String(info ?? '').trim().split(/\s+/)[0]?.toLowerCase()
  return EDN_FENCES.has(name) ? ednLanguage : null
}
