import crypto from "node:crypto";
import { test, expect } from "@playwright/test";
import { clientTokens, authorization, parseEnvelope, backendUrl } from "./helpers.mjs";

const tokens = clientTokens();

function uuidv7() {
  const bytes = crypto.randomBytes(16);
  const timestamp = BigInt(Date.now());
  for (let index = 5; index >= 0; index -= 1) {
    bytes[index] = Number((timestamp >> BigInt(8 * (5 - index))) & 0xffn);
  }
  bytes[6] = (bytes[6] & 0x0f) | 0x70;
  bytes[8] = (bytes[8] & 0x3f) | 0x80;
  const hex = bytes.toString("hex");
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}

function localDate(date, timeZone) {
  return new Intl.DateTimeFormat("en-CA", {
    timeZone,
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
  }).format(date);
}

function addDays(day, amount) {
  const date = new Date(`${day}T12:00:00Z`);
  date.setUTCDate(date.getUTCDate() + amount);
  return date.toISOString().slice(0, 10);
}

function logEdn({ id, at, tz, kind, body }) {
  return `{:log/id #uuid "${id}" :log/at #inst "${at}" :log/tz "${tz}" :log/kind :${kind} :log/body ${JSON.stringify(body)}}`;
}

async function appendLog(request, { id = uuidv7(), at, tz = "Asia/Seoul", kind = "entry", body }) {
  const response = await request.post(`${backendUrl}/cmd/log`, {
    headers: {
      ...authorization(tokens.append),
      "Content-Type": "application/edn",
      Accept: "application/edn",
    },
    data: logEdn({ id, at, tz, kind, body }),
  });
  expect(response.status()).toBe(201);
  const envelope = parseEnvelope(await response.text());
  expect(envelope.ok).toBe(true);
  return id;
}

