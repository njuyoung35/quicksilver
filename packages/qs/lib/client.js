import { loadConfig } from './config.js'
import { parseEdn } from './edn.js'

export class QsError extends Error {
  constructor (message, { status, code, body } = {}) {
    super(message)
    this.name = 'QsError'
    this.status = status
    this.code = code
    this.body = body
  }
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

  async request (method, path, { body, headers = {}, raw = false } = {}) {
    const finalHeaders = { ...headers }
    if (this.token) finalHeaders.authorization = `Bearer ${this.token}`
    if (body !== undefined && finalHeaders['content-type'] === undefined) {
      finalHeaders['content-type'] = 'application/edn'
    }
    const response = await fetch(`${this.url}${path}`, { method, headers: finalHeaders, body })
    const buffer = Buffer.from(await response.arrayBuffer())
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
