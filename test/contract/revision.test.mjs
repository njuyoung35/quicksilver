import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { delimiter, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { test } from 'node:test'

const root = fileURLToPath(new URL('../../', import.meta.url))

test('Git revision store preserves Markdown bytes and publishes linear snapshots', { timeout: 30_000 }, () => {
  if (spawnSync('git', ['--version'], { encoding: 'utf8' }).status !== 0) {
    assert.fail('git is required for the revision contract')
  }
  const classpath = [
    join(root, 'packages/qs-revision/src'),
    join(root, 'packages/qs-host/src'),
  ].join(delimiter)
  const result = spawnSync(process.execPath, [
    join(root, 'node_modules/nbb/cli.js'),
    '-cp', classpath,
    join(root, 'test/contract/revision_contract.cljs'),
  ], { cwd: root, encoding: 'utf8', timeout: 25_000 })
  assert.equal(result.status, 0, `${result.stdout}\n${result.stderr}`)
  assert.match(result.stdout, /revision contract passed/)
})
