/**
 * Shared prefix semantics for command/picker inputs.
 *
 * Prefixes are declared by qs-workbench modules (`:input-prefixes`) and this
 * controller translates a raw input value into a mode plus a query. The
 * command palette consumes the namespace mode today; future input surfaces can
 * consume the same parsed shape.
 */

const SEPARATOR = /[/:]/

export function commandNamespace (id) {
  const value = String(id ?? '')
  const index = value.search(SEPARATOR)
  return index > 0 ? value.slice(0, index) : 'general'
}

export function normalizeFragment (value) {
  return String(value ?? '').toLowerCase().replace(/[.\s_-]+/g, '')
}

export function namespaceSuggestions (commands, fragment = '') {
  const counts = new Map()
  for (const command of commands) {
    const namespace = commandNamespace(command.id)
    counts.set(namespace, (counts.get(namespace) ?? 0) + 1)
  }
  const needle = normalizeFragment(fragment)
  return [...counts.entries()]
    .map(([name, count]) => ({ name, count }))
    .filter((entry) => !needle || normalizeFragment(entry.name).includes(needle))
    .sort((a, b) => {
      const startA = normalizeFragment(a.name).startsWith(needle) ? 0 : 1
      const startB = normalizeFragment(b.name).startsWith(needle) ? 0 : 1
      return startA - startB || a.name.localeCompare(b.name)
    })
}

export function filterNamespaceEntries (entries, fragment = '') {
  const needle = normalizeFragment(fragment)
  return (Array.isArray(entries) ? entries : [])
    .map((entry) => typeof entry === 'string' ? { name: entry, count: 0 } : entry)
    .map((entry) => ({ name: entry.name, count: entry.count ?? 0 }))
    .filter((entry) => !needle || normalizeFragment(entry.name).includes(needle))
    .sort((a, b) => {
      const startA = normalizeFragment(a.name).startsWith(needle) ? 0 : 1
      const startB = normalizeFragment(b.name).startsWith(needle) ? 0 : 1
      return startA - startB || a.name.localeCompare(b.name)
    })
}

export function namespaceFilter (value) {
  const text = String(value ?? '').trim()
  const match = /^([A-Za-z0-9_.-]+):\s*(.*)$/.exec(text)
  return match ? { namespace: match[1], query: match[2] } : null
}

export class InputPrefixController {
  constructor (prefixes = []) {
    this.prefixes = (Array.isArray(prefixes) ? prefixes : [])
      .filter((entry) => entry && typeof entry.prefix === 'string' && entry.prefix.length > 0)
  }

  parse (value) {
    const text = String(value ?? '')
    const definition = this.prefixes.find((entry) => text.startsWith(entry.prefix))
    if (!definition) return { mode: 'normal', definition: null, value: text, query: text }
    return {
      mode: definition.mode ?? 'prefix',
      definition,
      value: text,
      query: text.slice(definition.prefix.length),
    }
  }

  commit (definition, value) {
    const template = definition?.commit ?? '{value}: '
    return template.replace(/\{namespace\}|\{value\}/g, value)
  }
}
