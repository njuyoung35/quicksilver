/** Command argument metadata normalization and context/default resolution. */

import { evaluateWhen } from './when.js'

const SOURCES = new Set(['context', 'current-page', 'current-dir', 'current-name', 'selection'])

export function parentDir (path) {
  const value = String(path ?? '')
  const index = value.lastIndexOf('/')
  return index >= 0 ? value.slice(0, index) : ''
}

export function basename (path) {
  const value = String(path ?? '')
  const index = value.lastIndexOf('/')
  return index >= 0 ? value.slice(index + 1) : value
}

function normalizeField (name, value) {
  if (value && typeof value === 'object' && !Array.isArray(value)) {
    return { name, ...value }
  }
  return { name, type: value ?? 'string', required: true }
}

export function normalizeArgs (args) {
  if (!args || typeof args !== 'object' || Array.isArray(args)) return []
  return Object.entries(args).map(([name, value]) => normalizeField(name, value))
}

function sourceValue (source, state, field) {
  if (source === 'current-page') return state.currentPath ?? undefined
  if (source === 'current-dir') return parentDir(state.currentPath)
  if (source === 'current-name') return basename(state.currentPath)
  if (source === 'selection') return state.explorerSelection?.path ?? undefined
  if (source === 'context') return field?.name === 'space' ? state.space : undefined
  return undefined
}

function defaultValue (field, state) {
  if (field.default === undefined) return undefined
  if (typeof field.default === 'string' && SOURCES.has(field.default)) {
    return sourceValue(field.default, state)
  }
  return field.default
}

export function resolveFields (command, state, supplied = {}) {
  const fields = normalizeArgs(command?.args)
  return fields.map((field) => {
    let value = supplied[field.name]
    if (value === undefined) {
      if (field.source) value = sourceValue(field.source, state, field)
      if (value === undefined) value = defaultValue(field, state)
    }
    return { ...field, value }
  })
}

export function missingFields (fields) {
  return fields.filter((field) => {
    if (!field.required || field.hidden) return false
    if (field.value === undefined || field.value === null) return true
    if (field.value === '' && !field['allow-empty'] && field.type !== 'boolean') return true
    if (field['non-empty'] && String(field.value).trim() === '') return true
    return false
  })
}

export function fieldIsVisible (field, context) {
  if (field.hidden) return false
  if (!field.when) return true
  try {
    // Keep the condition evaluator dependency-free here; callers pass a
    // resolver through fieldVisible when needed.
    return context?.[field.when] !== false
  } catch {
    return false
  }
}

export function formFields (fields, context = {}) {
  return fields
    .filter((field) => !field.hidden)
    .filter((field) => !field.when || evaluateWhen(field.when, context))
    .map((field) => ({
      name: field.name,
      type: field.type ?? 'string',
      widget: field.widget ?? (field.type === 'boolean' ? 'confirm' : field.type === 'folder' ? 'folder-picker' : 'text'),
      label: field.label ?? field.name,
      value: field.value ?? '',
      required: Boolean(field.required),
      nonEmpty: Boolean(field['non-empty']),
      placeholder: field.placeholder ?? '',
    }))
}

export function argsFromFields (fields, values) {
  const result = {}
  for (const field of fields) {
    if (field.hidden) continue
    if (Object.prototype.hasOwnProperty.call(values, field.name)) result[field.name] = values[field.name]
    else if (field.value !== undefined) result[field.name] = field.value
  }
  return result
}
