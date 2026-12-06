/**
 * Builds the quicksilver workbench client.
 *
 * JS (Lit + CodeMirror + Zag) through esbuild, CSS through the Tailwind 4
 * CLI (daisyUI plugin). Output goes to client/dist and is served by the qs
 * server; it is a build artifact and is gitignored.
 */
import { build } from 'esbuild'
import { spawnSync } from 'node:child_process'
import { cp, mkdir, rm } from 'node:fs/promises'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'

const REPO = fileURLToPath(new URL('..', import.meta.url))
const CLIENT = join(REPO, 'client')
const DIST = join(CLIENT, 'dist')

await rm(DIST, { recursive: true, force: true })
await mkdir(DIST, { recursive: true })

// Compile squint core helpers before esbuild consumes them.
const GENERATED = join(CLIENT, 'src/generated')
await rm(GENERATED, { recursive: true, force: true })
await mkdir(GENERATED, { recursive: true })
const squint = spawnSync(
  process.execPath,
  [join(REPO, 'node_modules/squint-cljs/node_cli.js'), 'compile', 'core/when.cljs', '--output-dir', 'src/generated'],
  { cwd: CLIENT, stdio: 'inherit' },
)
if (squint.status !== 0) process.exit(squint.status ?? 1)

await build({
  entryPoints: [join(CLIENT, 'src/main.js')],
  bundle: true,
  format: 'esm',
  target: ['es2022'],
  jsx: 'automatic',
  outfile: join(DIST, 'app.js'),
  minify: true,
  sourcemap: true,
  define: { 'process.env.NODE_ENV': '"production"' },
})

const tailwind = spawnSync(
  join(REPO, 'node_modules/.bin/tailwindcss'),
  ['-i', join(CLIENT, 'styles/input.css'), '-o', join(DIST, 'app.css'), '--minify'],
  { cwd: REPO, stdio: 'inherit' },
)
if (tailwind.status !== 0) {
  process.exit(tailwind.status ?? 1)
}

await cp(join(CLIENT, 'index.html'), join(DIST, 'index.html'))

// PWA shell: manifest + service worker at the root, icons under /assets/pwa.
await cp(join(CLIENT, 'public/manifest.webmanifest'), join(DIST, 'manifest.webmanifest'))
await cp(join(CLIENT, 'public/sw.js'), join(DIST, 'sw.js'))
await mkdir(join(DIST, 'pwa'), { recursive: true })
await cp(join(CLIENT, 'public/icons'), join(DIST, 'pwa'), { recursive: true })

console.log(`client built → ${DIST}`)
