#!/usr/bin/env node
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import crypto from "node:crypto";

const runDirectory = process.env.QS_E2E_RUN_DIR || path.join(os.tmpdir(), "qs-web-e2e");
fs.rmSync(runDirectory, { recursive: true, force: true });
fs.mkdirSync(runDirectory, { recursive: true, mode: 0o700 });

const readToken = `qs_e2e_read_${crypto.randomUUID()}_${crypto.randomUUID()}`;
const appendToken = `qs_e2e_append_${crypto.randomUUID()}_${crypto.randomUUID()}`;
// Fixture-only admin token used by test setup to seed anchors and TTT facts.
// The browser contract never receives or uses this token.
const adminToken = `qs_e2e_admin_${crypto.randomUUID()}_${crypto.randomUUID()}`;
fs.writeFileSync(
  path.join(runDirectory, "auth-tokens.edn"),
  `[{:token/id "e2e-read" :token/role :read :token/secret ${JSON.stringify(readToken)}}\n` +
    ` {:token/id "e2e-append" :token/role :append :token/secret ${JSON.stringify(appendToken)}}\n` +
    ` {:token/id "e2e-admin" :token/role :admin :token/secret ${JSON.stringify(adminToken)}}]\n`,
  { mode: 0o600 },
);
fs.writeFileSync(
  path.join(runDirectory, "client-tokens.json"),
  `${JSON.stringify({ read: readToken, append: appendToken, admin: adminToken }, null, 2)}\n`,
  { mode: 0o600 },
);
console.log("Prepared disposable E2E auth material in", runDirectory);
