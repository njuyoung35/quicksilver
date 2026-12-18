import { McpServer, ResourceTemplate } from '@modelcontextprotocol/sdk/server/mcp.js'
import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js'
import { z } from 'zod'
import { randomUUID } from 'node:crypto'
import { QsClient } from './client.js'
import { MAX_OBSERVATION_PATH } from './file-observation.js'

function spaceOf (client, value) {
  const space = value || client.defaultSpace
  if (!space) throw new Error('space is required (QS_SPACE or the space tool argument)')
  return space
}

function okay (value) {
  const structured = typeof value === 'string' ? { edn: value } : value
  return {
    content: [{ type: 'text', text: typeof value === 'string' ? value : JSON.stringify(value, null, 2) }],
    structuredContent: structured,
  }
}

function fail (error) {
  return {
    isError: true,
    content: [{ type: 'text', text: `${error.code ? `[${error.code}] ` : ''}${error.message}` }],
  }
}

function register (server, client) {
  server.tool('qs_space_info', 'Read a Quicksilver space: ID, head commit, vocabulary and limits.',
    { space: z.string().optional() }, async ({ space }) => {
      try { return okay(await client.space(spaceOf(client, space))) } catch (error) { return fail(error) }
    })

  server.tool('qs_vocabulary', 'Read the active PIM vocabulary: types, fields, facets, relations and views.',
    { space: z.string().optional() }, async ({ space }) => {
      try { return okay(await client.vocabulary(spaceOf(client, space))) } catch (error) { return fail(error) }
    })

  server.tool('qs_resolve', 'Resolve a qs://space/name/ logical address to a space ID and Ref context.',
    { uri: z.string(), space: z.string().optional() }, async ({ uri, space }) => {
      try { return okay(await client.resolve(`{:uri ${JSON.stringify(uri)}${space ? ` :space ${JSON.stringify(space)}` : ''}}`)) } catch (error) { return fail(error) }
    })

  server.tool('qs_query', 'Query PIM records by types, tags, date and relation constraints.',
    {
      space: z.string().optional(),
      where: z.string().optional().describe('EDN map, e.g. {:types #{:pim/capture}}'),
      limit: z.number().int().min(1).max(100).optional(),
      cursor: z.union([z.number(), z.string()]).optional(),
    }, async ({ space, where, limit, cursor }) => {
      try {
        const body = `{:where ${where || '{}'} :limit ${limit || 50}${cursor !== undefined ? ` :cursor ${JSON.stringify(String(cursor))}` : ''}}`
        return okay(await client.query(spaceOf(client, space), body))
      } catch (error) { return fail(error) }
    })

  server.tool('qs_get_record', 'Read the current or a specific revision of one PIM record.',
    { space: z.string().optional(), id: z.string(), revision: z.string().optional(), atSeq: z.number().int().min(0).optional() }, async ({ space, id, revision, atSeq }) => {
      try { return okay(await client.getRecord(spaceOf(client, space), id, revision, atSeq)) } catch (error) { return fail(error) }
    })

  server.tool('qs_changes', 'Read the commit feed, ordered by space sequence.',
    { space: z.string().optional(), after: z.number().int().min(0).optional(), limit: z.number().int().min(1).max(100).optional() }, async ({ space, after, limit }) => {
      try { return okay(await client.changes(spaceOf(client, space), after || 0, limit || 50)) } catch (error) { return fail(error) }
    })

  server.tool('qs_objects', 'Read the current object-index projection: records and pages.',
    { space: z.string().optional() }, async ({ space }) => {
      try { return okay(await client.objects(spaceOf(client, space))) } catch (error) { return fail(error) }
    })

  server.tool('qs_model', 'Read the visible stateful object model and page list.',
    { space: z.string().optional() }, async ({ space }) => {
      try { return okay(await client.model(spaceOf(client, space))) } catch (error) { return fail(error) }
    })

  server.tool('qs_pages', 'List Markdown pages in a space.',
    { space: z.string().optional() }, async ({ space }) => {
      try { return okay(await client.pages(spaceOf(client, space))) } catch (error) { return fail(error) }
    })

  server.tool('qs_page', 'Read one Markdown page and its frontmatter.',
    { space: z.string().optional(), path: z.string() }, async ({ space, path }) => {
      try { return okay(await client.page(spaceOf(client, space), path)) } catch (error) { return fail(error) }
    })

  server.tool('qs_observe_file', 'Read one Space-relative file observation (locator, timestamp, size and digest). Metadata only; no file content, stable artifact ID, or revision history.',
    { space: z.string().optional(), path: z.string().min(1).max(MAX_OBSERVATION_PATH) }, async ({ space, path }) => {
      try { return okay(await client.observeFile(space, path)) } catch (error) { return fail(error) }
    })

  server.tool('qs_preview', 'Create an immutable preview for record/link operations. The body is an EDN map with :ops.',
    { space: z.string().optional(), body: z.string() }, async ({ space, body }) => {
      try { return okay(await client.preview(spaceOf(client, space), body)) } catch (error) { return fail(error) }
    })

  server.tool('qs_commit', 'Commit a preview. The same operationId and body are idempotent.',
    {
      space: z.string().optional(),
      previewId: z.string(),
      previewDigest: z.string(),
      operationId: z.string().optional(),
    }, async ({ space, previewId, previewDigest, operationId }) => {
      try {
        const id = operationId || randomUUID()
        const body = `{:preview-id #uuid ${JSON.stringify(previewId)} :preview-digest ${JSON.stringify(previewDigest)}}`
        return okay(await client.commit(spaceOf(client, space), id, body))
      } catch (error) { return fail(error) }
    })

  server.tool('qs_put_blob', 'Stage bytes by SHA-256. contentBase64 is decoded before upload.',
    { space: z.string().optional(), contentBase64: z.string(), sha256: z.string().optional() }, async ({ space, contentBase64, sha256 }) => {
      try {
        const bytes = Buffer.from(contentBase64, 'base64')
        return okay(await client.putBlob(spaceOf(client, space), bytes, sha256))
      } catch (error) { return fail(error) }
    })

  server.tool('qs_get_blob', 'Read staged bytes as base64.',
    { space: z.string().optional(), sha256: z.string() }, async ({ space, sha256 }) => {
      try {
        const bytes = await client.getBlob(spaceOf(client, space), sha256)
        return okay({ sha256, contentBase64: Buffer.from(bytes).toString('base64'), bytes: bytes.length })
      } catch (error) { return fail(error) }
    })

  server.tool('qs_revision_status', 'Read one space revision store: mode, HEAD, commit count, uncommitted Markdown and Git availability.',
    { space: z.string().optional() }, async ({ space }) => {
      try { return okay(await client.revisionStatus(spaceOf(client, space))) } catch (error) { return fail(error) }
    })

  server.tool('qs_revision_log', 'Read recent revision commits, newest first. Optionally scope to one Markdown path.',
    {
      space: z.string().optional(),
      limit: z.number().int().min(1).max(200).optional(),
      before: z.string().optional().describe('exclusive full commit id'),
      q: z.string().optional(),
      path: z.string().optional(),
    }, async ({ space, limit, before, q, path }) => {
      try {
        return okay(await client.revisionLog(spaceOf(client, space), { limit: limit || 50, before, q, path }))
      } catch (error) { return fail(error) }
    })

  server.tool('qs_revision_show', 'Read one commit summary with the files it changed.',
    { space: z.string().optional(), rev: z.string() }, async ({ space, rev }) => {
      try { return okay(await client.revisionCommit(spaceOf(client, space), rev)) } catch (error) { return fail(error) }
    })

  server.tool('qs_revision_changes', 'Read the file changes introduced by one commit.',
    { space: z.string().optional(), rev: z.string() }, async ({ space, rev }) => {
      try { return okay(await client.revisionChanges(spaceOf(client, space), rev)) } catch (error) { return fail(error) }
    })

  server.tool('qs_revision_diff', 'Read a commit diff, or a from/to range diff including WORKING.',
    {
      space: z.string().optional(),
      rev: z.string().optional(),
      from: z.string().optional(),
      to: z.string().optional(),
      path: z.string().optional(),
    }, async ({ space, rev, from, to, path }) => {
      try {
        const name = spaceOf(client, space)
        const diff = rev
          ? await client.revisionDiff(name, rev, path)
          : await client.revisionRangeDiff(name, { from, to: to || 'HEAD', path })
        return okay({ rev: rev || null, from: from || null, to: rev ? null : (to || 'HEAD'), path: path || null, diff })
      } catch (error) { return fail(error) }
    })

  server.tool('qs_revision_init', 'Enable manual revisions for one configured space.',
    { space: z.string().optional(), mode: z.enum(['manual', 'managed', 'disabled']).optional() }, async ({ space, mode }) => {
      try { return okay(await client.revisionInit(spaceOf(client, space), mode || 'manual')) } catch (error) { return fail(error) }
    })

  server.tool('qs_revision_snapshot', 'Create a manual Git snapshot of the space Markdown. This is a write.',
    {
      space: z.string().optional(),
      message: z.string().optional(),
      operationId: z.string().optional(),
      expectedHead: z.string().optional(),
    }, async ({ space, message, operationId, expectedHead }) => {
      try {
        return okay(await client.revisionSnapshot(spaceOf(client, space), {
          'operation-id': operationId || randomUUID(),
          message,
          'expected-head': expectedHead,
        }))
      } catch (error) { return fail(error) }
    })

  server.tool('qs_revision_receipt', 'Read the idempotent result of a revision snapshot operation.',
    { space: z.string().optional(), operationId: z.string() }, async ({ space, operationId }) => {
      try { return okay(await client.revisionReceipt(spaceOf(client, space), operationId)) } catch (error) { return fail(error) }
    })
}