async function connectRead(page) {
  await page.getByTestId("connection-open").click();
  await page.getByTestId("read-token").fill(tokens.read);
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

test("Capture receipt refreshes Today with the same UUID and recorded time", async ({ page, request }) => {
  const body = `M5 today roundtrip ${Date.now()}`;
  await page.goto("/?view=capture", { waitUntil: "networkidle" });
  await page.getByTestId("connection-open").click();
  await page.getByTestId("read-token").fill(tokens.read);
  await page.getByTestId("append-token").fill(tokens.append);
  await page.getByTestId("connection-submit").click();
  await expect(page.getByTestId("connection-dialog")).toHaveCount(0);
  await page.getByTestId("capture-input").fill(body);
  await page.getByTestId("capture-submit").click();
  await expect(page.getByTestId("capture-receipt")).toBeVisible();
  const receiptId = await page.getByTestId("capture-receipt").getAttribute("data-log-id");

  await page.getByTestId("activity-today").click();
  await expect(page.getByTestId("today-loaded")).toBeVisible();
  const item = page.locator(`[data-testid="timeline-item"][data-log-id="${receiptId}"]`);
  await expect(item).toBeVisible();
  await expect(item).toContainText(body);

  const response = await request.get(`${backendUrl}/q/logs?limit=200`, {
    headers: authorization(tokens.read),
  });
  const envelope = parseEnvelope(await response.text());
  const entry = envelope.data.find((candidate) => (candidate["log/id"]?.val ?? candidate["log/id"]) === receiptId);
  expect(entry).toBeTruthy();
  expect(entry["log/body"]).toBe(body);
  expect(await page.getByTestId("day-input").inputValue()).toBe(entry["log/day"]);
  const localTime = new Intl.DateTimeFormat("en-GB", {
    timeZone: entry["log/tz"],
    hour: "2-digit",
    minute: "2-digit",
    hour12: false,
  }).format(new Date(entry["log/at"]));
  await expect(item.locator(".qs-timeline-time")).toHaveText(localTime);
});

test("Today shows entries, checkpoints, retroactive records, an empty day, and /q/today recovery", async ({ page, request }) => {
  const now = new Date();
  const tz = "Asia/Seoul";
  const today = localDate(now, tz);
  const pastDay = addDays(today, -7);
  const entryId = await appendLog(request, { at: now.toISOString(), tz, body: "오늘의 일반 기록" });
  const checkpointId = await appendLog(request, {
    at: now.toISOString(),
    tz,
    kind: "checkpoint",
    body: "오늘의 체크포인트",
  });
  const retroId = await appendLog(request, {
    at: new Date(now.getTime() - 7 * 24 * 60 * 60 * 1000).toISOString(),
    tz,
    body: "지난주의 소급 기록",
  });

  await page.goto("/", { waitUntil: "networkidle" });
  await connectRead(page);
  await expect(page.getByTestId("today-loaded")).toBeVisible();
  await expect(page.locator(`[data-testid="timeline-item"][data-log-id="${entryId}"]`)).toContainText("오늘의 일반 기록");
  await expect(page.locator(`[data-testid="timeline-item"][data-log-id="${checkpointId}"]`)).toContainText(
    "오늘의 체크포인트",
  );
  await expect(page.locator(`[data-testid="timeline-item"][data-log-id="${retroId}"]`)).toHaveCount(0);

  await page.getByTestId("retroactive-toggle").check();
  await expect(page.getByTestId("timeline-retroactive")).toBeVisible();
  await expect(page.locator(`[data-testid="timeline-item"][data-log-id="${retroId}"]`)).toContainText(
    "지난주의 소급 기록",
  );
  await expect(page.getByTestId("timeline-retroactive")).toContainText(`발생 ${pastDay}`);

  await page.getByTestId("day-input").fill("2000-01-02");
  await expect(page.getByTestId("today-empty")).toBeVisible();
  await expect(page.getByTestId("day-input")).toHaveValue("2000-01-02");

  await Promise.all([
    page.waitForResponse((response) => response.url().includes("/q/today") && response.status() === 200),
    page.getByTestId("today-button").click(),
  ]);
  await expect(page.getByTestId("today-loaded")).toBeVisible();
  await expect(page.locator(`[data-testid="timeline-item"][data-log-id="${entryId}"]`)).toContainText("오늘의 일반 기록");
  await expect(page.getByTestId("day-input")).toHaveValue(today);
});

test("midnight and a different viewer timezone preserve the original log timezone and day", async ({ page, browser, request }) => {
  const beforeMidnight = "2020-01-01T14:59:00Z";
  const afterMidnight = "2020-01-01T15:00:00Z";
  const beforeBody = "자정 1분 전 기록";
  const afterBody = "자정 정각 기록";
  const beforeId = await appendLog(request, { at: beforeMidnight, tz: "Asia/Seoul", body: beforeBody });
  const afterId = await appendLog(request, { at: afterMidnight, tz: "Asia/Seoul", body: afterBody });

  await page.goto("/", { waitUntil: "networkidle" });
  await connectRead(page);
  await page.getByTestId("day-input").fill("2020-01-01");
  await expect(page.locator(`[data-testid="timeline-item"][data-log-id="${beforeId}"] .qs-timeline-time`)).toHaveText(
    "23:59",
  );
  await expect(page.locator(`[data-testid="timeline-item"][data-log-id="${afterId}"]`)).toHaveCount(0);

  await page.getByTestId("day-input").fill("2020-01-02");
  await expect(page.locator(`[data-testid="timeline-item"][data-log-id="${afterId}"] .qs-timeline-time`)).toHaveText(
    "00:00",
  );
  await expect(page.locator(`[data-testid="timeline-item"][data-log-id="${beforeId}"]`)).toHaveCount(0);

  const originalUrl = new URL(page.url()).origin;
  const utcContext = await browser.newContext({
    baseURL: originalUrl,
    timezoneId: "UTC",
    locale: "ko-KR",
    viewport: { width: 1440, height: 900 },
  });
  const utcPage = await utcContext.newPage();
  await utcPage.goto("/", { waitUntil: "networkidle" });
  await connectRead(utcPage);
  await utcPage.getByTestId("day-input").fill("2020-01-01");
  const utcItem = utcPage.locator(`[data-testid="timeline-item"][data-log-id="${beforeId}"]`);
  await expect(utcItem).toBeVisible();
  await expect(utcItem.locator(".qs-timeline-time")).toHaveText("23:59");
  await expect(utcItem).toContainText("Asia/Seoul");
  await expect(utcPage.locator(`[data-testid="timeline-item"][data-log-id="${afterId}"]`)).toHaveCount(0);
  await utcContext.close();
});

test("Today distinguishes 401, 403, and network failures and recovers on retry", async ({ page }) => {
  let failure = "401";
  await page.route("**/q/day/**", async (route) => {
    if (failure === "401") {
      await route.fulfill({
        status: 401,
        contentType: "application/edn",
        body: '{:ok false :error {:code :qs/unauthorized :message "unauthorized"}}',
      });
      return;
    }
    if (failure === "403") {
      await route.fulfill({
        status: 403,
        contentType: "application/edn",
        body: '{:ok false :error {:code :qs/forbidden :message "forbidden"}}',
      });
      return;
    }
    if (failure === "network") {
      await route.abort("failed");
      return;
    }
    await route.continue();
  });

  await page.goto("/", { waitUntil: "networkidle" });
  await connectRead(page);
  await expect(page.getByTestId("today-error")).toHaveAttribute("data-error-kind", "auth");
  await expect(page.getByTestId("today-error")).toContainText("읽기 토큰이 없거나 거부되었습니다");

  failure = "403";
  await page.getByTestId("today-retry").click();
  await expect(page.getByTestId("today-error")).toContainText("조회 권한이 없습니다");

  failure = "network";
  await page.getByTestId("today-retry").click();
  await expect(page.getByTestId("today-error")).toHaveAttribute("data-error-kind", "network");
  await expect(page.getByTestId("today-error")).toContainText("서버에 연결할 수 없습니다");

  failure = "pass";
  await page.getByTestId("today-retry").click();
  await expect(page.getByTestId("today-loaded")).toBeVisible();
});

test("long Korean text wraps at 360px without horizontal overflow", async ({ page, request }) => {
  const tz = "Asia/Seoul";
  const body = "가나다라마바사아자차카타파하".repeat(24);
  const id = await appendLog(request, { at: new Date().toISOString(), tz, body });
  await page.setViewportSize({ width: 360, height: 800 });
  await page.goto("/", { waitUntil: "networkidle" });
  await connectRead(page);
  const item = page.locator(`[data-testid="timeline-item"][data-log-id="${id}"]`);
  await expect(item).toBeVisible();
  await expect(item).toContainText(body);
  const overflow = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(overflow).toBeLessThanOrEqual(0);
  const bodyBox = await item.locator(".qs-timeline-body").boundingBox();
  expect(bodyBox.width).toBeLessThanOrEqual(296);
});

test("a late response after a date change cannot replace the newly selected day", async ({ page }) => {
  await page.route("**/q/day/2019-01-01*", async (route) => {
    await new Promise((resolve) => setTimeout(resolve, 1_500));
    await route.continue();
  });
  await page.goto("/", { waitUntil: "networkidle" });
  await connectRead(page);
  await expect(page.getByTestId("today-loaded")).toBeVisible();
  await page.getByTestId("day-input").fill("2019-01-01");
  await page.getByTestId("day-input").fill("2019-01-02");
  await expect(page.getByTestId("today-empty")).toBeVisible();
  await page.waitForTimeout(2_000);
  await expect(page.getByTestId("day-input")).toHaveValue("2019-01-02");
  await expect(page.getByTestId("today-empty")).toBeVisible();
});

test("UTC day boundaries and a DST transition keep recorded local calendar labels", async ({ page, browser, request }) => {
  const utcBeforeId = await appendLog(request, {
    at: "2020-01-01T23:59:00Z",
    tz: "UTC",
    body: "UTC 자정 전 기록",
  });
  const utcAfterId = await appendLog(request, {
    at: "2020-01-02T00:00:00Z",
    tz: "UTC",
    body: "UTC 자정 후 기록",
  });
  const dstBeforeId = await appendLog(request, {
    at: "2026-03-08T06:30:00Z",
    tz: "America/New_York",
    body: "DST 전 01:30 기록",
  });
  const dstAfterId = await appendLog(request, {
    at: "2026-03-08T07:30:00Z",
    tz: "America/New_York",
    body: "DST 후 03:30 기록",
  });

  await page.goto("/", { waitUntil: "networkidle" });
  const origin = new URL(page.url()).origin;
  const utcContext = await browser.newContext({
    baseURL: origin,
    timezoneId: "UTC",
    locale: "ko-KR",
    viewport: { width: 1440, height: 900 },
  });
  const utcPage = await utcContext.newPage();
  await utcPage.goto("/", { waitUntil: "networkidle" });
  await connectRead(utcPage);
  await utcPage.getByTestId("day-input").fill("2020-01-01");
  await expect(
    utcPage.locator(`[data-testid="timeline-item"][data-log-id="${utcBeforeId}"] .qs-timeline-time`),
  ).toHaveText("23:59");
  await expect(utcPage.locator(`[data-testid="timeline-item"][data-log-id="${utcAfterId}"]`)).toHaveCount(0);
  await utcPage.getByTestId("day-input").fill("2020-01-02");
  await expect(
    utcPage.locator(`[data-testid="timeline-item"][data-log-id="${utcAfterId}"] .qs-timeline-time`),
  ).toHaveText("00:00");
  await utcContext.close();

  await connectRead(page);
  await page.getByTestId("day-input").fill("2026-03-08");
  await expect(
    page.locator(`[data-testid="timeline-item"][data-log-id="${dstBeforeId}"] .qs-timeline-time`),
  ).toHaveText("01:30");
  await expect(
    page.locator(`[data-testid="timeline-item"][data-log-id="${dstAfterId}"] .qs-timeline-time`),
  ).toHaveText("03:30");
  await expect(page.locator(`[data-testid="timeline-item"][data-log-id="${dstBeforeId}"]`)).toContainText(
    "America/New_York",
  );
});
