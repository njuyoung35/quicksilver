import { chmodSync, existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { homedir } from 'node:os'
import { dirname, join } from 'node:path'

export const DEFAULT_URL = 'https://qs.crayfish-hapatonic.ts.net'

export function configPath () {
  if (process.env.QS_CONFIG) return process.env.QS_CONFIG
  const base = process.env.XDG_CONFIG_HOME || join(homedir(), '.config')
  return join(base, 'qs', 'config.json')
}

export function loadConfig () {
  let saved = {}
  const file = configPath()
  if (existsSync(file)) {
    try { saved = JSON.parse(readFileSync(file, 'utf8')) } catch (error) {
      throw new Error(`cannot read ${file}: ${error.message}`)
    }
  }
  return {
    url: process.env.QS_URL || saved.url || DEFAULT_URL,
    token: process.env.QS_TOKEN || saved.token || '',
    space: process.env.QS_SPACE || saved.space || '',
    ...saved,
    ...(process.env.QS_URL ? { url: process.env.QS_URL } : {}),
    ...(process.env.QS_TOKEN ? { token: process.env.QS_TOKEN } : {}),
    ...(process.env.QS_SPACE ? { space: process.env.QS_SPACE } : {}),
  }
}

export function saveConfig (value) {
  const file = configPath()
  mkdirSync(dirname(file), { recursive: true })
  writeFileSync(file, JSON.stringify(value, null, 2) + '\n', { mode: 0o600 })
  try { chmodSync(file, 0o600) } catch {}
  return file
}
