import { createHash } from 'node:crypto'
import { readFile, writeFile } from 'node:fs/promises'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'

const publicDir = fileURLToPath(new URL('../public/', import.meta.url))
const templateFile = fileURLToPath(new URL('./pwa-sw.template.js', import.meta.url))
const shellFiles = [
  'index.html',
  'ui-base.css',
  'workbench.css',
  'js/main.js',
  'manifest.webmanifest',
  'pwa/pwa-icon-192x192.png',
  'pwa/qs-brand-light-1024.png',
  'pwa/qs-brand-dark-1024.png',
  'pwa/pwa-icon-512x512.png',
  'pwa/pwa-maskable-512x512.png',
  'pwa/pwa-light-192x192.png',
  'pwa/pwa-light-512x512.png',
  'pwa/pwa-light-maskable-512x512.png',
  'pwa/favicon.ico',
  'pwa/favicon-light-16x16.png',
  'pwa/favicon-light-32x32.png',
  'pwa/apple-touch-icon-180x180.png',
]

const hash = createHash('sha256')
for (const file of shellFiles) {
  const bytes = await readFile(join(publicDir, file))
  if (bytes.length === 0) throw new Error(`PWA shell asset is empty: ${file}`)
  hash.update(file).update('\0').update(bytes)
}
const version = hash.digest('hex').slice(0, 12)
const template = await readFile(templateFile, 'utf8')
if (!template.includes('__QS_CACHE_VERSION__')) throw new Error('PWA template has no cache placeholder')
await writeFile(join(publicDir, 'sw.js'), template.replaceAll('__QS_CACHE_VERSION__', version))

const manifest = JSON.parse(await readFile(join(publicDir, 'manifest.webmanifest'), 'utf8'))
if (manifest.start_url !== '/' || manifest.scope !== '/' || manifest.display !== 'standalone') {
  throw new Error('PWA manifest must be an installable root-scoped standalone app')
}
if (!Array.isArray(manifest.icons) || manifest.icons.length === 0) throw new Error('PWA manifest has no icons')
console.log(`PWA shell generated: qs-workbench-${version}`)
