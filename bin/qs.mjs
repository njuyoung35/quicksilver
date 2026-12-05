#!/usr/bin/env node
/**
 * quicksilver CLI.
 *
 * `qs dev ...` holds developer commands; `qd` is the same as `qs dev`.
 */
import { main } from '../cli/main.mjs'

main(process.argv.slice(2)).catch((error) => {
  console.error(`qs: ${error.message ?? error}`)
  process.exit(1)
})
