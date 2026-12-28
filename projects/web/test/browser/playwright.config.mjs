import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { defineConfig } from "@playwright/test";

const projectRoot = path.resolve(import.meta.dirname, "../..");
const repoRoot = path.resolve(projectRoot, "../..");
const backendPort = Number.parseInt(process.env.QS_E2E_BACKEND_PORT || "18181", 10);
const webPort = Number.parseInt(process.env.QS_E2E_WEB_PORT || "14173", 10);
const runDirectory = process.env.QS_E2E_RUN_DIR || path.join(os.tmpdir(), "qs-web-e2e");
const authTokensFile = path.join(runDirectory, "auth-tokens.edn");
const clientTokensFile = path.join(runDirectory, "client-tokens.json");
const databasePath = path.join(runDirectory, "db");
if (!fs.existsSync(authTokensFile) || !fs.existsSync(clientTokensFile)) {
  throw new Error("E2E token material is missing; run `node tool/prepare-e2e.mjs` first.");
}

export default defineConfig({
  testDir: ".",
  testMatch: "**/*.spec.mjs",
  fullyParallel: false,
  workers: 1,
  timeout: 60_000,
  expect: { timeout: 10_000 },
  reporter: [["list"]],
  use: {
    baseURL: `http://127.0.0.1:${webPort}`,
    viewport: { width: 1440, height: 900 },
    locale: "ko-KR",
    timezoneId: "Asia/Seoul",
    trace: "off",
    screenshot: "off",
    video: "off",
  },
  webServer: [
    {
      command: "mise x -- bash scripts/qs-server.sh",
      cwd: repoRoot,
      url: `http://127.0.0.1:${backendPort}/sys/health`,
      reuseExistingServer: false,
      timeout: 180_000,
      env: {
        ...process.env,
        QS_HOST: "127.0.0.1",
        QS_PORT: String(backendPort),
        QS_DB_PATH: databasePath,
        QS_AUTH_TOKENS_FILE: authTokensFile,
      },
    },
    {
      command: "node tool/serve.mjs",
      cwd: projectRoot,
      url: `http://127.0.0.1:${webPort}/`,
      reuseExistingServer: false,
      timeout: 60_000,
      env: {
        ...process.env,
        QS_API_ORIGIN: `http://127.0.0.1:${backendPort}`,
        QS_WEB_HOST: "127.0.0.1",
        QS_WEB_PORT: String(webPort),
      },
    },
  ],
});
