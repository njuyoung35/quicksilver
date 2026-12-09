export const MODES = Object.freeze(['legacy', 'declarative', 'headless'])
export const DEFAULT_MODE = 'legacy'

export function normalizeMode(value, source = 'mode') {
  const mode = typeof value === 'string' ? value.trim() : ''
  if (!MODES.includes(mode)) {
    throw new Error(`${source}: expected one of ${MODES.join(', ')}; got ${JSON.stringify(value)}`)
  }
  return mode
}
