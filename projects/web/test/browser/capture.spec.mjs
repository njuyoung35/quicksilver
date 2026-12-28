import { test, expect } from "@playwright/test";
import { clientTokens, authorization, parseEnvelope, backendUrl } from "./helpers.mjs";

const tokens = clientTokens();

async function logsFor(request, body) {
  const response = await request.get(`${backendUrl}/q/logs?limit=200`, {
    headers: authorization(tokens.read),
  });
  expect(response.status()).toBe(200);
  const envelope = parseEnvelope(await response.text());
  expect(envelope.ok).toBe(true);
  return envelope.data.filter((entry) => entry["log/body"] === body);
}

test("Today, Capture, and Resume fit all supported viewport widths", async ({ page }) => {
  for (const viewport of [
    { width: 360, height: 800 },
    { width: 412, height: 915 },
    { width: 768, height: 1024 },
    { width: 1024, height: 768 },
    { width: 1440, height: 900 },
  ]) {
    await page.setViewportSize(viewport);
    await page.goto("/", { waitUntil: "networkidle" });
    await expect(page.getByTestId("today-view")).toBeVisible();
    await expect(page.locator("#qs-main-content")).toBeFocused();
    await expect(page.locator("html")).toHaveAttribute("data-theme", "dark");
    await expect(page.getByTestId("today-heading")).toBeVisible();
    await expect(page.getByTestId("day-prev")).toBeVisible();
    await expect(page.getByTestId("today-needs-read").or(page.getByTestId("today-loaded"))).toBeVisible();
    const horizontalOverflow = await page.evaluate(
      () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
    );
    expect(horizontalOverflow, `${viewport.width}x${viewport.height}`).toBeLessThanOrEqual(0);
    if (viewport.width < 768) {
      await expect(page.getByTestId("bottom-today")).toBeVisible();
      await expect(page.getByTestId("bottom-capture")).toBeVisible();
      await expect(page.getByTestId("bottom-resume")).toBeVisible();
      await expect(page.getByTestId("activity-today")).toHaveCount(0);
      await expect(page.getByTestId("activity-resume")).toHaveCount(0);
      await expect(page.getByTestId("sidebar-toggle")).toHaveCount(0);
      const mainBox = await page.locator("#qs-main-content").boundingBox();
      const navBox = await page.locator(".qs-bottom-nav").boundingBox();
      expect(mainBox.y + mainBox.height, `${viewport.width}x${viewport.height}`).toBeLessThanOrEqual(navBox.y + 1);
      expect(navBox.height, `${viewport.width}x${viewport.height}`).toBeGreaterThanOrEqual(56);
      const prevBox = await page.getByTestId("day-prev").boundingBox();
      expect(prevBox.height, `${viewport.width}x${viewport.height}`).toBeGreaterThanOrEqual(44);
      await page.getByTestId("bottom-capture").click();
    } else {
      await expect(page.getByTestId("bottom-today")).toHaveCount(0);
      await expect(page.getByTestId("activity-today")).toBeVisible();
      await expect(page.getByTestId("activity-resume")).toBeVisible();
      await expect(page.getByTestId("sidebar-toggle")).toBeVisible();
      const activityBox = await page.locator(".qs-activity").boundingBox();
      expect(activityBox.width, `${viewport.width}x${viewport.height}`).toBe(48);
      const contentMaxWidth = await page.locator(".qs-today-content").evaluate(
        (element) => getComputedStyle(element).maxWidth,
      );
      expect(contentMaxWidth).toBe("760px");
      if (viewport.width >= 1024) {
        const sidebarBox = await page.locator(".qs-sidebar").boundingBox();
        expect(sidebarBox.width, `${viewport.width}x${viewport.height}`).toBe(260);
      } else {
        await expect(page.locator(".qs-sidebar")).toHaveCount(0);
      }
      await page.getByTestId("activity-capture").click();
    }
    await expect(page.getByTestId("capture-input")).toBeFocused();
    const box = await page.getByTestId("capture-input").boundingBox();
    expect(box.width, `${viewport.width}x${viewport.height}`).toBeGreaterThan(200);
    await expect(page.getByTestId("capture-submit")).toBeVisible();
  }
});

