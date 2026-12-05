/**
 * `:type` -> custom element registry. Modules only reference these types;
 * they never import Lit or JavaScript.
 */
const tags = new Map()

export function registerType (type, tag) {
  tags.set(type, tag)
}

export function tagFor (type) {
  return tags.get(type) ?? 'qs-unknown'
}
