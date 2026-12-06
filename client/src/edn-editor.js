/**
 * EDN/Clojure editor features for Markdown code fences.
 *
 * - highlight.js's Clojure grammar (also covers EDN) produces the token colors.
 * - bracket colors follow the Calva/Spritz rainbow levels: red, orange, yellow,
 *   green, blue, purple, gray, then repeat.
 * - heading sections and fenced blocks are foldable through CodeMirror's fold
 *   service and gutter.
 */
import { foldService } from '@codemirror/language'
import { Decoration, EditorView } from '@codemirror/view'
import hljs from 'highlight.js/lib/core'
import clojure from 'highlight.js/lib/languages/clojure'

hljs.registerLanguage('clojure', clojure)

const EDN_FENCES = new Set(['edn', 'clojure', 'clj', 'cljc', 'cljs'])
const OPEN_FENCE = /^\s*(`{3,}|~{3,})\s*([^\s`]*)?/
const CLOSE_FENCE = /^\s*(`{3,}|~{3,})\s*$/
const HEADING = /^(#{1,6})\s+\S/
const BRACKET_LEVELS = 7

function blocks (state) {
  const output = []
  let open = null
  for (let number = 1; number <= state.doc.lines; number += 1) {
    const line = state.doc.line(number)
    if (!open) {
      const match = OPEN_FENCE.exec(line.text)
      if (match && EDN_FENCES.has(String(match[2] || '').toLowerCase())) {
        open = { line, fence: match[1] }
      }
      continue
    }
    if (CLOSE_FENCE.test(line.text)) {
      const from = open.line.to + 1
      const to = line.from > from ? line.from - 1 : from
      if (to > from) output.push({ open: open.line, close: line, from, to })
      open = null
    }
  }
  if (open && state.doc.length > open.line.to + 1) {
    output.push({ open: open.line, close: null, from: open.line.to + 1, to: state.doc.length })
  }
  return output
}

export function debugBlocks (state) { return blocks(state) }

export function debugTokenRanges (state) { return tokenRanges(state) }
export function debugBracketRanges (state) { return bracketRanges(state) }

function tokenDecorations (state, from, code) {
  const decorations = []
  let html
  try {
    html = hljs.highlight(code, { language: 'clojure', ignoreIllegals: true }).value
  } catch {
    return decorations
  }
  const container = document.createElement('div')
  container.innerHTML = html
  let offset = 0
  const walk = (node, token) => {
    if (node.nodeType === 3) {
      const length = node.textContent.length
      if (length > 0 && token) {
        decorations.push(Decoration.mark({ class: `qs-hljs-${token}` }).range(from + offset, from + offset + length))
      }
      offset += length
      return
    }
    if (node.nodeType !== 1) return
    const own = [...node.classList].find((name) => name.startsWith('hljs-'))
    const next = own ? own.slice(5) : token
    for (const child of node.childNodes) walk(child, next)
  }
  for (const child of container.childNodes) walk(child, null)
  if (offset !== code.length) return []
  return decorations
}

function tokenRanges (state) {
  return blocks(state).flatMap((block) => tokenDecorations(state, block.from, state.doc.sliceString(block.from, block.to)))
}

function bracketRanges (state) {
  const decorations = []
  for (const block of blocks(state)) {
    const code = state.doc.sliceString(block.from, block.to)
    let level = 0
    let mode = 'code'
    for (let index = 0; index < code.length; index += 1) {
      const char = code[index]
      if (mode === 'comment') {
        if (char === '\n') mode = 'code'
        continue
      }
      if (mode === 'string') {
        if (char === '\\') index += 1
        else if (char === '"') mode = 'code'
        continue
      }
      if (char === ';') { mode = 'comment'; continue }
      if (char === '"') { mode = 'string'; continue }
      if (char === '\\') { index += 1; continue }
      if (char === '(' || char === '[' || char === '{') {
        level += 1
        const color = ((level - 1) % BRACKET_LEVELS) + 1
        decorations.push(Decoration.mark({ class: `qs-rainbow-${color}` }).range(block.from + index, block.from + index + 1))
      } else if (char === ')' || char === ']' || char === '}') {
        if (level > 0) {
          const color = ((level - 1) % BRACKET_LEVELS) + 1
          decorations.push(Decoration.mark({ class: `qs-rainbow-${color}` }).range(block.from + index, block.from + index + 1))
          level -= 1
        }
      }
    }
  }
  return decorations
}

function rangeSet (state, decorations) {
  decorations.sort((a, b) => a.from - b.from || a.to - b.to)
  return Decoration.set(decorations, true)
}

export const ednFenceHighlighting = EditorView.decorations.compute(['doc'], (state) => rangeSet(state, tokenRanges(state)))
export const ednRainbowBrackets = EditorView.decorations.compute(['doc'], (state) => rangeSet(state, bracketRanges(state)))

function nextHeading (state, fromLine, level) {
  for (let number = fromLine + 1; number <= state.doc.lines; number += 1) {
    const line = state.doc.line(number)
    const match = HEADING.exec(line.text)
    if (match && match[1].length <= level) return line
  }
  return null
}

export const headingFoldService = foldService.of((state, lineStart) => {
  const line = state.doc.lineAt(lineStart)
  const heading = HEADING.exec(line.text)
  if (heading) {
    const next = nextHeading(state, line.number, heading[1].length)
    const to = next ? next.from - 1 : state.doc.length
    return to > line.to ? { from: line.to, to } : null
  }
  const fence = OPEN_FENCE.exec(line.text)
  if (fence && EDN_FENCES.has(String(fence[2] || '').toLowerCase())) {
    for (let number = line.number + 1; number <= state.doc.lines; number += 1) {
      const candidate = state.doc.line(number)
      if (CLOSE_FENCE.test(candidate.text)) {
        const to = candidate.from - 1
        return to > line.to ? { from: line.to, to } : null
      }
    }
  }
  return null
})