test("tablet sidebar state matches the visible drawer geometry", async ({ page }) => {
  await page.setViewportSize({ width: 768, height: 1024 });
  await page.goto("/", { waitUntil: "networkidle" });
  const toggle = page.getByTestId("sidebar-toggle");
  await expect(toggle).toBeVisible();
  await expect(toggle).toHaveAttribute("aria-expanded", "false");
  await expect(page.locator(".qs-sidebar")).toHaveCount(0);
  const mainLeftBefore = await page.locator("#qs-main-content").evaluate((node) => node.getBoundingClientRect().left);
  await toggle.click();
  await expect(toggle).toHaveAttribute("aria-expanded", "true");
  const sidebar = page.locator(".qs-sidebar");
  await expect(sidebar).toBeVisible();
  await expect(page.getByTestId("sidebar-backdrop")).toBeVisible();
  const geometry = await page.evaluate(() => {
    const sidebarBox = document.querySelector(".qs-sidebar").getBoundingClientRect();
    const mainBox = document.querySelector("#qs-main-content").getBoundingClientRect();
    return {
      width: sidebarBox.width,
      sidebarLeft: sidebarBox.left,
      sidebarTop: sidebarBox.top,
      position: getComputedStyle(document.querySelector(".qs-sidebar")).position,
      mainLeft: mainBox.left,
    };
  });
  expect(geometry.width).toBe(360);
  expect(geometry.position).toBe("fixed");
  expect(geometry.sidebarLeft).toBe(0);
  expect(geometry.sidebarTop).toBe(48);
  expect(geometry.mainLeft).toBe(mainLeftBefore);
  await page.keyboard.press("Escape");
  await expect(toggle).toHaveAttribute("aria-expanded", "false");
  await expect(page.locator(".qs-sidebar")).toHaveCount(0);
  await toggle.click();
  await expect(toggle).toHaveAttribute("aria-expanded", "true");
  await toggle.click();
  await expect(toggle).toHaveAttribute("aria-expanded", "false");
  await expect(page.locator(".qs-sidebar")).toHaveCount(0);
});

test("no append token saves to this device and connecting sends the frozen payload", async ({ page, request }) => {
  const body = `M5 offline queue ${Date.now()}`;
  const submittedIds = [];
  page.on("request", (event) => {
    if (event.method() === "POST" && event.url().endsWith("/cmd/log")) {
      const payload = parseEnvelope(event.postData() || "{}");
      submittedIds.push(payload["log/id"]?.val ?? payload["log/id"]);
    }
  });

  await page.goto("/?view=capture", { waitUntil: "networkidle" });
  await page.getByTestId("capture-input").fill(body);
  await page.getByTestId("capture-submit").click();

  await expect(page.getByTestId("capture-status")).toContainText("이 기기에 저장했습니다");
  await expect(page.getByTestId("capture-input")).toHaveValue(body);
  await expect(page.getByTestId("outbox-count")).toContainText("1건");
  await expect(page.getByTestId("outbox-item")).toContainText(body);
  expect(submittedIds).toHaveLength(0);

  await page.getByTestId("connection-open").click();
  await page.getByTestId("read-token").fill(tokens.read);
  await page.getByTestId("append-token").fill(tokens.append);
  await page.getByTestId("connection-submit").click();
  await expect(page.getByTestId("connection-dialog")).toHaveCount(0);

  await expect(page.getByTestId("capture-receipt")).toBeVisible();
  await expect(page.getByTestId("capture-input")).toHaveValue("");
  await expect(page.getByTestId("outbox-count")).toContainText("0건");
  expect(submittedIds).toHaveLength(1);

  const matches = await logsFor(request, body);
  expect(matches).toHaveLength(1);
  expect(matches[0]["log/id"]?.val ?? matches[0]["log/id"]).toBe(submittedIds[0]);
});

test("Ctrl+Enter is ignored while an IME composition is active, then submits online", async ({ page }) => {
  const postRequests = [];
  page.on("request", (event) => {
    if (event.method() === "POST" && event.url().endsWith("/cmd/log")) {
      postRequests.push(event);
    }
  });
  await page.goto("/?view=capture", { waitUntil: "networkidle" });
  await page.getByTestId("connection-open").click();
  await page.getByTestId("read-token").fill(tokens.read);
  await page.getByTestId("append-token").fill(tokens.append);
  await page.getByTestId("connection-submit").click();
  await expect(page.getByTestId("connection-dialog")).toHaveCount(0);
  await page.getByTestId("capture-input").fill("IME 조합 검증");
  await page.getByTestId("capture-input").evaluate((element) => {
    element.dispatchEvent(new KeyboardEvent("keydown", {
      key: "Enter",
      code: "Enter",
      ctrlKey: true,
      isComposing: true,
      bubbles: true,
      cancelable: true,
    }));
  });
  await page.waitForTimeout(250);
  expect(postRequests).toHaveLength(0);
  await page.getByTestId("capture-input").dispatchEvent("keydown", {
    key: "Enter",
    code: "Enter",
    ctrlKey: true,
    isComposing: false,
    bubbles: true,
    cancelable: true,
  });
  await expect.poll(() => postRequests.length, { timeout: 10_000 }).toBe(1);
  await expect(page.getByTestId("capture-receipt")).toBeVisible();
});

test("connection settings focus the read token and Escape closes the dialog", async ({ page }) => {
  await page.goto("/", { waitUntil: "networkidle" });
  await page.getByTestId("connection-open").click();
  await expect(page.getByTestId("read-token")).toBeFocused();
  await page.keyboard.press("Escape");
  await expect(page.getByTestId("connection-dialog")).toHaveCount(0);
  await expect(page.getByTestId("connection-open")).toBeFocused();
});

