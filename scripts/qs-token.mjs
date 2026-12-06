#!/usr/bin/env node
/** Generates a v1 API token and prints an auth.edn snippet. It does not write
 * auth.edn automatically, so existing tokens are never clobbered. */
import { randomBytes } from 'node:crypto'

const args = process.argv.slice(2)
const value = (name, fallback) => {
  const index = args.indexOf(`--${name}`)
  return index === -1 ? fallback : args[index + 1]
}
const token = randomBytes(32).toString('base64url')
const subject = value('subject', 'source-machine')
const scopes = value('scopes', 'read,prepare,commit').split(',').map((s) => s.trim()).filter(Boolean)
const ednScopes = scopes.map((scope) => `:space/${scope}`).join(' ')
console.log(token)
console.error(`
Add this to <root>/auth.edn (keep the file mode 0600):

{:version 1
 :tokens [{:token "${token}"
           :subject "${subject}"
           :scopes #{${ednScopes}}}]}

Or export QS_API_TOKEN for a single-operator server.
`)
