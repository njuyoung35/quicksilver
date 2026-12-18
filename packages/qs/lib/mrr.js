import { createHash } from 'node:crypto'
import { constants } from 'node:fs'
import { lstat, mkdir, open, opendir, unlink, writeFile } from 'node:fs/promises'
import { dirname, join, parse, resolve, sep } from 'node:path'
import { QsError } from './client.js'
import { hasFields, isFileObservation, MAX_FILE_BYTES, MAX_OBSERVATION_METADATA_BYTES, observationPathParts } from './file-observation.js'

const MANIFEST = 'manifest.json'
const README = 'README.md'
const DATA = 'data'
const SUMS = 'SHA256SUMS'
const MEMBERS = [README, MANIFEST, DATA]
const PACKAGE_NAMES = new Set([...MEMBERS, SUMS])
const MAX_README_BYTES = 8 * 1024
const MAX_MARKDOWN_DIFF_BYTES = 32 * 1024
const utf8 = new TextDecoder('utf-8', { fatal: true, ignoreBOM: true })

function sha256 (bytes) {
  return createHash('sha256').update(bytes).digest('hex')
}

function originalParts (observation, code) {
  const parts = observationPathParts(observation.locator.path)
  if (!parts || parts.length > 64 || parts.some(part => Buffer.byteLength(part) > 255)) {
    throw new QsError('original path is not a portable recovery path (max. 64 components and 255 UTF-8 bytes per component)', { code })
  }
  return parts
}

function observationBytes (value) {
  if (!isFileObservation(value, true)) {
    throw new QsError('export requires one v1 file observation including bytes', { code: 'invalid-file-observation' })
  }
  const { 'content-base64': encoded, ...observation } = value
  originalParts(observation, 'invalid-file-observation')
  const blob = observation.representation.blob
  if (encoded.length !== 4 * Math.ceil(blob.bytes / 3)) {
    throw new QsError('observed base64 does not match the declared byte length', { code: 'invalid-observation-bytes' })
  }
  const data = Buffer.from(encoded, 'base64')
  if (data.length !== blob.bytes || data.toString('base64') !== encoded) {
    throw new QsError('observed bytes are not canonical base64 of the declared length', { code: 'invalid-observation-bytes' })
  }
  if (`sha256:${sha256(data)}` !== blob.sha256) {
    throw new QsError('observed bytes do not match the reported SHA-256', { code: 'observation-checksum-mismatch' })
  }
  return { observation, data }
}

function readme (observation) {
  return Buffer.from(`# Quicksilver single-file recovery package (pilot)

This directory contains one observed file. \`data\` is the exact original byte sequence (no text conversion).
\`manifest.json\` records the observation ID, time, locator and byte digest.

Original locator (Space name and Space-relative path):

    ${JSON.stringify(observation.locator)}

Run \`qs artifact verify <package>\` to check the manifest, README and data against \`SHA256SUMS\`.
Checksums detect accidental changes; they do not authenticate the observation or its provenance.
Use \`qs artifact restore <package> --out NEW_DIR\` to recover the original relative path under a new directory.
This is not a Space, PIM, access-control or revision-history backup.
`)
}

function localPath (path) {
  if (typeof path !== 'string' || !path || !path.isWellFormed() || path.includes('\0')) throw new Error('a local path is required')
  return resolve(path)
}

async function directoryWithoutLinks (path, forbiddenAncestor) {
  const { root } = parse(path)
  let current = root
  const check = async () => {
    const info = await lstat(current, { bigint: true })
    if (!info.isDirectory()) throw new Error(`${JSON.stringify(current)} is not a directory or is a symlink`)
    if (forbiddenAncestor && info.dev === forbiddenAncestor.dev && info.ino === forbiddenAncestor.ino) {
      throw new Error('destination must not be inside the source package')
    }
    return info
  }
  let info = await check()
  for (const part of path.slice(root.length).split(sep).filter(Boolean)) {
    current = join(current, part)
    info = await check()
  }
  return info
}

async function newDirectory (path, forbiddenAncestor) {
  let root
  try {
    root = localPath(path)
    await directoryWithoutLinks(dirname(root), forbiddenAncestor)
    await mkdir(root, { mode: 0o700 })
  } catch (error) {
    if (error.code === 'EEXIST') {
      throw new QsError(`destination ${JSON.stringify(root)} already exists; choose a new directory`, { code: 'mrr-destination-exists' })
    }
    throw new QsError(`cannot create a new destination directory: ${error.message}`, { code: 'mrr-destination-invalid' })
  }
  return root
}

function writeNew (path, bytes) {
  return writeFile(path, bytes, { flag: 'wx', mode: 0o600 })
}

