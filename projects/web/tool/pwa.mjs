import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const projectRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const templatePath = path.join(projectRoot, "tool", "service-worker.template.js");
const template = fs.readFileSync(templatePath, "utf8");

export function renderServiceWorker({ cacheName, precache }) {
  return template
    .replace("__CACHE_NAME__", cacheName)
    .replace("__PRECACHE__", JSON.stringify(precache, null, 2));
}

export function staticPrecacheUrls(assetVersion) {
  return [
    "/",
    "/index.html",
    `/styles.css?v=${assetVersion}`,
    `/js/main.js?v=${assetVersion}`,
    "/favicon.svg",
    "/manifest.webmanifest",
    "/icons/icon-192.png",
    "/icons/icon-512.png",
    "/icons/icon-maskable-512.png",
    "/icons/apple-touch-icon.png",
    "/knowledge/planning.edn",
  ];
}

export function devPrecacheUrls() {
  return [
    "/",
    "/index.html",
    "/styles.css",
    "/js/main.js",
    "/favicon.svg",
    "/manifest.webmanifest",
    "/icons/icon-192.png",
    "/icons/icon-512.png",
    "/icons/icon-maskable-512.png",
    "/icons/apple-touch-icon.png",
    "/knowledge/planning.edn",
  ];
}

export function assetVersionFor(files) {
  const hash = crypto.createHash("sha256");
  for (const [name, content] of files) {
    hash.update(name);
    hash.update(content);
  }
  return hash.digest("hex").slice(0, 12);
}

export function rewriteIndexAssets(html, assetVersion) {
  return html
    .replace('href="/styles.css"', `href="/styles.css?v=${assetVersion}"`)
    .replace('src="/js/main.js"', `src="/js/main.js?v=${assetVersion}"`);
}