function resourceText (value) {
  return typeof value === 'string' ? value : JSON.stringify(value, null, 2)
}

function registerResources (server, client) {
  server.registerResource(
    'qs-spaces',
    'qs://spaces',
    { title: 'Quicksilver spaces', description: 'Registered spaces', mimeType: 'application/json' },
    async (uri) => ({ contents: [{ uri: uri.href, mimeType: 'application/json', text: resourceText(await client.spaces()) }] }),
  )

  server.registerResource(
    'qs-space',
    new ResourceTemplate('qs://space/{space}', { list: undefined }),
    { title: 'Quicksilver space', description: 'Space metadata and vocabulary', mimeType: 'application/json' },
    async (uri, { space }) => ({ contents: [{ uri: uri.href, mimeType: 'application/json', text: resourceText(await client.space(space)) }] }),
  )

  server.registerResource(
    'qs-record',
    new ResourceTemplate('qs://space/{space}/record/{recordId}', { list: undefined }),
    { title: 'PIM record', description: 'Current PIM record', mimeType: 'application/json' },
    async (uri, { space, recordId }) => ({ contents: [{ uri: uri.href, mimeType: 'application/json', text: resourceText(await client.getRecord(space, recordId)) }] }),
  )

  server.registerResource(
    'qs-page',
    new ResourceTemplate('qs://space/{space}/page/{path}', { list: undefined }),
    { title: 'Markdown page', description: 'One Markdown page', mimeType: 'application/json' },
    async (uri, { space, path }) => ({ contents: [{ uri: uri.href, mimeType: 'application/json', text: resourceText(await client.page(space, path)) }] }),
  )
}

export async function startMcp () {
  const client = new QsClient()
  const server = new McpServer({ name: 'quicksilver', version: '0.1.0' })
  register(server, client)
  registerResources(server, client)
  const transport = new StdioServerTransport()
  await server.connect(transport)
  console.error(`qs-mcp: connected to ${client.url}`)
}
