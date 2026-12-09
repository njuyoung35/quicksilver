import { randomUUID } from 'node:crypto'
import { QsError } from './client.js'

const CAPTURE_TAG = 'role/journal'
const TEMP_ID = 'journal'
const PAGE_SIZE = 100
const UUID = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/
const DIGEST = /^sha256:[0-9a-f]{64}$/
const INSTANT = /^(\d{4}-\d{2}-\d{2})T(?:[01]\d|2[0-3]):[0-5]\d:[0-5]\d(?:\.\d{1,3})?(?:Z|[+-](?:[01]\d|2[0-3]):[0-5]\d)$/
const COMMIT_REJECTIONS = new Set([
  'authentication-required', 'forbidden', 'invalid-request', 'limit-exceeded', 'missing-blob',
  'not-found', 'operation-id-reused', 'preview-expired', 'revision-conflict', 'validation-failed', 'vocabulary-changed',
])

function validDay (day) {
  if (typeof day !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(day) || day.startsWith('0000')) return false
  const date = new Date(`${day}T00:00:00.000Z`)
  return Number.isFinite(+date) && date.toISOString().slice(0, 10) === day
}

function isoInstant (value) {
  if (value instanceof Date) value = Number.isFinite(+value) ? value.toISOString() : null
  const match = typeof value === 'string' && INSTANT.exec(value)
  if (!match || !validDay(match[1])) return null
  const date = new Date(value)
  if (!Number.isFinite(+date)) return null
  const iso = date.toISOString()
  return validDay(iso.slice(0, 10)) ? iso : null
}

function displayCalendar (zone) {
  // Intl also accepts offset identifiers in newer Node releases; require a named zone.
  if (typeof zone === 'string' && /^[A-Za-z]/.test(zone)) {
    try {
      return new Intl.DateTimeFormat('en-US', {
        timeZone: zone, calendar: 'gregory', numberingSystem: 'latn',
        year: 'numeric', month: '2-digit', day: '2-digit', era: 'short',
      })
    } catch (error) {
      if (!(error instanceof RangeError)) throw error
    }
  }
  throw new QsError('--zone must name an explicit IANA time zone (e.g. UTC or America/New_York)')
}

function localDate (calendar, iso) {
  const parts = Object.fromEntries(calendar.formatToParts(new Date(iso)).map(({ type, value }) => [type, value]))
  const day = `${parts.year.padStart(4, '0')}-${parts.month}-${parts.day}`
  if (parts.era !== 'AD' || !validDay(day)) throw new QsError('Journal local date is outside years 0001–9999')
  return day
}

function validRef (ref) {
  return Array.isArray(ref) && ref.length === 2 && ref.every(id => typeof id === 'string' && id.length > 0)
}

function namespacedField (fields, namespace, name) {
  // CLJS may print #:pim{:body …}, which edn-data preserves as a tagged value.
  return fields?.tag === `:${namespace}` ? fields.val?.[name] : fields?.[`${namespace}/${name}`]
}

function pimField (record, name) {
  return namespacedField(record?.fields, 'pim', name) ?? record?.fields?.[name]
}

// Clojure's EDN reader understands JSON string escapes, including UTF-16 pairs.
// Wire ASCII avoids splitting a multibyte sequence in older v1 body readers.
function ednString (text) {
  return JSON.stringify(text).replace(/[^\x00-\x7f]/g, char => `\\u${char.charCodeAt(0).toString(16).padStart(4, '0')}`)
}

function checkedReceipt (receipt, operationId, previewId, digest) {
  const id = receipt?.['preview-id']
  const receiptPreviewId = id?.tag === 'uuid' ? id.val : id
  const item = receipt?.items?.[0]
  if (receipt?.status !== 'committed' || receipt?.['transaction-id'] !== operationId || receiptPreviewId !== previewId ||
      receipt?.['preview-digest'] !== digest || receipt.items?.length !== 1 || item?.status !== 'new' ||
      item?.['temp-id'] !== TEMP_ID || !validRef(item.ref) || typeof item.revision !== 'string' || !item.revision) {
    throw new QsError('v1 did not return the matching Journal commit receipt')
  }
  return { ...receipt, 'preview-id': previewId }
}

export async function journalReceipt (client, space, operationId, previewId, digest) {
  if (!UUID.test(operationId) || !UUID.test(previewId) || !DIGEST.test(digest)) {
    throw new QsError('provide the original Journal operation ID, preview ID, and sha256 preview digest')
  }
  try {
    return checkedReceipt(await client.getTransaction(space, operationId), operationId, previewId, digest)
  } catch (error) {
    throw new QsError(`Journal receipt not verified (${error.message}). This does not prove the write did not apply.`,
      { code: 'journal-receipt-unverified' })
  }
}

