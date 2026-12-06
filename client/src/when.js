/**
 * A small, safe subset of VS Code when clauses. It intentionally does not use
 * eval: keys, string/boolean literals, !, &&, ||, ==, != and parentheses only.
 */

import { evaluate_ast as evaluateAst } from './generated/core/when.mjs'

const cache = new Map()

function tokenize (source) {
  const tokens = []
  let i = 0
  while (i < source.length) {
    const ch = source[i]
    if (/\s/.test(ch)) { i += 1; continue }
    if (source.startsWith('&&', i) || source.startsWith('||', i) || source.startsWith('==', i) || source.startsWith('!=', i)) {
      tokens.push({ type: 'op', value: source.slice(i, i + 2) })
      i += 2
      continue
    }
    if (ch === '!' || ch === '(' || ch === ')') {
      tokens.push({ type: ch === '!' ? 'op' : 'paren', value: ch })
      i += 1
      continue
    }
    if (ch === '"' || ch === "'") {
      const quote = ch
      let value = ''
      i += 1
      while (i < source.length && source[i] !== quote) {
        if (source[i] === '\\' && i + 1 < source.length) {
          i += 1
          value += source[i]
        } else {
          value += source[i]
        }
        i += 1
      }
      if (source[i] !== quote) throw new Error('unterminated string')
      i += 1
      tokens.push({ type: 'literal', value })
      continue
    }
    const match = source.slice(i).match(/^[A-Za-z_][A-Za-z0-9_.-]*/)
    if (!match) throw new Error(`unexpected character: ${ch}`)
    const word = match[0]
    i += word.length
    tokens.push({ type: 'word', value: word })
  }
  return tokens
}

function parser (tokens, context) {
  let index = 0
  const peek = () => tokens[index]
  const take = () => tokens[index++]

  const valueOf = (token) => {
    if (token.type === 'literal') return token.value
    if (token.type === 'word') {
      if (token.value === 'true') return true
      if (token.value === 'false') return false
      return context[token.value]
    }
    return undefined
  }

  function primary () {
    const token = take()
    if (!token) throw new Error('unexpected end of when clause')
    if (token.type === 'paren' && token.value === '(') {
      const value = orExpr()
      const close = take()
      if (!close || close.value !== ')') throw new Error('expected )')
      return value
    }
    if (token.type === 'literal' || (token.type === 'word' && !['!', '(', ')'].includes(token.value))) {
      const left = valueOf(token)
      const next = peek()
      if (next?.type === 'op' && (next.value === '==' || next.value === '!=')) {
        take()
        const rightToken = take()
        if (!rightToken || !['literal', 'word'].includes(rightToken.type)) throw new Error('expected comparison value')
        const right = valueOf(rightToken)
        return next.value === '==' ? left === right : left !== right
      }
      return Boolean(left)
    }
    throw new Error(`unexpected token: ${token.value}`)
  }

  function unary () {
    const token = peek()
    if (token?.type === 'op' && token.value === '!') {
      take()
      return !unary()
    }
    return primary()
  }

  function andExpr () {
    let value = unary()
    while (peek()?.value === '&&') {
      take()
      const right = unary()
      value = Boolean(value) && Boolean(right)
    }
    return value
  }

  function orExpr () {
    let value = andExpr()
    while (peek()?.value === '||') {
      take()
      const right = andExpr()
      value = Boolean(value) || Boolean(right)
    }
    return value
  }

  return orExpr
}

export function evaluateWhen (expression, context = {}) {
  if (expression === undefined || expression === null || expression === '') return true
  if (typeof expression === 'boolean') return expression
  if (expression && typeof expression === 'object' && !Array.isArray(expression)) {
    return Boolean(evaluateAst(expression, context))
  }
  if (typeof expression !== 'string') return false
  try {
    let tokens = cache.get(expression)
    if (!tokens) {
      tokens = tokenize(expression)
      cache.set(expression, tokens)
    }
    return Boolean(parser(tokens, context)())
  } catch (error) {
    console.warn('[qs] invalid when clause', expression, error?.message)
    return false
  }
}
