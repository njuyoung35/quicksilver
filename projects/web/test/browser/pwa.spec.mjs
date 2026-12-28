import fs from "node:fs";
import path from "node:path";
import { test, expect } from "@playwright/test";
import { clientTokens, authorization, parseEnvelope, backendUrl } from "./helpers.mjs";

const tokens = clientTokens();
const dist = path.resolve(import.meta.dirname, "../../dist");

async function waitForShell(page) {
  await page.evaluate(async () => {
    await navigator.serviceWorker.ready;
  });
  await expect
    .poll(() => page.evaluate(() => Boolean(navigator.serviceWorker.controller)), {
      timeout: 15_000,
    })
    .toBe(true);
}

async function connect(page) {
  await page.getByTestId("connection-open").click();
  await page.getByTestId("read-token").fill(tokens.read);
  await page.getByTestId("append-token").fill(tokens.append);
  await page.getByTestId("connection-submit").click();
  await expect(page.getByTestId("connection-dialog")).toHaveCount(0);
}

async function logsFor(request, body) {
  const response = await request.get(`${backendUrl}/q/logs?limit=200`, {
    headers: authorization(tokens.read),
  });
  expect(response.status()).toBe(200);
  const envelope = parseEnvelope(await response.text());
  expect(envelope.ok).toBe(true);
  return envelope.data.filter((entry) => entry["log/body"] === body);
}

test("PWA manifest, icons, service worker, and static-only cache", async ({ page, context, request }) => {
  await page.goto("/?view=capture", { waitUntil: "networkidle" });
  await waitForShell(page);
  await expect(page.getByTestId("capture-input")).toBeFocused();

  const manifestResponse = await request.get("/manifest.webmanifest");
  expect(manifestResponse.status()).toBe(200);
  const manifest = JSON.parse(await manifestResponse.text());
  expect(manifest.name).toBe("Quicksilver");
  expect(manifest.display).toBe("standalone");
  expect(manifest.start_url).toBe("/?view=today");
  expect(manifest.shortcuts).toEqual(
    expect.arrayContaining([expect.objectContaining({ name: "Capture", url: "/?view=capture" })]),
  );
  expect(manifest.icons).toEqual(
    expect.arrayContaining([
      expect.objectContaining({ sizes: "192x192" }),
      expect.objectContaining({ sizes: "512x512" }),
      expect.objectContaining({ sizes: "512x512", purpose: "maskable" }),
    ]),
  );
  for (const icon of ["icon-192.png", "icon-512.png", "icon-maskable-512.png"]) {
    const response = await request.get(`/icons/${icon}`);
    expect(response.status(), icon).toBe(200);
  }
  const png = fs.readFileSync(path.join(dist, "icons", "icon-512.png"));
  expect(png.readUInt32BE(16)).toBe(512);
  expect(png.readUInt32BE(20)).toBe(512);

  const version = await request.get("/version.json");
  expect(version.status()).toBe(200);
  expect(await version.json()).toEqual(
    expect.objectContaining({ version: "0.1.0", manifest: "Quicksilver" }),
  );

  const cacheState = await page.evaluate(async () => {
    const names = await caches.keys();
    const urls = [];
    for (const name of names) {
      const cache = await caches.open(name);
      for (const request of await cache.keys()) {
        const url = new URL(request.url);
        urls.push(`${url.pathname}${url.search}`);
      }
    }
    return { names, urls };
  });
  expect(cacheState.names.some((name) => name.startsWith("quicksilver-shell-"))).toBe(true);
  expect(cacheState.urls).toContain("/");
  expect(cacheState.urls).toContain("/knowledge/planning.edn");
  expect(cacheState.urls.some((url) => url.startsWith("/styles.css?v="))).toBe(true);
  expect(cacheState.urls.some((url) => url.startsWith("/js/main.js?v="))).toBe(true);
  expect(cacheState.urls.some((url) => /\/(sys|q|cmd)(\/|$)/.test(url))).toBe(false);
  expect(fs.readdirSync(path.join(dist, "knowledge"))).toEqual(["planning.edn"]);

  await context.setOffline(true);
  await page.reload({ waitUntil: "networkidle" });
  await expect(page.getByTestId("capture-input")).toBeFocused();
  await expect(page.getByTestId("capture-submit")).toBeVisible();
  await expect(page.getByTestId("outbox-count")).toBeVisible();
  await expect(page.getByTestId("connection-status")).toContainText("오프라인");
});

