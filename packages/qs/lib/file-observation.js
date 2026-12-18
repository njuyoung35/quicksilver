// Shared v1 file observation schema. Keep it independent of the local package filesystem.
export const MAX_FILE_BYTES = 2 * 1024 * 1024
export const MAX_OBSERVATION_PATH = 1024
export const MAX_OBSERVATION_METADATA_BYTES = 32 * 1024
export const MAX_OBSERVATION_BASE64 = 4 * Math.ceil(MAX_FILE_BYTES / 3)

const UUID = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i
const SHA256 = /^sha256:[0-9a-f]{64}$/
const INSTANT = /^(\d{4}-\d{2}-\d{2})T(?:[01]\d|2[0-3]):[0-5]\d:[0-5]\d(?:\.\d{1,9})?(?:Z|[+-](?:[01]\d|2[0-3]):[0-5]\d)$/
const DEVICE = /^(?:con|prn|aux|nul|clock\$|conin\$|conout\$|(?:com|lpt)[1-9¹²³])$/i
const FORMATS = new Map([
  ['md', 'text/markdown'], ['markdown', 'text/markdown'],
  ['pdf', 'application/pdf'], ['bin', 'application/octet-stream'],
])
const OBSERVATION_FIELDS = [
  'observation/version', 'observation-id', 'observed-at', 'authority', 'coverage',
  'artifact-ref', 'revision', 'locator', 'representation',
]

export function hasFields (value, names) {
  if (value === null || typeof value !== 'object') return false
  const proto = Object.getPrototypeOf(value)
  return (proto === null || proto === Object.prototype) &&
    Object.keys(value).length === names.length && names.every(name => Object.hasOwn(value, name))
}

function isText (value, limit) {
  return typeof value === 'string' && value.length > 0 && value.length <= limit &&
    value.isWellFormed() && !/\p{Cc}/u.test(value)
}

export function validObservationSpace (value) {
  return isText(value, 128) && value.trim().length > 0 && !/[/\\]/.test(value) && value !== '.' && value !== '..'
}

function validInstant (value) {
  const match = isText(value, 40) && INSTANT.exec(value)
  if (!match) return false
  const day = new Date(`${match[1]}T00:00:00Z`)
  return Number.isFinite(+day) && day.toISOString().slice(0, 10) === match[1] && Number.isFinite(Date.parse(value))
}

export function observationPathParts (path) {
  if (!isText(path, MAX_OBSERVATION_PATH) || /[\\:*?<>|"]/u.test(path)) return null
  const parts = path.split('/')
  return parts.every(part => part.trim() && !part.startsWith('.') && !/[. ]$/.test(part) &&
    !DEVICE.test(part.split('.')[0].trimEnd())) ? parts : null
}

export function isFileObservation (value, includeBytes = false) {
  const fields = includeBytes ? [...OBSERVATION_FIELDS, 'content-base64'] : OBSERVATION_FIELDS
  if (!hasFields(value, fields) || value['observation/version'] !== 1 ||
      typeof value['observation-id'] !== 'string' || value['observation-id'].length !== 36 ||
      !UUID.test(value['observation-id']) || !validInstant(value['observed-at']) ||
      value.authority !== 'file' || value.coverage !== 'single-file' ||
      value['artifact-ref'] !== null || value.revision !== null ||
      !hasFields(value.locator, ['space', 'path']) || !validObservationSpace(value.locator.space)) return false

  const parts = observationPathParts(value.locator.path)
  if (!parts) return false
  const name = parts.at(-1)
  const dot = name.lastIndexOf('.')
  const format = dot > 0 ? FORMATS.get(name.slice(dot + 1).toLowerCase()) : undefined
  const { representation } = value
  if (!format || !hasFields(representation, ['role', 'format', 'format-basis', 'blob']) ||
      representation.format !== format || representation.role !== 'original' ||
      representation['format-basis'] !== 'extension' || !hasFields(representation.blob, ['sha256', 'bytes'])) return false

  const { sha256, bytes } = representation.blob
  return typeof sha256 === 'string' && sha256.length === 71 && SHA256.test(sha256) &&
    Number.isSafeInteger(bytes) && bytes >= 0 && bytes <= MAX_FILE_BYTES &&
    (!includeBytes || (typeof value['content-base64'] === 'string' && value['content-base64'].length <= MAX_OBSERVATION_BASE64))
}
