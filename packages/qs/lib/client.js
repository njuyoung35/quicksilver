import { loadConfig } from './config.js'
import { parseEdn, stringifyEdn } from './edn.js'
import {
  isFileObservation, MAX_OBSERVATION_BASE64, MAX_OBSERVATION_METADATA_BYTES,
  MAX_OBSERVATION_PATH, validObservationSpace,
} from './file-observation.js'

export class QsError extends Error {
  constructor (message, { status, code, body } = {}) {
    super(message)
    this.name = 'QsError'
    this.status = status
    this.code = code
    this.body = body
  }
}

async function readBoundedResponse (response, limit) {
  const chunks = []
  let size = 0
  if (response.body) {
    for await (const chunk of response.body) {
      size += chunk.length
      if (size > limit) {
        throw new QsError('file observation response exceeds the pilot limit', { code: 'observation-response-too-large' })
      }
      chunks.push(chunk)
    }
  }
  return Buffer.concat(chunks, size)
}

export class QsClient {
  constructor (options = {}) {
    const config = loadConfig()
    this.url = String(options.url || config.url).replace(/\/+$/, '')
    this.token = options.token ?? config.token
    this.defaultSpace = options.space ?? config.space
  }

  spacePath (space, rest = '') {
    const name = space || this.defaultSpace
    if (!name) throw new QsError('space is required (set QS_SPACE or pass --space)')
    return `/v1/spaces/${encodeURIComponent(name)}${rest}`
  }

  async request (method, path, { body, headers = {}, raw = false, maxResponseBytes } = {}) {
    const finalHeaders = { ...headers }
    if (this.token) finalHeaders.authorization = `Bearer ${this.token}`
    if (body !== undefined && finalHeaders['content-type'] === undefined) {
      finalHeaders['content-type'] = 'application/edn'
    }
    const response = await fetch(`${this.url}${path}`, { method, headers: finalHeaders, body })
    const buffer = maxResponseBytes === undefined
      ? Buffer.from(await response.arrayBuffer())
      : await readBoundedResponse(response, maxResponseBytes)
    if (!response.ok) {
      let parsed
      try { parsed = parseEdn(buffer.toString('utf8')) } catch {}
      const code = parsed?.['error/code'] || response.statusText
      const message = parsed?.['error/message'] || `${response.status} ${response.statusText}`
      throw new QsError(message, { status: response.status, code, body: parsed })
    }
    if (raw) return buffer
    const text = buffer.toString('utf8')
    return text
  }

  async edn (method, path, body) {
    const text = await this.request(method, path, { body })
    try { return parseEdn(text) } catch { return text }
  }

  spaces () { return this.edn('GET', '/v1/spaces') }
  space (space) { return this.edn('GET', this.spacePath(space)) }
  vocabulary (space) { return this.edn('GET', this.spacePath(space, '/vocabulary')) }
  resolve (body) { return this.edn('POST', '/v1/resolve', body) }
  getRecord (space, id, revision, atSeq) {
    const query = revision
      ? `?revision=${encodeURIComponent(revision)}`
      : atSeq !== undefined ? `?at-seq=${encodeURIComponent(atSeq)}` : ''
    return this.edn('GET', this.spacePath(space, `/records/${encodeURIComponent(id)}${query}`))
  }
  query (space, body) { return this.edn('POST', this.spacePath(space, '/query'), body) }
  changes (space, after = 0, limit = 50) {
    return this.edn('GET', this.spacePath(space, `/changes?after=${after}&limit=${limit}`))
  }
  objects (space) { return this.edn('GET', this.spacePath(space, '/objects')) }
  model (space) { return this.edn('GET', this.spacePath(space, '/model')) }
  pages (space) { return this.edn('GET', this.spacePath(space, '/pages')) }
  page (space, path) { return this.edn('GET', this.spacePath(space, `/pages/${path.split('/').map(encodeURIComponent).join('/')}`)) }

