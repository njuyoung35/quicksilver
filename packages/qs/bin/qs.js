#!/usr/bin/env node
import { readFile } from 'node:fs/promises'
import { randomUUID } from 'node:crypto'
import { QsClient, QsError } from '../lib/client.js'
import { loadConfig, saveConfig, DEFAULT_URL } from '../lib/config.js'

const HELP = `qs — Quicksilver PIM CLI

usage:
  qs login --url <url> --token <token> [--space <name>]
  qs status
  qs spaces
  qs space [name]
  qs vocab [--space name]
  qs records get <id> [--revision rev | --at-seq N] [--space name]
  qs records query [--body EDN | --file FILE | --type TYPE] [--tag TAG] [--space name]
  qs preview --file ops.edn [--space name]
  qs commit <preview-id> <preview-digest> [--operation-id uuid] [--space name]
  qs changes [--after N] [--space name]
  qs blob put <file> [--sha sha256:...] [--space name]
  qs blob get <sha256> [--out FILE] [--space name]
  qs resolve <qs://space/name/...>
  qs objects [--space name]
  qs model [--space name]
  qs pages [--space name]
  qs page <path> [--space name]
  qs mcp                         start the MCP stdio server
  qs help

Environment: QS_URL, QS_TOKEN, QS_SPACE, QS_CONFIG
Default URL: ${DEFAULT_URL}
`

function args (argv) {
  const flags = {}
  const positional = []
  for (let i = 0; i < argv.length; i += 1) {
    const value = argv[i]
    if (value.startsWith('--')) {
      const [key, inline] = value.slice(2).split('=', 2)
      if (inline !== undefined) flags[key] = inline
      else if (argv[i + 1] && !argv[i + 1].startsWith('--')) flags[key] = argv[++i]
      else flags[key] = true
    } else positional.push(value)
  }
  return { flags, positional }
}

function client (flags) {
  return new QsClient({ space: flags.space })
}

function print (value) {
  if (typeof value === 'string') process.stdout.write(value.endsWith('\n') ? value : value + '\n')
  else process.stdout.write(JSON.stringify(value, null, 2) + '\n')
}

async function stdin () {
  return readFile(0, 'utf8')
}

async function ednInput (flags) {
  if (typeof flags.body === 'string') return flags.body
  if (typeof flags.file === 'string') return readFile(flags.file, 'utf8')
  return stdin()
}

function requireValue (flags, name) {
  const value = flags[name]
  if (typeof value !== 'string' || value.length === 0) throw new QsError(`--${name} is required`)
  return value
}

async function main (argv) {
  const [command, ...rest] = argv
  if (!command || command === 'help' || command === '--help' || command === '-h') return process.stdout.write(HELP)
  if (command === 'version' || command === '--version') return print('qs 0.1.0')

  if (command === 'login') {
    const { flags } = args(rest)
    const url = typeof flags.url === 'string' ? flags.url : loadConfig().url
    const token = typeof flags.token === 'string' ? flags.token : process.env.QS_TOKEN
    if (!token) throw new QsError('--token or QS_TOKEN is required')
    const saved = { url, token }
    if (typeof flags.space === 'string') saved.space = flags.space
    const file = saveConfig(saved)
    return print(`saved ${file}`)
  }

  if (command === 'status') {
    const c = client({})
    print(await c.spaces())
    return
  }

  if (command === 'spaces') return print(await client({}).spaces())
  if (command === 'space') {
    const { flags, positional } = args(rest)
    return print(await client(flags).space(positional[0]))
  }
  if (command === 'model') { const { flags } = args(rest); return print(await client(flags).model()) }
  if (command === 'pages') { const { flags } = args(rest); return print(await client(flags).pages()) }
  if (command === 'page') { const { flags, positional } = args(rest); if (!positional[0]) throw new QsError('usage: qs page <path>'); return print(await client(flags).page(flags.space, positional[0])) }
  if (command === 'vocab') {
    const { flags } = args(rest)
    return print(await client(flags).vocabulary())
  }
  if (command === 'resolve') {
    const { flags, positional } = args(rest)
    if (!positional[0]) throw new QsError('usage: qs resolve <qs://space/name/...>')
    return print(await client(flags).resolve(`{:uri ${JSON.stringify(positional[0])}}`))
  }

  if (command === 'records') {
    const [sub, ...tail] = rest
    const { flags, positional } = args(tail)
    const c = client(flags)
    if (sub === 'get') {
      if (!positional[0]) throw new QsError('usage: qs records get <id>')
      return print(await c.getRecord(flags.space, positional[0], flags.revision, flags['at-seq']))
    }
    if (sub === 'query') {
      let body = typeof flags.body === 'string' ? flags.body : typeof flags.file === 'string' ? await readFile(flags.file, 'utf8') : null
      if (!body) {
        const conditions = []
        if (typeof flags.type === 'string') conditions.push(`:types #{:${flags.type.replace(/^:/, '')}}`)
        if (typeof flags.tag === 'string') conditions.push(`:tags-all #{"${flags.tag.replace(/"/g, '')}"}`)
        body = `{:where {${conditions.join(' ')}} :limit ${Number(flags.limit) || 50}}`
      }
      return print(await c.query(flags.space, body))
    }
    throw new QsError('usage: qs records get|query ...')
  }

  if (command === 'preview') {
    const { flags } = args(rest)
    const body = await ednInput(flags)
    return print(await client(flags).preview(flags.space, body))
  }

  if (command === 'commit') {
    const { flags, positional } = args(rest)
    if (positional.length < 2) throw new QsError('usage: qs commit <preview-id> <preview-digest>')
    const operationId = typeof flags['operation-id'] === 'string' ? flags['operation-id'] : randomUUID()
    const body = `{:preview-id #uuid ${JSON.stringify(positional[0])} :preview-digest ${JSON.stringify(positional[1])}}`
    return print(await client(flags).commit(flags.space, operationId, body))
  }

  if (command === 'changes') {
    const { flags } = args(rest)
    return print(await client(flags).changes(flags.space, Number(flags.after) || 0, Number(flags.limit) || 50))
  }

  if (command === 'blob') {
    const [sub, ...tail] = rest
    const { flags, positional } = args(tail)
    const c = client(flags)
    if (sub === 'put') {
      if (!positional[0]) throw new QsError('usage: qs blob put <file>')
      const bytes = await readFile(positional[0])
      return print(await c.putBlob(flags.space, bytes, flags.sha))
    }
    if (sub === 'get') {
      if (!positional[0]) throw new QsError('usage: qs blob get <sha256>')
      const bytes = await c.getBlob(flags.space, positional[0])
      if (typeof flags.out === 'string') {
        const { writeFile } = await import('node:fs/promises')
        await writeFile(flags.out, bytes)
        return print(`wrote ${flags.out}`)
      }
      process.stdout.write(bytes)
      return
    }
    throw new QsError('usage: qs blob put|get ...')
  }

  if (command === 'mcp') {
    const { startMcp } = await import('../lib/mcp.js')
    return startMcp()
  }

  throw new QsError(`unknown command "${command}" (try qs help)`)
}

main(process.argv.slice(2)).catch((error) => {
  if (error instanceof QsError) {
    console.error(`qs: ${error.message}${error.code ? ` [${error.code}]` : ''}`)
  } else {
    console.error(`qs: ${error.message ?? error}`)
  }
  process.exit(1)
})