test("offline capture survives closing the app, the next day, and re-authentication", async ({ page, context, request }) => {
  await page.clock.install({ time: new Date("2026-12-27T14:59:00Z") });
  await page.goto("/?view=capture", { waitUntil: "networkidle" });
  await waitForShell(page);
  await context.setOffline(true);
  await page.reload({ waitUntil: "networkidle" });
  const body = `M5 pocket capture ${Date.now()}`;
  await page.getByTestId("capture-input").fill(body);
  await page.getByTestId("capture-submit").click();
  await expect(page.getByTestId("capture-status")).toContainText("이 기기에 저장했습니다");
  const item = page.getByTestId("outbox-item");
  await expect(item).toContainText(body);
  const logId = await item.getAttribute("data-log-id");
  expect(logId).toBeTruthy();
  await expect(page.getByTestId("outbox-count")).toContainText("1건");
  await page.close();

  const reopened = await context.newPage();
  await reopened.clock.install({ time: new Date("2026-12-27T15:30:00Z") });
  await reopened.goto("/?view=today", { waitUntil: "networkidle" });
  await expect(reopened.getByTestId("capture-pending-count")).toContainText("1");
  await context.setOffline(false);
  await expect(reopened.getByTestId("connection-status")).not.toContainText("오프라인");
  await connect(reopened);
  await expect(reopened.getByTestId("capture-pending-count")).toHaveCount(0);
  // The next-day page keeps its selected day; the acknowledged record stays on its original day.
  await expect(reopened.getByTestId("today-heading")).toContainText("2026년 12월 28일");
  await reopened.getByTestId("day-input").fill("2026-12-27");
  await expect(reopened.getByTestId("today-heading")).toContainText("2026년 12월 27일");
  const timelineItem = reopened.locator(`[data-testid="timeline-item"][data-log-id="${logId}"]`);
  await expect(timelineItem).toContainText(body);
  await expect(timelineItem).toContainText("23:59");
  await reopened.getByTestId("activity-capture").click();
  await expect(reopened.getByTestId("outbox-count")).toContainText("0건");
  await expect(reopened.getByTestId("outbox-receipt")).toContainText(logId);

  const matches = await logsFor(request, body);
  expect(matches).toHaveLength(1);
  expect(matches[0]["log/id"]?.val ?? matches[0]["log/id"]).toBe(logId);
});

test("a local IndexedDB write failure keeps the original text", async ({ page }) => {
  await page.addInitScript(() => {
    const originalPut = IDBObjectStore.prototype.put;
    IDBObjectStore.prototype.put = function (...args) {
      if (this.name === "items") {
        throw new DOMException("Simulated local write failure", "QuotaExceededError");
      }
      return originalPut.apply(this, args);
    };
  });
  await page.goto("/?view=capture", { waitUntil: "networkidle" });
  const body = `M5 local failure ${Date.now()}`;
  await page.getByTestId("capture-input").fill(body);
  await page.getByTestId("capture-submit").click();
  await expect(page.getByTestId("capture-status")).toContainText("이 기기에 저장하지 못했습니다");
  await expect(page.getByTestId("capture-input")).toHaveValue(body);
  await expect(page.getByTestId("outbox-count")).toContainText("0건");
  await expect(page.getByTestId("capture-receipt")).toHaveCount(0);
});

test("a 5xx response auto-retries the same frozen payload", async ({ page, request }) => {
  const body = `M5 5xx retry ${Date.now()}`;
  const submittedIds = [];
  let first = true;
  page.on("request", (event) => {
    if (event.method() === "POST" && event.url().endsWith("/cmd/log")) {
      const payload = parseEnvelope(event.postData() || "{}");
      submittedIds.push(payload["log/id"]?.val ?? payload["log/id"]);
    }
  });
  await page.route("**/cmd/log", async (route) => {
    if (first) {
      first = false;
      await route.fulfill({ status: 500, contentType: "application/edn", body: "{:error :simulated}" });
      return;
    }
    await route.continue();
  });
  await page.goto("/?view=capture", { waitUntil: "networkidle" });
  await connect(page);
  await page.getByTestId("capture-input").fill(body);
  await page.getByTestId("capture-submit").click();
  await expect(page.getByTestId("capture-receipt")).toBeVisible({ timeout: 15_000 });
  await expect(page.getByTestId("capture-input")).toHaveValue("");
  await expect(page.getByTestId("outbox-count")).toContainText("0건");
  expect(submittedIds.length).toBeGreaterThanOrEqual(2);
  expect(new Set(submittedIds).size).toBe(1);
  const matches = await logsFor(request, body);
  expect(matches).toHaveLength(1);
});