export async function exportMrr (value, destination) {
  const { observation, data } = observationBytes(value)
  const files = {
    [README]: readme(observation),
    [MANIFEST]: Buffer.from(JSON.stringify({ 'mrr/version': 1, observation }, null, 2) + '\n'),
    [DATA]: data,
  }
  const sums = MEMBERS.map(name => `${sha256(files[name])}  ${name}\n`).join('')
  const root = await newDirectory(destination)
  try {
    for (const name of MEMBERS) await writeNew(join(root, name), files[name])
    // Required for verification, and written last so an interrupted export is not a package.
    await writeNew(join(root, SUMS), sums)
  } catch (error) {
    throw new QsError(`export to ${JSON.stringify(root)} is incomplete and not a valid package: ${error.message}`, { code: 'mrr-export-incomplete' })
  }
  return { status: 'exported', package: root, observation }
}

function sameVersion (a, b) {
  return a.dev === b.dev && a.ino === b.ino && a.size === b.size && a.mtimeNs === b.mtimeNs && a.ctimeNs === b.ctimeNs
}

function assertRegular (info, name, limit) {
  if (!info.isFile() || info.nlink !== 1n) throw new Error(`${name} must be a regular file, not a link`)
  if (info.size > BigInt(limit)) throw new Error(`${name} exceeds ${limit} bytes`)
}

async function readMember (root, name, limit) {
  const path = join(root, name)
  const before = await lstat(path, { bigint: true })
  assertRegular(before, name, limit)
  // O_NONBLOCK prevents a racing swap to a FIFO from blocking open before we check the descriptor.
  const flags = constants.O_RDONLY | (constants.O_NOFOLLOW ?? 0) | (constants.O_NONBLOCK ?? 0)
  const handle = await open(path, flags)
  try {
    const info = await handle.stat({ bigint: true })
    assertRegular(info, name, limit)
    if (!sameVersion(before, info)) throw new Error(`${name} changed before reading`)

    // Read at most the checked size plus one byte, to detect growth without an unbounded readFile.
    const size = Number(info.size)
    const buffer = Buffer.alloc(size + 1)
    let offset = 0
    while (offset < buffer.length) {
      const { bytesRead } = await handle.read(buffer, offset, buffer.length - offset, offset)
      if (!bytesRead) break
      offset += bytesRead
    }
    if (offset !== size || !sameVersion(info, await handle.stat({ bigint: true }))) {
      throw new Error(`${name} changed during reading`)
    }
    return buffer.subarray(0, offset)
  } finally {
    await handle.close()
  }
}

function checkSums (raw, files) {
  // Interpret only three fixed names, never a path supplied by a checksum file or manifest.
  const lines = utf8.decode(raw).split('\n')
  if (lines.length !== MEMBERS.length + 1 || lines.pop() !== '') throw new Error('SHA256SUMS is missing entries or malformed')
  const seen = new Set()
  for (const line of lines) {
    const match = /^([0-9a-f]{64})  (README\.md|manifest\.json|data)$/.exec(line)
    if (!match || match[0] !== line || seen.has(match[2])) throw new Error('SHA256SUMS has an unexpected or duplicate member')
    const [, hex, name] = match
    seen.add(name)
    if (hex !== sha256(files[name])) {
      throw new QsError(`${name} does not match SHA256SUMS`, { code: 'mrr-checksum-mismatch' })
    }
  }
}

async function readMrr (path) {
  let root
  try {
    root = localPath(path)
    const before = await directoryWithoutLinks(root)
    const names = new Set()
    for await (const entry of await opendir(root)) {
      if (!PACKAGE_NAMES.has(entry.name) || names.has(entry.name)) {
        throw new Error(`unexpected package member ${JSON.stringify(entry.name)}`)
      }
      names.add(entry.name)
    }
    if (names.size !== PACKAGE_NAMES.size) throw new Error('package is incomplete (requires README.md, manifest.json, SHA256SUMS and data)')

    const sums = await readMember(root, SUMS, 1024)
    const files = {
      [README]: await readMember(root, README, MAX_README_BYTES),
      [MANIFEST]: await readMember(root, MANIFEST, MAX_OBSERVATION_METADATA_BYTES),
      [DATA]: await readMember(root, DATA, MAX_FILE_BYTES),
    }
    if (!sameVersion(before, await directoryWithoutLinks(root))) throw new Error('package directory changed during reading')
    checkSums(sums, files)

    let manifest
    try { manifest = JSON.parse(utf8.decode(files[MANIFEST])) } catch {
      throw new Error('manifest.json must contain valid UTF-8 JSON')
    }
    if (!hasFields(manifest, ['mrr/version', 'observation']) || manifest['mrr/version'] !== 1 || !isFileObservation(manifest.observation)) {
      throw new Error('manifest must describe one original v1 file observation and no other fields')
    }
    if (!utf8.decode(files[README]).trim()) throw new Error('README.md must contain UTF-8 text')
    const { observation } = manifest
    const parts = originalParts(observation, 'invalid-mrr-package')
    const blob = observation.representation.blob
    const data = files[DATA]
    if (data.length !== blob.bytes || `sha256:${sha256(data)}` !== blob.sha256) {
      throw new QsError('data size or SHA-256 does not match the observation manifest', { code: 'mrr-checksum-mismatch' })
    }
    return { package: root, observation, parts, data, directory: before }
  } catch (error) {
    if (error instanceof QsError) throw error
    throw new QsError(`invalid package ${JSON.stringify(root ?? path)}: ${error.message}`, { code: 'invalid-mrr-package' })
  }
}

