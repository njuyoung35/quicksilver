/* Generated service worker. Caches only the static Quicksilver shell. */
const CACHE_NAME = "__CACHE_NAME__";
const PRECACHE = __PRECACHE__;
const STATIC_PATHS = new Set(PRECACHE.map((url) => new URL(url, self.location.origin).pathname));

self.addEventListener("install", (event) => {
  event.waitUntil(
    caches.open(CACHE_NAME)
      .then((cache) => cache.addAll(PRECACHE))
      .then(() => self.skipWaiting()),
  );
});

self.addEventListener("activate", (event) => {
  event.waitUntil(
    caches.keys()
      .then((keys) => Promise.all(keys
        .filter((key) => key.startsWith("quicksilver-shell-") && key !== CACHE_NAME)
        .map((key) => caches.delete(key))))
      .then(() => self.clients.claim()),
  );
});

self.addEventListener("fetch", (event) => {
  const request = event.request;
  if (request.method !== "GET") return;
  const url = new URL(request.url);
  if (url.origin !== self.location.origin) return;
  if (url.pathname === "/sys" || url.pathname.startsWith("/sys/") ||
      url.pathname === "/q" || url.pathname.startsWith("/q/") ||
      url.pathname === "/cmd" || url.pathname.startsWith("/cmd/") ||
      url.pathname === "/web" || url.pathname.startsWith("/web/") ||
      url.pathname === "/.api" || url.pathname.startsWith("/.api/")) return;
  if (request.headers.has("authorization")) return;

  if (request.mode === "navigate") {
    event.respondWith(caches.match("/").then((cached) => cached || fetch(request)));
    return;
  }
  if (!STATIC_PATHS.has(url.pathname)) return;
  event.respondWith(caches.match(request).then((cached) => cached || fetch(request)));
});
