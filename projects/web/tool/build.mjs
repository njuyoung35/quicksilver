#!/usr/bin/env node
import { spawnSync } from "node:child_process";
import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import {
  assetVersionFor,
  renderServiceWorker,
  rewriteIndexAssets,
  staticPrecacheUrls,
} from "./pwa.mjs";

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

const indexFile = path.join(dist, "index.html");
const stylesFile = path.join(dist, "styles.css");
const jsFile = path.join(dist, "js", "main.js");
const manifestFile = path.join(dist, "manifest.webmanifest");
const assetVersion = assetVersionFor([
  ["styles.css", fs.readFileSync(stylesFile)],
  ["js/main.js", fs.readFileSync(jsFile)],
]);
fs.writeFileSync(indexFile, rewriteIndexAssets(fs.readFileSync(indexFile, "utf8"), assetVersion));

const shellFiles = [
  indexFile,
  stylesFile,
  jsFile,
  manifestFile,
  path.join(dist, "favicon.svg"),
  path.join(dist, "knowledge", "planning.edn"),
  path.join(dist, "icons", "icon-192.png"),
  path.join(dist, "icons", "icon-512.png"),
  path.join(dist, "icons", "icon-maskable-512.png"),
  path.join(dist, "icons", "apple-touch-icon.png"),
];
const buildHash = crypto.createHash("sha256");
for (const file of shellFiles) {
  buildHash.update(path.relative(dist, file));
  buildHash.update(fs.readFileSync(file));
}
const buildId = buildHash.digest("hex").slice(0, 16);
const packageVersion = JSON.parse(fs.readFileSync(path.join(projectRoot, "package.json"), "utf8")).version;
const manifest = JSON.parse(fs.readFileSync(manifestFile, "utf8"));
const precache = staticPrecacheUrls(assetVersion);
fs.writeFileSync(
  path.join(dist, "sw.js"),
  renderServiceWorker({ cacheName: `quicksilver-shell-${buildId}`, precache }),
);
fs.writeFileSync(
  path.join(dist, "version.json"),
  `${JSON.stringify({ version: packageVersion, build: buildId, assets: assetVersion, manifest: manifest.name }, null, 2)}\n`,
);
console.log(`Packaged static web assets and planning knowledge into ${dist}`);
console.log(`Service worker shell ${buildId} with ${precache.length} precache entries`);
