/**
 * Builds the quicksilver workbench client.
 *
 * JS (React + CodeMirror + Radix) through esbuild, CSS through the Tailwind 4
 * CLI (daisyUI plugin). Output goes to client/dist and is served by the qs
 * server; it is a build artifact and is gitignored.
 */
import { build } from 'esbuild'
import { spawnSync } from 'node:child_process'
import { cp, mkdir } from 'node:fs/promises'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'

const REPO = fileURLToPath(new URL('..', import.meta.url))
const CLIENT = join(REPO, 'client')
const DIST = join(CLIENT, 'dist')

await mkdir(DIST, { recursive: true })

await build({
  entryPoints: [join(CLIENT, 'src/main.jsx')],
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
console.log(`client built → ${DIST}`)
