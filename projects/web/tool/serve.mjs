#!/usr/bin/env node
import http from "node:http";
import https from "node:https";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { devPrecacheUrls, renderServiceWorker } from "./pwa.mjs";

const projectRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const dev = process.argv.includes("--dev");
const staticRoot = dev ? path.join(projectRoot, "resources", "public") : path.join(projectRoot, "dist");
const devJsRoot = path.join(projectRoot, "target", "public", "js");
const apiOrigin = process.env.QS_API_ORIGIN || "http://127.0.0.1:18081";
const host = process.env.QS_WEB_HOST || "127.0.0.1";
const port = Number.parseInt(process.env.QS_WEB_PORT || "4173", 10);

const mimeTypes = new Map([
  [".html", "text/html; charset=utf-8"],
  [".css", "text/css; charset=utf-8"],
  [".js", "text/javascript; charset=utf-8"],
  [".mjs", "text/javascript; charset=utf-8"],
  [".json", "application/json; charset=utf-8"],
  [".edn", "application/edn; charset=utf-8"],
  [".webmanifest", "application/manifest+json; charset=utf-8"],
  [".svg", "image/svg+xml"],
  [".png", "image/png"],
  [".jpg", "image/jpeg"],
  [".jpeg", "image/jpeg"],
  [".webp", "image/webp"],
  [".ico", "image/x-icon"],
  [".txt", "text/plain; charset=utf-8"],
  [".map", "application/json; charset=utf-8"],
]);

const isApiPath = (urlPath) =>
  urlPath === "/sys" || urlPath.startsWith("/sys/") ||
  urlPath === "/q" || urlPath.startsWith("/q/") ||
  urlPath === "/cmd" || urlPath.startsWith("/cmd/");

function proxyRequest(req, res, urlPath) {
  const target = new URL(apiOrigin);
  const transport = target.protocol === "https:" ? https : http;
  const headers = { ...req.headers, host: target.host };
  const upstream = transport.request(
    {
      protocol: target.protocol,
      hostname: target.hostname,
      port: target.port || (target.protocol === "https:" ? 443 : 80),
      method: req.method,
      path: req.url,
      headers,
    },
    (upstreamRes) => {
      res.writeHead(upstreamRes.statusCode || 502, upstreamRes.headers);
      upstreamRes.pipe(res);
    },
  );
  upstream.on("error", (error) => {
    if (!res.headersSent) {
      res.writeHead(502, { "content-type": "text/plain; charset=utf-8", "cache-control": "no-store" });
    }
    res.end(`API proxy error: ${error.message}\n`);
  });
  req.pipe(upstream);
}

function safePath(root, requestPath) {
  const decoded = decodeURIComponent(requestPath);
  const relative = decoded.replace(/^\/+/, "");
  const resolved = path.resolve(root, relative);
  const rootWithSep = `${path.resolve(root)}${path.sep}`;
  if (resolved !== path.resolve(root) && !resolved.startsWith(rootWithSep)) {
    return null;
  }
  return resolved;
}

function serveFile(req, res, filePath) {
  fs.stat(filePath, (statError, stats) => {
    if (statError || !stats.isFile()) {
      res.writeHead(404, { "content-type": "text/plain; charset=utf-8", "cache-control": "no-store" });
      res.end("Not found\n");
      return;
    }
    const extension = path.extname(filePath);
    const type = mimeTypes.get(extension) || "application/octet-stream";
    res.writeHead(200, {
      "content-type": type,
      "content-length": stats.size,
      "cache-control": "no-cache",
      "x-content-type-options": "nosniff",
      "referrer-policy": "no-referrer",
      "permissions-policy": "camera=(), microphone=(), geolocation=()",
    });
    if (req.method === "HEAD") {
      res.end();
      return;
    }
    fs.createReadStream(filePath).pipe(res);
  });
}

const server = http.createServer((req, res) => {
  if (!req.url) {
    res.writeHead(400, { "content-type": "text/plain; charset=utf-8" });
    res.end("Bad request\n");
    return;
  }
  const url = new URL(req.url, "http://localhost");
  if (isApiPath(url.pathname)) {
    proxyRequest(req, res, url.pathname);
    return;
  }
  if (dev && url.pathname === "/sw.js") {
    const body = renderServiceWorker({
      cacheName: `quicksilver-shell-dev-${Date.now()}`,
      precache: devPrecacheUrls(),
    });
    res.writeHead(200, {
      "content-type": "text/javascript; charset=utf-8",
      "cache-control": "no-store",
      "x-content-type-options": "nosniff",
    });
    res.end(req.method === "HEAD" ? undefined : body);
    return;
  }
  if (!["GET", "HEAD"].includes(req.method || "GET")) {
    res.writeHead(405, { "content-type": "text/plain; charset=utf-8" });
    res.end("Method not allowed\n");
    return;
  }
  let relative = url.pathname;
  let root = staticRoot;
  if (dev && relative.startsWith("/js/")) {
    root = devJsRoot;
    relative = relative.slice("/js/".length);
  } else if (dev && relative.startsWith("/knowledge/")) {
    root = path.resolve(projectRoot, "../../docs/knowledge");
    relative = relative.slice("/knowledge/".length);
  } else if (dev && relative === "/js") {
    res.writeHead(404, { "content-type": "text/plain; charset=utf-8" });
    res.end("Not found\n");
    return;
  } else if (relative === "/") {
    relative = "/index.html";
  } else if (relative.endsWith("/")) {
    relative = `${relative}index.html`;
  }
  const filePath = safePath(root, relative);
  if (!filePath) {
    res.writeHead(400, { "content-type": "text/plain; charset=utf-8" });
    res.end("Invalid path\n");
    return;
  }
  serveFile(req, res, filePath);
});

server.listen(port, host, () => {
  const mode = dev ? "development" : "built static";
  console.log(`Quicksilver ${mode} preview listening on http://${host}:${port}`);
  console.log(`API proxy target: ${apiOrigin} (same-origin paths /sys, /q, /cmd)`);
});
