import { test, expect } from "@playwright/test";
import { clientTokens, authorization, parseEnvelope, backendUrl } from "./helpers.mjs";

const tokens = clientTokens();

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
  return parseEnvelope(await response.text()).data.filter((entry) => entry["log/body"] === body);
}

function addDays(day, amount) {
  const date = new Date(`${day}T12:00:00Z`);
  date.setUTCDate(date.getUTCDate() + amount);
  return date.toISOString().slice(0, 10);
}

function localDay(timeZone = "Asia/Seoul") {
  return new Intl.DateTimeFormat("en-CA", {
    timeZone,
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
  }).format(new Date());
}

test("the outbox reconnects after a higher IndexedDB version closes its connection", async ({ page }) => {
  await page.goto("/?view=capture", { waitUntil: "networkidle" });
  await expect(
    page.getByTestId("outbox-empty").or(page.getByTestId("outbox-item").first()),
  ).toBeVisible();
  await page.evaluate(async () => {
    await new Promise((resolve, reject) => {
      const request = indexedDB.open("quicksilver-outbox", 2);
      request.onupgradeneeded = () => {};
      request.onsuccess = () => {
        request.result.close();
        resolve();
      };
      request.onerror = () => reject(request.error);
    });
  });
  const body = `M5 idb upgrade ${Date.now()}`;
  await page.getByTestId("capture-input").fill(body);
  await page.getByTestId("capture-submit").click();
  await expect(page.getByTestId("capture-status")).toContainText("이 기기에 저장했습니다");
  await expect(page.getByTestId("outbox-item")).toContainText(body);
  expect(
    await page.evaluate(async () => {
      const request = indexedDB.open("quicksilver-outbox");
      return await new Promise((resolve, reject) => {
        request.onsuccess = () => {
          const version = request.result.version;
          request.result.close();
          resolve(version);
        };
        request.onerror = () => reject(request.error);
      });
    }),
  ).toBe(2);
});

test("an in-flight sending record recovers after the first page closes", async ({ page, context, request }) => {
  await page.goto("/?view=capture", { waitUntil: "networkidle" });
  await connect(page);
  await page.route("**/cmd/log", async (route) => {
    if (route.request().method() === "POST") {
      await new Promise(() => {});
    } else {
      await route.continue();
    }
  });
  const body = `M5 interrupted send ${Date.now()}`;
  await page.getByTestId("capture-input").fill(body);
  await page.getByTestId("capture-submit").click();
  await expect(page.getByTestId("outbox-item")).toContainText("전송 중");
  await page.close();

  const reopened = await context.newPage();
  await reopened.goto("/?view=capture", { waitUntil: "networkidle" });
  await expect(reopened.getByTestId("outbox-count")).toContainText("0건", { timeout: 15_000 });
  await expect(reopened.getByTestId("outbox-receipt")).toBeVisible();
  const matches = await logsFor(request, body);
  expect(matches).toHaveLength(1);
});

test("deleting a queued record requires confirmation and keeps it when IndexedDB delete fails", async ({ page }) => {
  await page.addInitScript(() => {
    const originalDelete = IDBObjectStore.prototype.delete;
    IDBObjectStore.prototype.delete = function (...args) {
      if (this.name === "items") {
        throw new DOMException("Simulated local delete failure", "QuotaExceededError");
      }
      return originalDelete.apply(this, args);
    };
  });
  await page.goto("/?view=capture", { waitUntil: "networkidle" });
  const body = `M5 delete guard ${Date.now()}`;
  await page.getByTestId("capture-input").fill(body);
  await page.getByTestId("capture-submit").click();
  const item = page.getByTestId("outbox-item");
  await expect(item).toContainText(body);

  let dialogs = 0;
  let accept = false;
  page.on("dialog", async (dialog) => {
    dialogs += 1;
    expect(dialog.message()).toContain("삭제");
    if (accept) {
      await dialog.accept();
    } else {
      await dialog.dismiss();
    }
  });
  await page.getByTestId("outbox-remove").click();
  await expect.poll(() => dialogs).toBe(1);
  await expect(item).toHaveCount(1);

  accept = true;
  await page.getByTestId("outbox-remove").click();
  await expect.poll(() => dialogs).toBe(2);
  await expect(page.getByTestId("outbox-error")).toContainText("삭제하지 못했습니다");
  await expect(item).toHaveCount(1);
  await expect(page.getByTestId("capture-input")).toHaveValue(body);
});

test("a sending record cannot be deleted while the request is in flight", async ({ page, request }) => {
  await page.goto("/?view=capture", { waitUntil: "networkidle" });
  await connect(page);
  let release;
  const gate = new Promise((resolve) => {
    release = resolve;
  });
  await page.route("**/cmd/log", async (route) => {
    if (route.request().method() !== "POST") return route.continue();
    await gate;
    await route.continue();
  });
  const body = `M5 delete sending ${Date.now()}`;
  await page.getByTestId("capture-input").fill(body);
  await page.getByTestId("capture-submit").click();
  await expect(page.getByTestId("outbox-item")).toContainText("전송 중");
  await expect(page.getByTestId("outbox-remove")).toBeDisabled();
  await expect(page.getByTestId("outbox-retry")).toBeDisabled();
  release();
  await expect(page.getByTestId("capture-receipt")).toBeVisible();
  const matches = await logsFor(request, body);
  expect(matches).toHaveLength(1);
});