test("two tabs share the queue and clear the original draft after acknowledgement", async ({ page, context, request }) => {
  const body = `M5 multi tab ${Date.now()}`;
  await page.goto("/?view=capture", { waitUntil: "networkidle" });
  const second = await context.newPage();
  await second.goto("/?view=capture", { waitUntil: "networkidle" });
  await page.getByTestId("capture-input").fill(body);
  await page.getByTestId("capture-submit").click();
  await expect(page.getByTestId("outbox-item")).toContainText(body);
  const logId = await page.getByTestId("outbox-item").getAttribute("data-log-id");
  await sendFromSecondTab(second);
  await expect(page.getByTestId("capture-input")).toHaveValue("");
  await expect(page.getByTestId("outbox-count")).toContainText("0건");
  await expect(page.getByTestId("capture-receipt")).toBeVisible();
  await expect(second.getByTestId("outbox-count")).toContainText("0건");
  const matches = await logsFor(request, body);
  expect(matches).toHaveLength(1);
  expect(matches[0]["log/id"]?.val ?? matches[0]["log/id"]).toBe(logId);
});

async function sendFromSecondTab(page) {
  await connect(page);
  await expect(page.getByTestId("outbox-count")).toContainText("0건");
}

test("a service worker update keeps the pending queue", async ({ page, request }) => {
  const swFile = path.join(dist, "sw.js");
  const original = fs.readFileSync(swFile, "utf8");
  const updated = original.replace(
    /const CACHE_NAME = "[^"]+";/,
    'const CACHE_NAME = "quicksilver-shell-update-test";',
  );
  expect(updated).not.toBe(original);
  try {
    await page.goto("/?view=capture", { waitUntil: "networkidle" });
    await waitForShell(page);
    await page.evaluate(async () => {
      const cache = await caches.open("unrelated-app-cache");
      await cache.put("/unrelated", new Response("keep me"));
    });
    const body = `M5 update queue ${Date.now()}`;
    await page.getByTestId("capture-input").fill(body);
    await page.getByTestId("capture-submit").click();
    await expect(page.getByTestId("outbox-item")).toContainText(body);
    const logId = await page.getByTestId("outbox-item").getAttribute("data-log-id");

    fs.writeFileSync(swFile, updated);
    await page.evaluate(async () => {
      const registration = await navigator.serviceWorker.getRegistration();
      await registration.update();
    });
    await expect
      .poll(
        () =>
          page.evaluate(async () =>
            (await caches.keys()).includes("quicksilver-shell-update-test"),
          ),
        { timeout: 20_000 },
      )
      .toBe(true);
    expect(
      await page.evaluate(async () => (await caches.keys()).includes("unrelated-app-cache")),
    ).toBe(true);
    await page.reload({ waitUntil: "networkidle" });
    await expect(page.getByTestId("outbox-item")).toContainText(body);
    await connect(page);
    await expect(page.getByTestId("outbox-receipt")).toContainText(logId);
    await expect(page.getByTestId("outbox-count")).toContainText("0건");
    const matches = await logsFor(request, body);
    expect(matches).toHaveLength(1);
    expect(matches[0]["log/id"]?.val ?? matches[0]["log/id"]).toBe(logId);
  } finally {
    fs.writeFileSync(swFile, original);
  }
});

test("a service worker registration failure surfaces a non-blocking notice", async ({ page }) => {
  await page.addInitScript(() => {
    if (typeof ServiceWorkerContainer !== "undefined") {
      ServiceWorkerContainer.prototype.register = () =>
        Promise.reject(new Error("registration blocked in test"));
    }
  });
  await page.goto("/?view=capture", { waitUntil: "networkidle" });
  await expect(page.getByTestId("app-notice")).toContainText("오프라인 준비를 시작하지 못했습니다");
  await page.getByTestId("app-notice-dismiss").click();
  await expect(page.getByTestId("app-notice")).toHaveCount(0);
  const body = `M5 pwa notice ${Date.now()}`;
  await page.getByTestId("capture-input").fill(body);
  await page.getByTestId("capture-submit").click();
  await expect(page.getByTestId("outbox-item")).toContainText(body);
});

test("malformed preview paths return 400 and leave the server alive", async ({ request }) => {
  const malformed = await request.get("/%E0%A4%A");
  expect(malformed.status()).toBe(400);
  const index = await request.get("/");
  expect(index.status()).toBe(200);
});
