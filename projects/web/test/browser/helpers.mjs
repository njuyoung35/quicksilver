import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { parseEDNString } from "edn-data";

export const runDirectory = process.env.QS_E2E_RUN_DIR || path.join(os.tmpdir(), "qs-web-e2e");
export const tokenFile = path.join(runDirectory, "client-tokens.json");
export const backendUrl = `http://127.0.0.1:${process.env.QS_E2E_BACKEND_PORT || "18181"}`;

export function clientTokens() {
  return JSON.parse(fs.readFileSync(tokenFile, "utf8"));
}

export function parseEnvelope(text) {
  return parseEDNString(text, { mapAs: "object", keywordAs: "string" });
}

export function authorization(token) {
  return { Authorization: `Bearer ${token}` };
}
