import test from 'node:test'
import assert from 'node:assert/strict'
import { createServer } from 'node:http'
import { QsClient } from '../lib/client.js'

test('sends a bearer token and reads EDN', async () => {
  let seen
  const server = createServer((req, res) => {
    seen = req.headers.authorization
    res.writeHead(200, { 'content-type': 'application/edn' })
    res.end('{:spaces [{:name "monospace"}]}')
  })
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve))
  const { port } = server.address()
  const client = new QsClient({ url: `http://127.0.0.1:${port}`, token: 'secret', space: 'monospace' })
  const value = await client.spaces()
  assert.equal(seen, 'Bearer secret')
  assert.deepEqual(value, { spaces: [{ name: 'monospace' }] })
  await new Promise((resolve) => server.close(resolve))
})

test('surfaces EDN API errors', async () => {
  const server = createServer((req, res) => {
    res.writeHead(409, { 'content-type': 'application/edn' })
    res.end('{:error/code :revision-conflict :error/message "conflict"}')
  })
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve))
  const { port } = server.address()
  const client = new QsClient({ url: `http://127.0.0.1:${port}`, space: 'monospace' })
  await assert.rejects(client.space('monospace'), (error) => {
    assert.equal(error.status, 409)
    assert.equal(error.code, 'revision-conflict')
    return true
  })
  await new Promise((resolve) => server.close(resolve))
})
