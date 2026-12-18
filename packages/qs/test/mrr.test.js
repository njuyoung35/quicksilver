import assert from 'node:assert/strict'
import { createHash, randomUUID } from 'node:crypto'
import { link, lstat, mkdir, mkdtemp, readFile, readdir, realpath, rm, symlink, truncate, unlink, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import test from 'node:test'
import { diffMrr, exportMrr, restoreMrr, verifyMrr } from '../lib/mrr.js'

const names = ['README.md', 'manifest.json', 'data']
const twoMiB = 2 * 1024 * 1024
const md = Buffer.from('\uFEFF# 계획\r\n동해 🌊 e\u0301\r\n')
const hex = bytes => createHash('sha256').update(bytes).digest('hex')

function observed (path, data, format = 'text/markdown') {
  return {
    'observation/version': 1, 'observation-id': randomUUID(), 'observed-at': '2026-12-12T14:01:02.003Z',
    authority: 'file', coverage: 'single-file', 'artifact-ref': null, revision: null,
    locator: { space: 'synthetic', path },
    representation: { role: 'original', format, 'format-basis': 'extension', blob: { sha256: `sha256:${hex(data)}`, bytes: data.length } },
    'content-base64': data.toString('base64'),
  }
}

async function temporary (t) {
  const root = await mkdtemp(join(await realpath(tmpdir()), 'qs-mrr-test-'))
  t.after(() => rm(root, { recursive: true, force: true }))
  return root
}

async function calculatedSums (pkg) {
  const lines = []
  for (const name of names) lines.push(`${hex(await readFile(join(pkg, name)))}  ${name}\n`)
  return lines.join('')
}

const absent = path => assert.rejects(lstat(path), { code: 'ENOENT' })

test('export, independent checksums, offline verify and restore preserve original locators and bytes', async t => {
  const root = await temporary(t)
  const bound = Buffer.alloc(twoMiB, 0xff)
  bound[2] = 0
  bound[bound.length - 1] = 0x0d
  const examples = [
    ['하위/Plan +#&%=동해.MARKDOWN', md, 'text/markdown'],
    ['graphics/nested/report.PDF', Buffer.from([0x25, 0x50, 0x44, 0x46, 0x00, 0xff]), 'application/pdf'],
    ['bound.bin', bound, 'application/octet-stream'],
    ['empty.bin', Buffer.alloc(0), 'application/octet-stream'],
  ]
  for (const [i, [path, data, format]] of examples.entries()) {
    const observation = observed(path, data, format)
    const pkg = join(root, `package-${i}`)
    const output = join(root, `restore-${i}`)
    const result = await exportMrr(observation, pkg)
    const { 'content-base64': _bytes, ...meta } = observation
    assert.deepEqual(result, { status: 'exported', package: pkg, observation: meta })
    assert.deepEqual((await readdir(pkg)).sort(), [...names, 'SHA256SUMS'].sort())
    assert.deepEqual(JSON.parse(await readFile(join(pkg, 'manifest.json'), 'utf8')), { 'mrr/version': 1, observation: meta })
    assert.ok((await readFile(join(pkg, 'README.md'), 'utf8')).includes(path))
    assert.equal(await readFile(join(pkg, 'SHA256SUMS'), 'utf8'), await calculatedSums(pkg))
    assert.deepEqual(await readFile(join(pkg, 'data')), data)
    assert.deepEqual(await verifyMrr(pkg), { status: 'verified', package: pkg, observation: meta })
    const file = join(output, ...path.split('/'))
    assert.deepEqual(await restoreMrr(pkg, output), { status: 'restored', package: pkg, output, file, observation: meta })
    assert.deepEqual(await readFile(file), data)
    await absent(join(output, '.mrr-incomplete'))
    assert.equal(await readFile(join(pkg, 'SHA256SUMS'), 'utf8'), await calculatedSums(pkg))
  }
})

test('export refuses malformed base64 (including noncanonical pad bits), invalid length, digest, and oversized observations before mkdir', async t => {
  const root = await temporary(t)
  const dest = join(root, 'new')
  const value = observed('one.bin', Buffer.from('a'), 'application/octet-stream')
  for (const bad of ['YR==', 'YQ=\n', 'YQ', '!!!!']) {
    await assert.rejects(exportMrr({ ...value, 'content-base64': bad }, dest), { code: 'invalid-observation-bytes' })
  }
  for (const [bytes, sha256, code] of [
    [0, value.representation.blob.sha256, 'invalid-observation-bytes'],
    [1, `sha256:${'a'.repeat(64)}`, 'observation-checksum-mismatch'],
    [twoMiB + 1, value.representation.blob.sha256, 'invalid-file-observation'],
  ]) {
    await assert.rejects(exportMrr({ ...value, representation: { ...value.representation, blob: { sha256, bytes } } }, dest), { code })
  }
  await absent(dest)
})

test('offline verify rejects package corruption and will not restore an unverified payload', async t => {
  const root = await temporary(t)
  const observation = observed('note.md', md)
  for (const name of names) {
    const pkg = join(root, `pkg-${name}`)
    const dest = join(root, 'not-created')
    await exportMrr(observation, pkg)
    const path = join(pkg, name)
    const bytes = await readFile(path)
    bytes[0] ^= 0x01
    await writeFile(path, bytes)
    await assert.rejects(verifyMrr(pkg), { code: 'mrr-checksum-mismatch', message: new RegExp(name.replace('.', '\\.')) })
    await assert.rejects(restoreMrr(pkg, dest), { code: 'mrr-checksum-mismatch' })
    await absent(dest)
  }
  const pkg = join(root, 'new-sums-but-wrong-observation')
  await exportMrr(observation, pkg)
  await writeFile(join(pkg, 'data'), Buffer.from('rewritten'))
  await writeFile(join(pkg, 'SHA256SUMS'), await calculatedSums(pkg))
  await assert.rejects(verifyMrr(pkg), { code: 'mrr-checksum-mismatch', message: /observation manifest/ })
})

test('verify bounds package sizes and rejects missing, extra, and non-regular members', async t => {
  const root = await temporary(t)
  const observation = observed('note.md', md)
  const tamper = [
    pkg => unlink(join(pkg, 'SHA256SUMS')),
    pkg => writeFile(join(pkg, 'unused'), 'unexpected'),
    async pkg => { await unlink(join(pkg, 'data')); await mkdir(join(pkg, 'data')) },
    pkg => truncate(join(pkg, 'data'), twoMiB + 1),
    pkg => truncate(join(pkg, 'manifest.json'), 32 * 1024 + 1),
    pkg => truncate(join(pkg, 'README.md'), 8 * 1024 + 1),
    pkg => truncate(join(pkg, 'SHA256SUMS'), 1025),
  ]
  for (const [i, alter] of tamper.entries()) {
    const pkg = join(root, `pkg-${i}`)
    await exportMrr(observation, pkg)
    await alter(pkg)
    await assert.rejects(verifyMrr(pkg), { code: 'invalid-mrr-package' })
  }
})

test('unsafe manifest locators and checksum filenames are refused even with rehashed contents', async t => {
  const root = await temporary(t)
  const pkg = join(root, 'package')
  const dest = join(root, 'not-created')
  await exportMrr(observed('note.md', md), pkg)
  const filename = join(pkg, 'manifest.json')
  const manifest = JSON.parse(await readFile(filename, 'utf8'))
  for (const path of ['../escape.md', 'nested/../escape.md', '/escape.md', join(root, 'escape.md'), 'C:escape.md',
    'nested\\escape.md', 'nested//escape.md', 'nested/.secret/note.md', 'NUL.md', 'LPT².md', 'dir /note.md',
    'payload.md:stream', 'nested/weird\u0000name.md', `${'sub/'.repeat(64)}note.md`, `${'한'.repeat(86)}.md`]) {
    await writeFile(filename, JSON.stringify({ ...manifest, observation: { ...manifest.observation, locator: { space: 'synthetic', path } } }))
    await writeFile(join(pkg, 'SHA256SUMS'), await calculatedSums(pkg))
    await assert.rejects(verifyMrr(pkg), { code: 'invalid-mrr-package' }, path)
    await assert.rejects(restoreMrr(pkg, dest), { code: 'invalid-mrr-package' }, path)
    await absent(dest)
  }
  await writeFile(filename, JSON.stringify({ ...manifest, data: '../outside.md' }))
  await writeFile(join(pkg, 'SHA256SUMS'), await calculatedSums(pkg))
  await assert.rejects(verifyMrr(pkg), { code: 'invalid-mrr-package', message: /manifest/ })
  await writeFile(filename, JSON.stringify(manifest))
  const sums = await calculatedSums(pkg)
  await writeFile(join(pkg, 'SHA256SUMS'), sums.replace('  data\n', '  ../outside.md\n'))
  await assert.rejects(verifyMrr(pkg), { code: 'invalid-mrr-package', message: /unexpected.*member/ })
})

test('destinations remain exclusive and no restore modifies its source package', async t => {
  const root = await temporary(t)
  const observation = observed('nested/note.md', md)
  const pkg = join(root, 'package')
  const destination = join(root, 'existing')
  await exportMrr(observation, pkg)
  await mkdir(destination)
  await writeFile(join(destination, 'sentinel'), 'unchanged')
  await assert.rejects(exportMrr(observation, pkg), { code: 'mrr-destination-exists' })
  await assert.rejects(restoreMrr(pkg, destination), { code: 'mrr-destination-exists' })
  await assert.rejects(restoreMrr(pkg, join(destination, 'sentinel')), { code: 'mrr-destination-exists' })
  await assert.rejects(restoreMrr(pkg, join(pkg, 'new')), { code: 'mrr-destination-invalid', message: /inside the source/ })
  await assert.rejects(restoreMrr(pkg, join(root, 'missing-parent', 'new')), { code: 'mrr-destination-invalid' })
  assert.deepEqual(await readdir(destination), ['sentinel'])
  assert.equal(await readFile(join(destination, 'sentinel'), 'utf8'), 'unchanged')
  assert.equal((await verifyMrr(pkg)).status, 'verified')
})

test('package and destination links are refused, without touching the link targets', { skip: process.platform === 'win32' }, async t => {
  const root = await temporary(t)
  const observation = observed('note.md', md)
  const realParent = join(root, 'real-parent')
  await mkdir(realParent)
  const pkg = join(realParent, 'package')
  const packageLink = join(root, 'package-link')
  const parentLink = join(root, 'parent-link')
  const outsideFile = join(root, 'outside-file')
  await exportMrr(observation, pkg)
  await symlink(pkg, packageLink, 'dir')
  await symlink(realParent, parentLink, 'dir')
  await assert.rejects(verifyMrr(packageLink), { code: 'invalid-mrr-package', message: /symlink/ })
  await assert.rejects(verifyMrr(join(parentLink, 'package')), { code: 'invalid-mrr-package', message: /symlink/ })
  await assert.rejects(exportMrr(observation, join(parentLink, 'not-created')), { code: 'mrr-destination-invalid', message: /symlink/ })
  await assert.rejects(restoreMrr(pkg, join(parentLink, 'not-created')), { code: 'mrr-destination-invalid', message: /symlink/ })
  await assert.rejects(restoreMrr(pkg, packageLink), { code: 'mrr-destination-exists' })
  await absent(join(realParent, 'not-created'))

  const data = join(pkg, 'data')
  await writeFile(outsideFile, md)
  await unlink(data)
  await symlink(outsideFile, data)
  await assert.rejects(verifyMrr(pkg), { code: 'invalid-mrr-package', message: /regular file, not a link/ })
  await unlink(data)
  await link(outsideFile, data)
  await assert.rejects(verifyMrr(pkg), { code: 'invalid-mrr-package', message: /regular file, not a link/ })
  assert.deepEqual(await readFile(outsideFile), md)
})

test('diff labels two observations and reports a bounded exact Markdown changed block without inferring identity', async t => {
  const root = await temporary(t)
  const a = await exportMrr(observed('note.md', md), join(root, 'a'))
  const b = await exportMrr(observed('note.md', Buffer.from('\uFEFF# 계획\r\nnew\r\n')), join(root, 'b'))
  const again = await exportMrr(observed('note.md', md), join(root, 'a-again'))
  const other = await exportMrr(observed('other.md', md), join(root, 'other'))
  const diff = await diffMrr(a.package, b.package)
  assert.deepEqual(diff.before, { package: a.package, observation: a.observation })
  assert.deepEqual(diff.after, { package: b.package, observation: b.observation })
  assert.equal(diff['same-content'], false)
  assert.equal(diff['same-locator'], true)
  assert.deepEqual(diff.comparison, {
    kind: 'markdown', before: { line: 2, 'line-count': 1, text: '동해 🌊 e\u0301\r\n' }, after: { line: 2, 'line-count': 1, text: 'new\r\n' },
  })
  const back = await diffMrr(a.package, again.package)
  assert.equal(back['same-content'], true)
  assert.equal(back['same-locator'], true)
  assert.notEqual(back.before.observation['observation-id'], back.after.observation['observation-id'])
  const elsewhere = await diffMrr(a.package, other.package)
  assert.equal(elsewhere['same-content'], true)
  assert.equal(elsewhere['same-locator'], false)
  assert.match(elsewhere.note, /do not establish identity.*no rename, deletion or revision is inferred/)
})

test('diff uses digest-level diagnostics for binary, large or invalid Markdown; invalid text restores unchanged', async t => {
  const root = await temporary(t)
  const a = await exportMrr(observed('before.md', md), join(root, 'a'))
  const examples = [
    ['after.bin', Buffer.from([0, 255]), 'application/octet-stream', /not Markdown/],
    ['after.md', Buffer.alloc(32 * 1024 + 1, 0x61), 'text/markdown', /limited to 32 KiB/],
    ['after.md', Buffer.from([0xed, 0xa0, 0xbd]), 'text/markdown', /invalid UTF-8/],
    ['after.md', Buffer.from([0x61, 0, 0x62]), 'text/markdown', /contains NUL/],
  ]
  for (const [i, [path, data, format, reason]] of examples.entries()) {
    const b = await exportMrr(observed(path, data, format), join(root, `b-${i}`))
    const diff = await diffMrr(a.package, b.package)
    assert.equal(diff['same-content'], false)
    assert.equal(diff.comparison.kind, 'digest')
    assert.match(diff.comparison.reason, reason)
    assert.equal(diff.after.observation.representation.blob.sha256, `sha256:${hex(data)}`)
    const restored = await restoreMrr(b.package, join(root, `restored-${i}`))
    assert.deepEqual(await readFile(restored.file), data)
  }
})
