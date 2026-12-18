import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'
import fs, { link, mkdir, mkdtemp, readFile, readdir, realpath, rename, rm, symlink, writeFile } from 'node:fs/promises'
import { syncBuiltinESMExports } from 'node:module'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { test } from 'node:test'
import { parseEDNString } from 'edn-data'
import { start } from '../../apps/qs/boot.mjs'

const parse = text => parseEDNString(text, { mapAs: 'object', keywordAs: 'string' })
const sha256 = bytes => `sha256:${createHash('sha256').update(bytes).digest('hex')}`

test('opt-in v1 file observation keeps authority, content, location and observations separate', async t => {
  const tmp = await realpath(tmpdir())
  const root = await mkdtemp(join(tmp, 'qs-obs-contract-'))
  let server
  t.after(async () => {
    try { await server?.stop() } finally {
      assert.equal(dirname(root), tmp)
      assert.equal(await realpath(root), root)
      await rm(root, { recursive: true })
    }
  })

  const notes = join(root, 'spaces/notes')
  const archive = join(root, 'spaces/archive')
  await mkdir(join(notes, 'Folder'), { recursive: true })
  await mkdir(archive)
  await writeFile(join(root, 'spaces.json'), JSON.stringify({ version: 1, spaces: [
    { name: 'notes', path: 'spaces/notes' }, { name: 'archive', path: 'spaces/archive' },
  ] }))
  await writeFile(join(root, 'auth.edn'), '{:tokens [{:token "obs-read" :scopes #{:space/read}} {:token "obs-prepare-only" :scopes #{:space/prepare}}]}')
  const locator = 'Folder/한글 # draft.md'
  const path = join(notes, locator)
  const source = Buffer.from('\ufeff---\r\ntitle: 보존\r\n---\r\nHello 🌙\r\n')
  const modified = Buffer.from('\ufeff---\r\ntitle: 보존\r\n---\r\nEdited outside QS\r\n')
  const binary = Buffer.from([0, 255, 3, 128, 13, 10, 0])
  await writeFile(path, source)
  await writeFile(join(notes, 'copy.markdown'), source)
  await writeFile(join(notes, 'content.bin'), binary)
  await writeFile(join(notes, 'bad-utf8.md'), binary)
  await writeFile(join(notes, 'preview-limit.md'), ' '.repeat(32 * 1024 + 1))
  await writeFile(join(notes, 'size-limit.bin'), Buffer.alloc(2 * 1024 * 1024 + 1))
  await writeFile(join(notes, 'skip.txt'), 'not in the pilot')
  await writeFile(join(notes, '.private.md'), 'not in the pilot')
  await writeFile(join(archive, 'index.md'), 'Not enabled')
  if (process.platform !== 'win32') {
    await symlink(join(archive, 'index.md'), join(notes, 'link.md'))
    await symlink(archive, join(notes, 'linked-folder'))
    await link(join(archive, 'index.md'), join(notes, 'hardlink.md'))
  }

  // Install before nbb loads the provider module. All other opens pass through.
  const racingPath = join(notes, 'race.md')
  let replaced = false
  if (process.platform !== 'win32') {
    const nextPath = join(notes, 'race-write.tmp')
    await writeFile(racingPath, source)
    await writeFile(nextPath, modified)
    const open = fs.open
    const interception = t.mock.method(fs, 'open', async (file, ...options) => {
      const descriptor = await open(file, ...options)
      if (file === racingPath && !replaced) {
        replaced = true
        try { await rename(nextPath, racingPath) } catch (error) { await descriptor.close(); throw error }
      }
      return descriptor
    })
    syncBuiltinESMExports()
    t.after(() => {
      interception.mock.restore()
      syncBuiltinESMExports()
    })
  }

  const config = { profile: 'headless', host: '127.0.0.1', port: 0, root }
  const observation = (file, { space = 'notes', include, token = 'obs-read' } = {}) => {
    const params = new URLSearchParams({ path: file })
    if (include) params.set('include', include)
    return fetch(`http://127.0.0.1:${server.port}/v1/spaces/${space}/file-observation?${params}`, {
      headers: token ? { authorization: `Bearer ${token}` } : {},
    })
  }
  const read = async (file, options, status = 200) => {
    const response = await observation(file, options)
    const text = await response.text()
    assert.equal(response.status, status, text)
    assert.match(response.headers.get('content-type'), /^application\/edn/)
    assert.equal(response.headers.get('cache-control'), 'no-store')
    return parse(text)
  }
  await assert.rejects(start({ ...config, fileObservationSpaces: 'notes' }), /fileObservationSpaces/)
  server = await start(config)
  assert.equal((await observation(locator)).status, 404, 'default profile does not mount the pilot')
  await server.stop()

  server = await start({ ...config, fileObservationSpaces: ['notes'] })
  await read(locator, { token: null }, 401)
  assert.equal((await read(locator, { token: 'obs-prepare-only' }, 403))['error/code'], 'forbidden')
  await read('index.md', { space: 'archive' }, 404)
  await read('index.md', { space: 'unknown' }, 404)
  await read('.private.md', {}, 400)
  await read('../archive/index.md', {}, 400)
  await read(locator, { include: 'invalid' }, 400)
  await read('skip.txt', {}, 415)
  await read('size-limit.bin', { include: 'bytes' }, 413)
  if (process.platform !== 'win32') {
    await read('link.md', {}, 415)
    await read('linked-folder/index.md', {}, 415)
    await read('hardlink.md', {}, 415)
  }

  const first = await read(locator)
  assert.equal(first['observation/version'], 1)
  assert.equal(first.authority, 'file')
  assert.equal(first.coverage, 'single-file')
  assert.equal(first['artifact-ref'], null)
  assert.equal(first.revision, null)
  assert.ok(Number.isFinite(Date.parse(first['observed-at'])))
  assert.deepEqual(first.locator, { space: 'notes', path: locator })
  assert.deepEqual(first.representation, { role: 'original', format: 'text/markdown', 'format-basis': 'extension',
    blob: { sha256: sha256(source), bytes: source.length } })
  assert.equal(first['content-base64'], undefined)
  assert.equal(first['preview-text'], undefined)
  assert.equal((await read(locator, { include: 'preview' }))['preview-text'], source.toString('utf8'))
  for (const [name, status] of [['content.bin', 'unsupported-format'], ['bad-utf8.md', 'invalid-text'], ['preview-limit.md', 'too-large']]) {
    const sample = await read(name, { include: 'preview' })
    assert.equal(sample['preview-status'], status)
    assert.equal(sample['preview-text'], undefined)
  }
  const bin = await read('content.bin', { include: 'bytes' })
  assert.deepEqual(Buffer.from(bin['content-base64'], 'base64'), binary)
  const secondLocator = await read('copy.markdown')
  assert.deepEqual(secondLocator.representation.blob, first.representation.blob)
  assert.notDeepEqual(secondLocator.locator, first.locator)
  assert.notEqual(secondLocator['observation-id'], first['observation-id'])
  assert.deepEqual(await readFile(path), source)

  // Replacement after open, before that observation has finished.
  if (process.platform !== 'win32') {
    assert.equal((await read('race.md', { include: 'bytes' }, 409))['error/code'], 'file-changing')
    assert.ok(replaced)
    assert.deepEqual(await readFile(racingPath), modified)
  }

  // External editor atomic save at the same locator and a later change back.
  const replacement = join(notes, 'replacement.tmp')
  await writeFile(replacement, modified)
  await rename(replacement, path)
  const edited = await read(locator, { include: 'preview' })
  assert.equal(edited.representation.blob.sha256, sha256(modified))
  assert.match(edited['preview-text'], /Edited outside QS/)
  assert.deepEqual(await readFile(path), modified, 'observation did not make an edit')
  await writeFile(path, source)
  const reverted = await read(locator, { include: 'bytes' })
  assert.equal(reverted.representation.blob.sha256, first.representation.blob.sha256)
  assert.equal(new Set([first, edited, reverted].map(x => x['observation-id'])).size, 3)
  assert.deepEqual(Buffer.from(reverted['content-base64'], 'base64'), source)
  const moved = 'Folder/renamed.md'
  await rename(path, join(notes, moved))
  await read(locator, {}, 404)
  assert.equal((await read(moved)).revision, null, 'a move is not guessed as a managed revision')
  assert.ok(!(await readdir(notes)).includes('.qs'), 'observations do not create a store')

  await server.stop()
  server = await start({ ...config, fileObservationSpaces: ['notes'] })
  const restarted = await read(moved, { include: 'bytes' })
  assert.equal(restarted.representation.blob.sha256, sha256(source))
  assert.deepEqual(await readFile(join(notes, moved)), source)
  assert.ok(!(await readdir(notes)).includes('.qs'))
})