export async function captureJournal (client, space, text, at, prepared) {
  if (typeof text !== 'string' || !text.isWellFormed() || !/[^\s\p{White_Space}]/u.test(text)) {
    throw new QsError('Journal capture requires nonblank Unicode text')
  }
  const capturedAt = isoInstant(at ?? new Date())
  if (!capturedAt) throw new QsError('--at must be an ISO instant with Z or an explicit offset (at most 3 fractional digits)')

  const operationId = randomUUID()
  const body = `{:ops [{:op :record/create :temp-id "${TEMP_ID}"
    :record {:type :pim/capture :origin :human :fields {:pim/body ${ednString(text)} :pim/tags #{"${CAPTURE_TAG}"}}}
    :meta {:provenance {:captured-at #inst "${capturedAt}" :operation-id "${operationId}"}}}]}`
  const preview = await client.preview(space, body)
  const previewId = preview?.['preview-id']
  const digest = preview?.digest
  const op = preview?.request?.ops?.[0]
  const provenance = op?.meta?.provenance
  const tags = pimField(op?.record, 'tags')?.set
  if (typeof previewId !== 'string' || !UUID.test(previewId) || typeof digest !== 'string' || !DIGEST.test(digest) ||
      preview.request?.ops?.length !== 1 || op?.op !== 'record/create' || op?.['temp-id'] !== TEMP_ID ||
      op?.record?.type !== 'pim/capture' || pimField(op.record, 'body') !== text || tags?.length !== 1 || tags[0] !== CAPTURE_TAG ||
      isoInstant(provenance?.['captured-at']) !== capturedAt || provenance?.['operation-id'] !== operationId) {
    throw new QsError('v1 preview did not echo the exact Journal capture; no commit sent', { code: 'invalid-journal-preview' })
  }
  if (preview['missing-blobs']?.set?.length) {
    throw new QsError('v1 reported missing blobs for a text-only Journal preview; no commit sent', { code: 'missing-blob' })
  }

  // Publish the tuple before the one mutating request, even if the process is interrupted.
  await prepared({ space, 'operation-id': operationId, 'preview-id': previewId, 'preview-digest': digest })
  const commitBody = `{:preview-id #uuid "${previewId}" :preview-digest "${digest}"}`
  let receipt
  try {
    receipt = checkedReceipt(await client.commit(space, operationId, commitBody), operationId, previewId, digest)
  } catch (error) {
    // An explicit v1 rejection is different from a timeout, malformed success, or 5xx.
    const code = namespacedField(error.body, 'error', 'code')
    if (error instanceof QsError && error.status >= 400 && error.status < 500 && COMMIT_REJECTIONS.has(code)) {
      const message = namespacedField(error.body, 'error', 'message') ?? error.message
      throw new QsError(message, { status: error.status, code, body: error.body })
    }
    try {
      receipt = await journalReceipt(client, space, operationId, previewId, digest)
    } catch (receiptError) {
      throw new QsError(`Journal commit outcome unknown (${error.message}). ${receiptError.message} Keep the prepared tuple; check with qs journal receipt. Do not recapture or replay until the prior write is reconciled.`,
        { code: 'journal-commit-unknown' })
    }
  }
  return { ...receipt, 'captured-at': capturedAt }
}

export async function readJournal (client, space, zone, day) {
  const calendar = displayCalendar(zone)
  if (day !== undefined && !validDay(day)) throw new QsError('--day must be a valid YYYY-MM-DD date')
  const items = []
  const refs = new Set()
  let snapshotSeq
  let cursor = 0
  do {
    // v1's date filters use the UTC/string date, not the chosen local calendar.
    const page = await client.query(space, `{:where {:types #{:pim/capture} :tags-all #{"${CAPTURE_TAG}"}} :limit ${PAGE_SIZE} :cursor ${cursor}}`)
    const seq = page?.['snapshot-seq']
    const next = page?.cursor
    if (!Number.isSafeInteger(seq) || seq < 0 || !Array.isArray(page.items) || page.items.length > PAGE_SIZE ||
        (next !== null && (!Number.isSafeInteger(next) || !page.items.length || next !== cursor + page.items.length))) {
      throw new QsError('invalid v1 Journal query page; no partial output', { code: 'invalid-journal-query' })
    }
    if (snapshotSeq !== undefined && seq !== snapshotSeq) {
      throw new QsError('Journal snapshot changed while paging; retry the list or export', { code: 'journal-snapshot-changed' })
    }
    snapshotSeq = seq
    for (const entry of page.items) {
      const { record, meta } = entry ?? {}
      const ref = record?.ref
      const revision = record?.revision
      const text = pimField(record, 'body')
      const capturedAt = isoInstant(meta?.provenance?.['captured-at'])
      const recordedAt = isoInstant(record?.['recorded-at'])
      const operationId = meta?.provenance?.['operation-id']
      if (!validRef(ref) || typeof revision !== 'string' || !revision || typeof text !== 'string' ||
          !capturedAt || !recordedAt || typeof operationId !== 'string' || !UUID.test(operationId)) {
        throw new QsError('invalid v1 Journal record; no partial output', { code: 'invalid-journal-query' })
      }
      const key = JSON.stringify(ref)
      if (refs.has(key)) throw new QsError('v1 query repeated a Journal record; no partial output', { code: 'invalid-journal-query' })
      refs.add(key)
      const date = localDate(calendar, capturedAt)
      if (day === undefined || day === date) {
        items.push({ ref, revision, 'captured-at': capturedAt, 'recorded-at': recordedAt,
          'local-date': date, 'operation-id': operationId, text })
      }
    }
    cursor = next
  } while (cursor !== null)
  items.sort((a, b) => a['captured-at'] < b['captured-at'] ? -1 : a['captured-at'] > b['captured-at'] ? 1 : 0)
  return { version: 1, space, zone, day: day ?? null, 'snapshot-seq': snapshotSeq, items }
}
