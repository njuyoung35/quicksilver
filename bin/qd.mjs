#!/usr/bin/env node
/** `qd ...` is an alias for `qs dev ...`. */
import { main } from '../cli/main.mjs'

main(['dev', ...process.argv.slice(2)]).catch((error) => {
  console.error(`qd: ${error.message ?? error}`)
  process.exit(1)
})
