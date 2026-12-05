/**
 * Generates the PWA icons (no native image dependencies).
 * A dark square with a silver ring and slash; safe for maskable assets.
 */
import { mkdirSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { deflateSync } from 'node:zlib'

const ROOT = fileURLToPath(new URL('..', import.meta.url))
const OUT = join(ROOT, 'client/public/icons')

const BG = [15, 17, 23, 255]
const FG = [232, 234, 240, 255]

function crc32 (buffer) {
  let crc = 0xffffffff
  for (const byte of buffer) {
    crc ^= byte
    for (let bit = 0; bit < 8; bit += 1) {
      crc = (crc >>> 1) ^ (0xedb88320 & -(crc & 1))
    }
  }
  return (crc ^ 0xffffffff) >>> 0
}

function chunk (type, data) {
  const length = Buffer.alloc(4)
  length.writeUInt32BE(data.length)
  const typeBuffer = Buffer.from(type)
  const crc = Buffer.alloc(4)
  crc.writeUInt32BE(crc32(Buffer.concat([typeBuffer, data])))
  return Buffer.concat([length, typeBuffer, data, crc])
}

function png (width, height, rgba) {
  const signature = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10])
  const ihdr = Buffer.alloc(13)
  ihdr.writeUInt32BE(width, 0)
  ihdr.writeUInt32BE(height, 4)
  ihdr[8] = 8
  ihdr[9] = 6
  const raw = Buffer.alloc((width * 4 + 1) * height)
  for (let y = 0; y < height; y += 1) {
    raw[y * (width * 4 + 1)] = 0
    rgba.copy(raw, y * (width * 4 + 1) + 1, y * width * 4, (y + 1) * width * 4)
  }
  return Buffer.concat([
    signature,
    chunk('IHDR', ihdr),
    chunk('IDAT', deflateSync(raw, { level: 9 })),
    chunk('IEND', Buffer.alloc(0)),
  ])
}

function distanceToSegment (x, y, x1, y1, x2, y2) {
  const dx = x2 - x1
  const dy = y2 - y1
  const length = dx * dx + dy * dy
  const t = Math.max(0, Math.min(1, ((x - x1) * dx + (y - y1) * dy) / length))
  return Math.hypot(x - (x1 + t * dx), y - (y1 + t * dy))
}

function icon (size) {
  const data = Buffer.alloc(size * size * 4)
  const radius = 0.3
  const ring = 0.032
  const slash = 0.035
  for (let y = 0; y < size; y += 1) {
    for (let x = 0; x < size; x += 1) {
      let covered = 0
      for (const sx of [0.25, 0.75]) {
        for (const sy of [0.25, 0.75]) {
          const nx = (x + sx) / size
          const ny = (y + sy) / size
          const ringHit = Math.abs(Math.hypot(nx - 0.5, ny - 0.5) - radius) < ring
          const slashHit = distanceToSegment(nx, ny, 0.64, 0.36, 0.40, 0.62) < slash
          if (ringHit || slashHit) covered += 1
        }
      }
      const alpha = covered / 4
      const offset = (y * size + x) * 4
      for (let i = 0; i < 3; i += 1) {
        data[offset + i] = Math.round(BG[i] * (1 - alpha) + FG[i] * alpha)
      }
      data[offset + 3] = 255
    }
  }
  return png(size, size, data)
}

mkdirSync(OUT, { recursive: true })
for (const size of [192, 512]) {
  writeFileSync(join(OUT, `icon-${size}.png`), icon(size))
}
writeFileSync(join(OUT, 'icon.svg'), `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512">
  <rect width="512" height="512" fill="#0f1117"/>
  <circle cx="256" cy="256" r="154" fill="none" stroke="#e8eaf0" stroke-width="32"/>
  <path d="M328 184 L208 320" stroke="#e8eaf0" stroke-width="36" stroke-linecap="round"/>
</svg>
`)
console.log(`PWA icons written to ${OUT}`)