test("client timeout auto-retries the same payload after the server commit", async ({ page, request }) => {
  const body = `M5 timeout retry ${Date.now()}`;
  const submittedIds = [];
  let firstRequest = true;
  page.on("request", (event) => {
    if (event.method() === "POST" && event.url().endsWith("/cmd/log")) {
      const payload = parseEnvelope(event.postData() || "{}");
      submittedIds.push(payload["log/id"]?.val ?? payload["log/id"]);
    }
  });
  await page.route("**/cmd/log", async (route) => {
    if (!firstRequest) {
      await route.continue();
      return;
    }
    firstRequest = false;
    const response = await route.fetch();
    await new Promise((resolve) => setTimeout(resolve, 13_500));
    try {
      await route.fulfill({ response });
    } catch {
      // The browser aborted this timed-out request; the server already committed.
    }
  });

  await page.goto("/?view=capture", { waitUntil: "networkidle" });
  await page.getByTestId("connection-open").click();
  await page.getByTestId("read-token").fill(tokens.read);
  await page.getByTestId("append-token").fill(tokens.append);
  await page.getByTestId("connection-submit").click();
  await expect(page.getByTestId("connection-dialog")).toHaveCount(0);
  await page.getByTestId("capture-input").fill(body);
  await page.getByTestId("capture-submit").click();

  await expect(page.getByTestId("capture-receipt")).toContainText("skipped 1", {
    timeout: 25_000,
  });
  await expect(page.getByTestId("capture-input")).toHaveValue("");
  await expect(page.getByTestId("outbox-count")).toContainText("0건");
  expect(submittedIds.length).toBeGreaterThanOrEqual(2);
  expect(new Set(submittedIds).size).toBe(1);

  const matches = await logsFor(request, body);
  expect(matches).toHaveLength(1);
});

test("gateway rejects role-mismatched and admin tokens before any capture is sent", async ({ page, request }) => {
  const body = `M5 role check ${Date.now()}`;
  const submittedIds = [];
  page.on("request", (event) => {
    if (event.method() === "POST" && event.url().endsWith("/cmd/log")) {
      const payload = parseEnvelope(event.postData() || "{}");
      submittedIds.push(payload["log/id"]?.val ?? payload["log/id"]);
    }
  });
  await page.goto("/?view=capture", { waitUntil: "networkidle" });
  await page.getByTestId("connection-open").click();
  await page.getByTestId("read-token").fill(tokens.read);
  await page.getByTestId("append-token").fill(tokens.read);
  await page.getByTestId("connection-submit").click();
  await expect(page.getByTestId("connection-dialog")).toBeVisible();
  await expect(page.getByTestId("connection-error")).toContainText("추가 토큰이 저장 역할이 아닙니다");

  await page.getByTestId("read-token").fill(tokens.admin);
  await page.getByTestId("connection-submit").click();
  await expect(page.getByTestId("connection-dialog")).toBeVisible();
  await expect(page.getByTestId("connection-error")).toContainText("관리자 토큰은 웹에서 사용할 수 없습니다");
  await expect(page.getByTestId("read-token")).toHaveValue("");

  await page.getByTestId("read-token").fill(tokens.read);
  await page.getByTestId("append-token").fill(tokens.append);
  await page.getByTestId("connection-submit").click();
  await expect(page.getByTestId("connection-dialog")).toHaveCount(0);

  await page.getByTestId("capture-input").fill(body);
  await page.getByTestId("capture-submit").click();
  await expect(page.getByTestId("capture-receipt")).toBeVisible();
  await expect(page.getByTestId("outbox-count")).toContainText("0건");
  expect(submittedIds).toHaveLength(1);
  const matches = await logsFor(request, body);
  expect(matches).toHaveLength(1);
});

test("network failure auto-retries with the same UUID", async ({ page, request }) => {
  const body = `M5 network retry ${Date.now()}`;
  const submittedIds = [];
  let failFirst = true;
  page.on("request", (event) => {
    if (event.method() === "POST" && event.url().endsWith("/cmd/log")) {
      const payload = parseEnvelope(event.postData() || "{}");
      submittedIds.push(payload["log/id"]?.val ?? payload["log/id"]);
    }
  });
  await page.route("**/cmd/log", async (route) => {
    if (failFirst) {
      failFirst = false;
      await route.abort("failed");
      return;
    }
    await route.continue();
  });

  await page.goto("/?view=capture", { waitUntil: "networkidle" });
  await page.getByTestId("connection-open").click();
  await page.getByTestId("read-token").fill(tokens.read);
  await page.getByTestId("append-token").fill(tokens.append);
  await page.getByTestId("connection-submit").click();
  await expect(page.getByTestId("connection-dialog")).toHaveCount(0);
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
