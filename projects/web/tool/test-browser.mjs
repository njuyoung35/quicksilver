#!/usr/bin/env node
import { spawnSync } from "node:child_process";
import fs from "node:fs";
import net from "node:net";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";

const projectRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");

function freePort() {
  return new Promise((resolve, reject) => {
    const server = net.createServer();
    server.on("error", reject);
    server.listen(0, "127.0.0.1", () => {
      const port = server.address().port;
      server.close(() => resolve(port));
    });
  });
}

const build = spawnSync("npm", ["run", "build"], {
  cwd: projectRoot,
  stdio: "inherit",
  env: process.env,
});
if (build.status !== 0) process.exit(build.status ?? 1);

let backendPort = await freePort();
let webPort = await freePort();
while (webPort === backendPort) webPort = await freePort();
const runDirectory = fs.mkdtempSync(path.join(os.tmpdir(), "qs-web-e2e-"));
const env = {
  ...process.env,
  QS_E2E_RUN_DIR: runDirectory,
  QS_E2E_BACKEND_PORT: String(backendPort),
  QS_E2E_WEB_PORT: String(webPort),
};
console.log("E2E run directory:", runDirectory);
console.log(`E2E ports: backend=${backendPort} web=${webPort}`);
const prepared = spawnSync(process.execPath, ["tool/prepare-e2e.mjs"], {
  cwd: projectRoot,
  stdio: "inherit",
  env,
});
if (prepared.status !== 0) process.exit(prepared.status ?? 1);

const playwright = spawnSync("npx", ["playwright", "test", "--config", "test/browser/playwright.config.mjs"], {
  cwd: projectRoot,
  stdio: "inherit",
  env,
});
if (playwright.status === 0) {
  fs.rmSync(runDirectory, { recursive: true, force: true });
} else {
  console.error("E2E artifacts retained for diagnosis at", runDirectory);
}
process.exit(playwright.status ?? 1);
