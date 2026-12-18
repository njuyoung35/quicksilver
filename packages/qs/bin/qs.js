#!/usr/bin/env node
import { readFile } from 'node:fs/promises'
import { randomUUID } from 'node:crypto'
import { parseArgs } from 'node:util'
import { QsClient, QsError } from '../lib/client.js'
import { loadConfig, saveConfig, DEFAULT_URL } from '../lib/config.js'
import { stringifyEdn } from '../lib/edn.js'
import { captureJournal, journalReceipt, readJournal } from '../lib/journal.js'

const JOURNAL_HELP = `  qs journal capture (<text> | --text TEXT | --file FILE | --stdin) [--at ISO-INSTANT] [--space name]
  qs journal list --zone IANA-ZONE [--day YYYY-MM-DD] [--space name]
  qs journal export --zone IANA-ZONE [--day YYYY-MM-DD] [--space name]
  qs journal receipt <operation-id> <preview-id> <preview-digest> [--space name]`

const ARTIFACT_COMMANDS = `  qs artifact inspect <path> [--space name]
  qs artifact export <path> --out NEW_DIR [--space name]
  qs artifact verify <package>
  qs artifact diff <before-package> <after-package>
  qs artifact restore <package> --out NEW_DIR`

const ARTIFACT_HELP = `${ARTIFACT_COMMANDS}

  Inspect reads metadata only. Export and restore create a new directory under an existing parent.
  Verify, diff and restore are offline. A package preserves one observed file, not Space history.`

const REVISION_HELP = `  qs revision status [--space name]
  qs revision log [--limit N] [--before REV] [--q TEXT] [--space name]
  qs revision show <rev> [--space name]
  qs revision changes <rev> [--space name]
  qs revision diff [<rev>] [--from REV] [--to HEAD|WORKING] [--path PATH] [--space name]
  qs revision file <rev> <path> [--out FILE] [--space name]
  qs revision init [--mode manual|managed|disabled] [--space name]
  qs revision snapshot [--message TEXT] [--operation-id UUID] [--expected-head REV] [--space name]
  qs revision receipt <operation-id> [--space name]`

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
${JOURNAL_HELP}
${ARTIFACT_COMMANDS}
  qs changes [--after N] [--space name]
  qs blob put <file> [--sha sha256:...] [--space name]
  qs blob get <sha256> [--out FILE] [--space name]
  qs resolve <qs://space/name/...>
  qs objects [--space name]
  qs model [--space name]
  qs pages [--space name]
  qs page <path> [--space name]
  qs revision ...                inspect or snapshot Markdown revisions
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

async function journal (sub, argv) {
  if (!sub || ['help', '--help', '-h'].includes(sub)) return print(`usage:\n${JOURNAL_HELP}`)
  const options = { space: { type: 'string' } }
  if (sub === 'capture') {
    Object.assign(options, {
      text: { type: 'string' }, file: { type: 'string' }, stdin: { type: 'boolean' }, at: { type: 'string' },
    })
  } else if (sub === 'list' || sub === 'export') {
    Object.assign(options, { zone: { type: 'string' }, day: { type: 'string' } })
  } else if (sub !== 'receipt') {
    throw new QsError(`unknown Journal command "${sub}" (try qs journal help)`)
  }
  const { values, positionals } = parseArgs({ args: argv, options, allowPositionals: true })
  const c = client(values)
  const space = c.defaultSpace
  if (typeof space !== 'string' || !space.trim()) throw new QsError('space is required (set QS_SPACE or pass --space)')

  if (sub === 'capture') {
    const sources = positionals.length + Number(values.text !== undefined) + Number(values.file !== undefined) + Number(values.stdin === true)
    if (sources !== 1) throw new QsError('supply exactly one Journal input: quoted text, --text, --file, or --stdin')
    let text = values.text ?? positionals[0]
    if (values.file !== undefined || values.stdin) {
      let bytes
      if (values.stdin) {
        const chunks = []
        for await (const chunk of process.stdin) chunks.push(chunk)
        bytes = Buffer.concat(chunks)
      } else {
        bytes = await readFile(requireValue(values, 'file'))
      }
      try { text = new TextDecoder('utf-8', { fatal: true, ignoreBOM: true }).decode(bytes) } catch {
        throw new QsError('Journal input is not valid UTF-8')
      }
    }
    const prepared = tuple => new Promise((resolve, reject) => {
      process.stderr.write(`qs: Journal commit prepared ${JSON.stringify(tuple)}\n`, error => error ? reject(error) : resolve())
    })
    return print(await captureJournal(c, space, text, values.at, prepared))
  }
  if (sub === 'receipt') {
    if (positionals.length !== 3) throw new QsError('usage: qs journal receipt <operation-id> <preview-id> <preview-digest>')
    return print(await journalReceipt(c, space, ...positionals))
  }
  if (positionals.length) throw new QsError(`usage: qs journal ${sub} --zone IANA-ZONE [--day YYYY-MM-DD]`)
  const snapshot = await readJournal(c, space, values.zone, values.day)
  return print(sub === 'export' ? stringifyEdn(snapshot) : snapshot)
}

