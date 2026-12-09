import assert from 'node:assert/strict'
import { readFile, readdir } from 'node:fs/promises'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { test } from 'node:test'

const root = fileURLToPath(new URL('../../packages/qs-core/src/qs/core/', import.meta.url))

async function files(dir) {
  const result = []
  for (const entry of await readdir(dir, { withFileTypes: true })) {
    const path = join(dir, entry.name)
    if (entry.isDirectory()) result.push(...await files(path))
    else result.push(path)
  }
  return result
}

test('pure core has no host, browser, PIM, UI, or workbench imports', async () => {
  const forbidden = /(?:node:|qs\.(?:ui|workbench|pim|spaces|commands|runtime|fs|http|modules|objects)\b|\bDOM\b|\bZag\b)/
  const found = []
  for (const path of await files(root)) {
    const text = await readFile(path, 'utf8')
    for (const [index, line] of text.split('\n').entries()) {
      if (forbidden.test(line)) found.push(`${path}:${index + 1}: ${line.trim()}`)
    }
  }
  assert.deepEqual(found, [])
})
