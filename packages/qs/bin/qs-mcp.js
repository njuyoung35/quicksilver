#!/usr/bin/env node
import { startMcp } from '../lib/mcp.js'
startMcp().catch((error) => {
  console.error(`qs-mcp: ${error.message ?? error}`)
  process.exit(1)
})