async function artifact (sub, argv) {
  if (!sub || ['help', '--help', '-h'].includes(sub)) return print(`usage:\n${ARTIFACT_HELP}`)
  if (!['inspect', 'export', 'verify', 'diff', 'restore'].includes(sub)) {
    throw new QsError(`unknown artifact command "${sub}" (try qs artifact help)`)
  }
  const observe = sub === 'inspect' || sub === 'export'
  const write = sub === 'export' || sub === 'restore'
  const options = {
    ...(observe ? { space: { type: 'string' } } : {}),
    ...(write ? { out: { type: 'string' } } : {}),
  }
  const { values, positionals } = parseArgs({ args: argv, options, allowPositionals: true })
  if (positionals.length !== (sub === 'diff' ? 2 : 1) || positionals.some(value => !value)) {
    throw new QsError(`wrong number of arguments for qs artifact ${sub} (try qs artifact help)`)
  }
  const [path, after] = positionals
  const out = write ? requireValue(values, 'out') : undefined
  if (sub === 'inspect') return print(await client(values).observeFile(values.space, path))

  const { exportMrr, verifyMrr, diffMrr, restoreMrr } = await import('../lib/mrr.js')
  if (sub === 'export') return print(await exportMrr(await client(values).observeFile(values.space, path, { include: 'bytes' }), out))
  if (sub === 'verify') return print(await verifyMrr(path))
  if (sub === 'diff') return print(await diffMrr(path, after))
  return print(await restoreMrr(path, out))
}

async function revision (sub, argv) {
  if (!sub || ['help', '--help', '-h'].includes(sub)) return print(`usage:\n${REVISION_HELP}`)
  const { flags, positional } = args(argv)
  const c = client(flags)
  const space = c.defaultSpace
  const requirePos = (index, usage) => {
    if (!positional[index]) throw new QsError(usage)
    return positional[index]
  }
  switch (sub) {
    case 'status':
      return print(await c.revisionStatus(space))
    case 'log':
      return print(await c.revisionLog(space, {
        limit: flags.limit === undefined ? 50 : Number(flags.limit),
        before: typeof flags.before === 'string' ? flags.before : undefined,
        q: typeof flags.q === 'string' ? flags.q : undefined,
        path: typeof flags.path === 'string' ? flags.path : undefined,
      }))
    case 'show':
      return print(await c.revisionCommit(space, requirePos(0, 'usage: qs revision show <rev>')))
    case 'changes':
      return print(await c.revisionChanges(space, requirePos(0, 'usage: qs revision changes <rev>')))
    case 'diff': {
      const path = typeof flags.path === 'string' ? flags.path : undefined
      if (positional[0]) return print(await c.revisionDiff(space, positional[0], path))
      if (typeof flags.from !== 'string' && typeof flags.to !== 'string') {
        throw new QsError('usage: qs revision diff <rev> | --from REV [--to HEAD|WORKING]')
      }
      return print(await c.revisionRangeDiff(space, {
        from: typeof flags.from === 'string' ? flags.from : undefined,
        to: typeof flags.to === 'string' ? flags.to : 'HEAD',
        path,
      }))
    }
    case 'file': {
      const rev = requirePos(0, 'usage: qs revision file <rev> <path>')
      const file = requirePos(1, 'usage: qs revision file <rev> <path>')
      const bytes = await c.revisionFile(space, rev, file)
      if (typeof flags.out === 'string') {
        const { writeFile } = await import('node:fs/promises')
        await writeFile(flags.out, bytes)
        return print(`wrote ${flags.out}`)
      }
      process.stdout.write(bytes)
      return
    }
    case 'init':
      return print(await c.revisionInit(space, typeof flags.mode === 'string' ? flags.mode : 'manual'))
    case 'snapshot': {
      const operationId = typeof flags['operation-id'] === 'string' ? flags['operation-id'] : randomUUID()
      return print(await c.revisionSnapshot(space, {
        'operation-id': operationId,
        message: typeof flags.message === 'string' ? flags.message : undefined,
        'expected-head': typeof flags['expected-head'] === 'string' ? flags['expected-head'] : undefined,
      }))
    }
    case 'receipt':
      return print(await c.revisionReceipt(space, requirePos(0, 'usage: qs revision receipt <operation-id>')))
    default:
      throw new QsError(`unknown revision command "${sub}" (try qs revision help)`)
  }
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

  if (command === 'journal') return journal(rest[0], rest.slice(1))
  if (command === 'revision') return revision(rest[0], rest.slice(1))
  if (command === 'artifact') return artifact(rest[0], rest.slice(1))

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