test("a 201 response with invalid counts or entries is not accepted as saved", async ({ page, request }) => {
  let phase = 0;
  await page.route("**/cmd/log", async (route) => {
    if (route.request().method() !== "POST") return route.continue();
    phase += 1;
    if (phase === 1) {
      await route.fulfill({
        status: 201,
        contentType: "application/edn",
        body: "{:ok true :data {:inserted 2 :skipped 0 :entries []} :meta {:tx-id 1}}",
      });
      return;
    }
    if (phase === 2) {
      await route.fulfill({
        status: 201,
        contentType: "application/edn",
        body: '{:ok true :data {:inserted 1 :skipped 0 :entries [{:log/id #uuid "00000000-0000-7000-8000-000000000001"}]} :meta {:tx-id 2}}',
      });
      return;
    }
    await route.continue();
  });
  await page.goto("/?view=capture", { waitUntil: "networkidle" });
  await connect(page);
  const body = `M5 contract guard ${Date.now()}`;
  await page.getByTestId("capture-input").fill(body);
  await page.getByTestId("capture-submit").click();
  await expect(page.getByTestId("outbox-item")).toContainText("저장을 확인하지 못했습니다");
  await expect(page.getByTestId("outbox-item")).toContainText("전송 보류");
  await expect(page.getByTestId("capture-input")).toHaveValue(body);
  expect(phase).toBe(1);
  await page.waitForTimeout(1500);
  expect(phase).toBe(1);

  await page.getByTestId("outbox-retry").click();
  await expect.poll(() => phase, { timeout: 5000 }).toBe(2);
  await expect(page.getByTestId("outbox-item")).toContainText("저장을 확인하지 못했습니다");
  await page.getByTestId("outbox-retry").click();
  await expect(page.getByTestId("capture-receipt")).toBeVisible();
  await expect(page.getByTestId("outbox-count")).toContainText("0건");
  const matches = await logsFor(request, body);
  expect(matches).toHaveLength(1);
});

test("a malformed 502 proxy body is retried with the same frozen payload", async ({ page, request }) => {
  let first = true;
  const submitted = [];
  page.on("request", (event) => {
    if (event.method() === "POST" && event.url().endsWith("/cmd/log")) {
      const payload = parseEnvelope(event.postData() || "{}");
      submitted.push(payload["log/id"]?.val ?? payload["log/id"]);
    }
  });
  await page.route("**/cmd/log", async (route) => {
    if (first) {
      first = false;
      await route.fulfill({
        status: 502,
        contentType: "text/html",
        body: "<html><body>bad gateway</body></html>",
      });
      return;
    }
    await route.continue();
  });
  await page.goto("/?view=capture", { waitUntil: "networkidle" });
  await connect(page);
  const body = `M5 malformed gateway ${Date.now()}`;
  await page.getByTestId("capture-input").fill(body);
  await page.getByTestId("capture-submit").click();
  await expect(page.getByTestId("capture-receipt")).toBeVisible({ timeout: 15_000 });
  expect(submitted.length).toBeGreaterThanOrEqual(2);
  expect(new Set(submitted).size).toBe(1);
  const matches = await logsFor(request, body);
  expect(matches).toHaveLength(1);
});

test("a background ACK keeps the selected Today day and an unrelated draft", async ({ page, context, request }) => {
  const captureDay = localDay();
  const otherDay = addDays(captureDay, -7);
  await page.goto("/?view=capture", { waitUntil: "networkidle" });
  const body = `M5 background ack ${Date.now()}`;
  await page.getByTestId("capture-input").fill(body);
  await page.getByTestId("capture-submit").click();
  await expect(page.getByTestId("outbox-item")).toContainText(body);

  await page.getByTestId("activity-today").click();
  await page.getByTestId("day-input").fill(otherDay);
  await expect(page.getByTestId("day-input")).toHaveValue(otherDay);
  await page.getByTestId("activity-capture").click();
  await page.getByTestId("capture-input").fill("new draft while pending");

  const second = await context.newPage();
  await second.goto("/?view=capture", { waitUntil: "networkidle" });
  await connect(second);
  await expect(second.getByTestId("outbox-count")).toContainText("0건");
  await expect(page.getByTestId("capture-pending-count")).toHaveCount(0, { timeout: 15_000 });
  await expect(page.getByTestId("capture-input")).toHaveValue("new draft while pending");
  await expect(page.getByTestId("outbox-count")).toContainText("0건");
  await page.getByTestId("activity-today").click();
  await expect(page.getByTestId("day-input")).toHaveValue(otherDay);
  const matches = await logsFor(request, body);
  expect(matches).toHaveLength(1);
});
