import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { parseEDNString } from "edn-data";

export const runDirectory = path.join(os.tmpdir(), "qs-web-e2e");
export const tokenFile = path.join(runDirectory, "client-tokens.json");

export function clientTokens() {
  return JSON.parse(fs.readFileSync(tokenFile, "utf8"));
}

export function parseEnvelope(text) {
  return parseEDNString(text, { mapAs: "object", keywordAs: "string" });
}

export function authorization(token) {
  return { Authorization: `Bearer ${token}` };
}
