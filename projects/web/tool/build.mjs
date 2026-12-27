#!/usr/bin/env node
import { spawnSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const projectRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const build = spawnSync("npx", ["shadow-cljs", "release", "app"], {
  cwd: projectRoot,
  stdio: "inherit",
  env: process.env,
});
if (build.status !== 0) {
  process.exit(build.status ?? 1);
}

const dist = path.join(projectRoot, "dist");
const publicDir = path.join(projectRoot, "resources", "public");
const builtJs = path.join(projectRoot, "target", "public", "js");
if (!fs.existsSync(path.join(builtJs, "main.js"))) {
  console.error("Expected shadow-cljs output target/public/js/main.js was not produced.");
  process.exit(1);
}
fs.rmSync(dist, { recursive: true, force: true });
fs.mkdirSync(dist, { recursive: true });
fs.cpSync(publicDir, dist, { recursive: true });
fs.cpSync(builtJs, path.join(dist, "js"), { recursive: true });
const knowledge = path.resolve(projectRoot, "../../docs/knowledge");
if (!fs.existsSync(path.join(knowledge, "planning.edn"))) {
  console.error("Expected docs/knowledge/planning.edn was not found.");
  process.exit(1);
}
fs.cpSync(knowledge, path.join(dist, "knowledge"), { recursive: true });
console.log(`Packaged static web assets and planning knowledge into ${dist}`);
