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
import { copyPublicKnowledge } from "./knowledge.mjs";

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
const releases = path.join(projectRoot, "releases");
const publicDir = path.join(projectRoot, "resources", "public");
const builtJs = path.join(projectRoot, "target", "public", "js");
if (!fs.existsSync(path.join(builtJs, "main.js"))) {
  console.error("Expected shadow-cljs output target/public/js/main.js was not produced.");
  process.exit(1);
}
fs.mkdirSync(releases, { recursive: true });
const staging = path.join(releases, `.staging-${process.pid}-${Date.now()}`);
fs.mkdirSync(staging, { recursive: true });
fs.cpSync(publicDir, staging, { recursive: true });
fs.cpSync(builtJs, path.join(staging, "js"), { recursive: true });
copyPublicKnowledge(projectRoot, path.join(staging, "knowledge"));

const indexFile = path.join(staging, "index.html");
const stylesFile = path.join(staging, "styles.css");
const jsFile = path.join(staging, "js", "main.js");
const manifestFile = path.join(staging, "manifest.webmanifest");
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
  path.join(staging, "favicon.svg"),
  path.join(staging, "knowledge", "planning.edn"),
  path.join(staging, "icons", "icon-192.png"),
  path.join(staging, "icons", "icon-512.png"),
  path.join(staging, "icons", "icon-maskable-512.png"),
  path.join(staging, "icons", "apple-touch-icon.png"),
];
const buildHash = crypto.createHash("sha256");
for (const file of shellFiles) {
  buildHash.update(path.relative(staging, file));
  buildHash.update(fs.readFileSync(file));
}
const buildId = buildHash.digest("hex").slice(0, 16);
const packageVersion = JSON.parse(fs.readFileSync(path.join(projectRoot, "package.json"), "utf8")).version;
const manifest = JSON.parse(fs.readFileSync(manifestFile, "utf8"));
const precache = staticPrecacheUrls(assetVersion);
fs.writeFileSync(
  path.join(staging, "sw.js"),
  renderServiceWorker({ cacheName: `quicksilver-shell-${buildId}`, precache }),
);
const shadowVersion = JSON.parse(
  fs.readFileSync(path.join(projectRoot, "node_modules", "shadow-cljs", "package.json"), "utf8"),
).version;
const commit = spawnSync("git", ["rev-parse", "--short", "HEAD"], {
  cwd: projectRoot,
  encoding: "utf8",
}).stdout?.trim() || null;
const artifact = `releases/${buildId}`;
fs.writeFileSync(
  path.join(staging, "version.json"),
  `${JSON.stringify({
    version: packageVersion,
    build: buildId,
    assets: assetVersion,
    manifest: manifest.name,
    artifact,
    builtAt: new Date().toISOString(),
    commit,
    tools: { node: process.version, shadowCljs: shadowVersion },
  }, null, 2)}\n`,
);
const releaseDirectory = path.join(releases, buildId);
if (fs.existsSync(releaseDirectory)) {
  fs.rmSync(staging, { recursive: true, force: true });
} else {
  fs.renameSync(staging, releaseDirectory);
}
// Publish the validated release with one atomic symlink rename. The stable
// dist link lets the preview/worker read a consistent tree during a rebuild.
const current = path.join(projectRoot, "current");
const temporaryCurrent = path.join(projectRoot, `.current-${process.pid}-${Date.now()}`);
fs.symlinkSync(`releases/${buildId}`, temporaryCurrent, "dir");
fs.renameSync(temporaryCurrent, current);
try {
  if (!fs.lstatSync(dist).isSymbolicLink()) {
    fs.rmSync(dist, { recursive: true, force: true });
  }
} catch (_) {
  // dist does not exist yet
}
if (!fs.existsSync(dist) || fs.readlinkSync(dist) !== "current") {
  fs.rmSync(dist, { recursive: true, force: true });
  fs.symlinkSync("current", dist, "dir");
}
console.log(`Packaged static web assets and planning knowledge into ${releaseDirectory}`);
console.log(`Activated release ${buildId} via ${current} and ${dist}`);
console.log(`Service worker shell ${buildId} with ${precache.length} precache entries`);
