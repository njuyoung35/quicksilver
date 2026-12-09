import { basename, dirname, join } from 'node:path'
import { start } from '../../../../bundles/qs-server/boot.mjs'

const [root] = process.argv.slice(2)
if (!process.connected || !root || !basename(dirname(root)).startsWith('qs-journal-v1-')) {
  throw new Error('Journal test server requires the generated temporary root and a parent IPC channel')
}
const handle = await start({
  host: '127.0.0.1', port: 0, root, profile: 'server',
  spacesFile: join(root, 'spaces.edn'),
})
if (!process.connected) await handle.stop()
else {
  process.once('disconnect', () => handle.stop())
  process.send({ port: handle.port })
}