export async function verifyMrr (path) {
  const { package: root, observation } = await readMrr(path)
  return { status: 'verified', package: root, observation }
}

export async function restoreMrr (path, destination) {
  const { package: source, observation, parts, data, directory: sourceDirectory } = await readMrr(path)
  const root = await newDirectory(destination, sourceDirectory)
  // Only this private, exclusively created directory is used for the restore.
  const marker = join(root, '.mrr-incomplete')
  let file
  try {
    await writeNew(marker, 'This restore is incomplete. Retry into a new destination.\n')
    let directory = root
    for (const part of parts.slice(0, -1)) {
      directory = join(directory, part)
      await mkdir(directory, { mode: 0o700 })
    }
    file = join(directory, parts.at(-1))
    await writeNew(file, data)
    await unlink(marker)
  } catch (error) {
    throw new QsError(`restore to ${JSON.stringify(root)} is incomplete; retry into a new directory: ${error.message}`, { code: 'mrr-restore-incomplete' })
  }
  return { status: 'restored', package: source, output: root, file, observation }
}

function changedBlock (before, after) {
  // Leave line terminators (and any decoded BOM) in the display lines, including the final line.
  const lines = text => text.match(/[^\r\n]*(?:\r\n|\r|\n)|[^\r\n]+$/g) ?? []
  const a = lines(before)
  const b = lines(after)
  let first = 0
  let endA = a.length
  let endB = b.length
  while (first < endA && first < endB && a[first] === b[first]) first += 1
  while (endA > first && endB > first && a[endA - 1] === b[endB - 1]) { endA -= 1; endB -= 1 }
  return {
    kind: 'markdown',
    before: { line: first + 1, 'line-count': endA - first, text: a.slice(first, endA).join('') },
    after: { line: first + 1, 'line-count': endB - first, text: b.slice(first, endB).join('') },
  }
}

function comparison (before, after, sameContent) {
  if ([before, after].some(({ observation }) => observation.representation.format !== 'text/markdown')) {
    return { kind: 'digest', reason: 'one or both observations are not Markdown' }
  }
  if ([before, after].some(({ data }) => data.length > MAX_MARKDOWN_DIFF_BYTES)) {
    return { kind: 'digest', reason: 'Markdown text diff is limited to 32 KiB per observation' }
  }
  let a, b
  try { a = utf8.decode(before.data) } catch { return { kind: 'digest', reason: 'before observation contains invalid UTF-8; bytes were not converted' } }
  try { b = utf8.decode(after.data) } catch { return { kind: 'digest', reason: 'after observation contains invalid UTF-8; bytes were not converted' } }
  if (a.includes('\0') || b.includes('\0')) {
    return { kind: 'digest', reason: `${a.includes('\0') ? 'before' : 'after'} Markdown contains NUL; bytes were not converted` }
  }
  return sameContent ? { kind: 'digest', reason: 'matching bytes' } : changedBlock(a, b)
}

export async function diffMrr (beforePath, afterPath) {
  const before = await readMrr(beforePath)
  const after = await readMrr(afterPath)
  const sameContent = before.data.equals(after.data)
  const a = before.observation.locator
  const b = after.observation.locator
  return {
    status: 'compared',
    before: { package: before.package, observation: before.observation },
    after: { package: after.package, observation: after.observation },
    'same-content': sameContent,
    'same-locator': a.space === b.space && a.path === b.path,
    comparison: comparison(before, after, sameContent),
    note: 'Comparison is limited to these two observations. Locator equality compares Space names and paths, not server identity. Matching bytes do not establish identity; no rename, deletion or revision is inferred.',
  }
}