  async observeFile (space, path, { include } = {}) {
    const name = space ?? this.defaultSpace
    if (!validObservationSpace(name)) {
      throw new QsError('valid space is required (set QS_SPACE or pass --space)', { code: 'invalid-observation-request' })
    }
    if (typeof path !== 'string' || !path || path.length > MAX_OBSERVATION_PATH || !path.isWellFormed()) {
      throw new QsError(`file observation requires a path up to ${MAX_OBSERVATION_PATH} characters`, { code: 'invalid-observation-request' })
    }
    if (include !== undefined && include !== 'bytes') {
      throw new QsError('file observation include must be omitted or "bytes"', { code: 'invalid-observation-request' })
    }

    const query = new URLSearchParams({ path })
    if (include === 'bytes') query.set('include', 'bytes')
    const maxResponseBytes = MAX_OBSERVATION_METADATA_BYTES + (include === 'bytes' ? MAX_OBSERVATION_BASE64 : 0)
    const response = await this.request('GET', this.spacePath(name, `/file-observation?${query}`), { raw: true, maxResponseBytes })
    let observation
    try { observation = parseEdn(new TextDecoder('utf-8', { fatal: true }).decode(response)) } catch {}
    if (!isFileObservation(observation, include === 'bytes') ||
        observation.locator.space !== name || observation.locator.path !== path) {
      throw new QsError('v1 did not return the requested file observation', { code: 'invalid-file-observation' })
    }
    return observation
  }

  revisionStatus (space) {
    return this.edn('GET', this.spacePath(space, '/revisions/status'))
  }

  revisionLog (space, { limit = 50, before, q, path } = {}) {
    const params = new URLSearchParams({ limit: String(limit) })
    if (before) params.set('before', before)
    if (q) params.set('q', q)
    if (path) params.set('path', path)
    return this.edn('GET', this.spacePath(space, `/revisions?${params}`))
  }

  revisionCommit (space, rev) {
    return this.edn('GET', this.spacePath(space, `/revisions/${encodeURIComponent(rev)}`))
  }

  revisionChanges (space, rev) {
    return this.edn('GET', this.spacePath(space, `/revisions/${encodeURIComponent(rev)}/changes`))
  }

  revisionDiff (space, rev, path) {
    const query = path ? `?path=${encodeURIComponent(path)}` : ''
    return this.request('GET', this.spacePath(space, `/revisions/${encodeURIComponent(rev)}/diff${query}`))
  }

  revisionRangeDiff (space, { from, to = 'HEAD', path } = {}) {
    const params = new URLSearchParams({ to })
    if (from) params.set('from', from)
    if (path) params.set('path', path)
    return this.request('GET', this.spacePath(space, `/revisions/diff?${params}`))
  }

  revisionFile (space, rev, path) {
    const encoded = path.split('/').map(encodeURIComponent).join('/')
    return this.request('GET', this.spacePath(space, `/revisions/${encodeURIComponent(rev)}/files/${encoded}`), { raw: true })
  }

  revisionInit (space, mode = 'manual') {
    if (!['manual', 'managed', 'disabled'].includes(mode)) throw new QsError('invalid revision mode')
    return this.edn('POST', this.spacePath(space, '/revisions/init'), `{:mode :${mode}}`)
  }

  revisionSnapshot (space, body = {}) {
    const payload = {}
    for (const key of ['operation-id', 'message', 'expected-head', 'paths']) {
      if (body[key] !== undefined) payload[key] = body[key]
    }
    return this.edn('POST', this.spacePath(space, '/revisions'), stringifyEdn(payload))
  }

  revisionReceipt (space, id) {
    return this.edn('GET', this.spacePath(space, `/revisions/operations/${encodeURIComponent(id)}`))
  }

  preview (space, body) { return this.edn('POST', this.spacePath(space, '/previews'), body) }
  getPreview (space, id) { return this.edn('GET', this.spacePath(space, `/previews/${id}`)) }
  commit (space, operationId, body) { return this.edn('PUT', this.spacePath(space, `/transactions/${operationId}`), body) }
  getTransaction (space, id) { return this.edn('GET', this.spacePath(space, `/transactions/${id}`)) }
  async putBlob (space, bytes, sha) {
    const digest = sha || `sha256:${(await import('node:crypto')).createHash('sha256').update(bytes).digest('hex')}`
    return this.edn('PUT', this.spacePath(space, `/blobs/${encodeURIComponent(digest)}`), bytes)
  }
  getBlob (space, sha) { return this.request('GET', this.spacePath(space, `/blobs/${encodeURIComponent(sha)}`), { raw: true }) }
}
