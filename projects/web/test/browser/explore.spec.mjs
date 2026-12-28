import crypto from "node:crypto";
import { test, expect } from "@playwright/test";
import { clientTokens, authorization, parseEnvelope, backendUrl } from "./helpers.mjs";

const tokens = clientTokens();

function valueOf(value) {
  return value && typeof value === "object" && "val" in value ? value.val : value;
}

function localDate(date, timeZone = "Asia/Seoul") {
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

async function postEdn(request, path, body, token = tokens.admin) {
  const response = await request.post(`${backendUrl}${path}`, {
    headers: {
      ...authorization(token),
      "Content-Type": "application/edn",
      Accept: "application/edn",
    },
    data: body,
  });
  expect(response.status(), `${path}: ${await response.text()}`).toBeLessThan(300);
  return parseEnvelope(await response.text());
}

async function createAnchor(request, { handle = null, code = null, label = null, tags = [] }) {
  const desigs = [];
  if (handle) {
    desigs.push(`{:desig/scheme :handle :desig/value ${JSON.stringify(handle)} :desig/primary? true}`);
  }
  if (code) {
    desigs.push(`{:desig/scheme :code :desig/value ${JSON.stringify(code)} :desig/primary? true}`);
  }
  if (label) {
    desigs.push(`{:desig/scheme :label :desig/value ${JSON.stringify(label)} :desig/primary? true}`);
  }
  const response = await postEdn(
    request,
    "/cmd/anchor",
    `{:anchor/tags #{${tags.map((tag) => `:${tag}`).join(" ")}} :desigs [${desigs.join(" ")}]}`,
  );
  expect(response.ok).toBe(true);
  return valueOf(response.data["anchor/id"]);
}

async function appendLog(request, { id = uuidv7(), at = new Date(), tz = "Asia/Seoul", kind = "entry", body, props = null }) {
  const propsEdn = props ? ` :log/props {${props}}` : "";
  const edn =
    `{:log/id #uuid "${id}" :log/at #inst "${at.toISOString()}" :log/tz "${tz}"` +
    ` :log/kind :${kind} :log/body ${JSON.stringify(body)}${propsEdn}}`;
  const response = await request.post(`${backendUrl}/cmd/log`, {
    headers: {
      ...authorization(tokens.append),
      "Content-Type": "application/edn",
      Accept: "application/edn",
    },
    data: edn,
  });
  expect(response.status(), await response.text()).toBe(201);
  return id;
}

async function getAnchorDetail(request, id) {
  const response = await request.get(`${backendUrl}/q/anchors/${id}`, {
    headers: { ...authorization(tokens.read), Accept: "application/edn" },
  });
  expect(response.status()).toBe(200);
  return parseEnvelope(await response.text()).data;
}

async function mergeAnchor(request, sourceId, targetId) {
  const response = await postEdn(
    request,
    "/cmd/anchor/merge",
    `{:source-id #uuid "${sourceId}" :target-id #uuid "${targetId}"}`,
  );
  expect(response.ok).toBe(true);
}

async function retireDesig(request, desigId) {
  const response = await postEdn(
    request,
    "/cmd/desig/retire",
    `{:desig/id #uuid "${desigId}"}`,
  );
  expect(response.ok).toBe(true);
}

async function setTtt(request, { id, state = "snoozed", at }) {
  const response = await postEdn(
    request,
    "/cmd/ttt/set",
    `{:ttt/target #uuid "${id}" :ttt/state :${state} :ttt/rule :rule/effort` +
      ` :ttt/until #inst "${at.toISOString()}"}`,
  );
  expect(response.ok).toBe(true);
}

async function connectRead(page) {
  await page.getByTestId("connection-open").click();
  await page.getByTestId("read-token").fill(tokens.read);
  await page.getByTestId("connection-submit").click();
  await expect(page.getByTestId("connection-dialog")).toHaveCount(0);
}

async function seedAnchorAndLog(request) {
  const nonce = `${Date.now()}-${crypto.randomBytes(3).toString("hex")}`;
  const handle = `@aidlab${nonce.replace(/[^a-zA-Z0-9._-]/g, "")}`;
  const anchorId = await createAnchor(request, { handle, tags: ["browser"] });
  const body = `Calendar Effort 탐색 ${nonce} ${handle}`;
  const logId = await appendLog(request, { body });
  return { anchorId, handle, body, logId, nonce };
}

test("Calendar, Effort, and Horizon use real API data and fit five viewports", async ({ page, request }) => {
  const seed = await seedAnchorAndLog(request);
  for (const viewport of [
    { width: 360, height: 800 },
    { width: 412, height: 915 },
    { width: 768, height: 1024 },
    { width: 1024, height: 768 },
    { width: 1440, height: 900 },
  ]) {
    await page.setViewportSize(viewport);
    await page.goto("/?view=calendar", { waitUntil: "networkidle" });
    await connectRead(page);
    await expect(page.getByTestId("calendar-view")).toBeVisible();
    await expect(page.getByTestId("calendar-heading")).toBeVisible();
    const overflow = await page.evaluate(
      () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
    );
    expect(overflow, `${viewport.width}x${viewport.height} calendar`).toBeLessThanOrEqual(0);
    if (viewport.width < 768) {
      await expect(page.getByTestId("top-calendar")).toBeVisible();
      await expect(page.getByTestId("top-effort")).toBeVisible();
      await expect(page.getByTestId("top-horizon")).toBeVisible();
      await expect(page.getByTestId("bottom-today")).toBeVisible();
      await expect(page.getByTestId("bottom-capture")).toBeVisible();
      await expect(page.getByTestId("bottom-resume")).toBeVisible();
      await expect(page.getByTestId("activity-calendar")).toHaveCount(0);
    } else {
      await expect(page.getByTestId("activity-calendar")).toBeVisible();
      await expect(page.getByTestId("activity-effort")).toBeVisible();
      await expect(page.getByTestId("activity-horizon")).toBeVisible();
      await expect(page.getByTestId("top-calendar")).toHaveCount(0);
    }
    await expect(page.getByText("Atlas")).toHaveCount(0);
    await expect(
      page.getByTestId("calendar-record").filter({ hasText: seed.body }).first(),
    ).toBeVisible();
    await page.getByTestId(viewport.width < 768 ? "top-effort" : "activity-effort").click();
    await expect(page.getByTestId("effort-view")).toBeVisible();
    await page.getByTestId("effort-query").fill(seed.handle);
    await page.getByTestId("effort-search").click();
    await expect(page.getByTestId("effort-detail")).toContainText(seed.handle);
    await page.getByTestId("effort-ref").first().waitFor();
    await page.getByTestId(viewport.width < 768 ? "top-horizon" : "activity-horizon").click();
    await expect(page.getByTestId("horizon-view")).toBeVisible();
    await expect(page.getByTestId("horizon-item").filter({ hasText: seed.handle }).first()).toBeVisible();
    await expect(page.getByTestId("horizon-readonly")).toContainText("읽기 전용");
    await page.getByTestId(viewport.width < 768 ? "bottom-today" : "activity-today").click();
    await expect(page.getByTestId("today-view")).toBeVisible();
  }
});

test("Calendar record to anchor to related record restores selection and scroll", async ({ page, request }) => {
  const seed = await seedAnchorAndLog(request);
  const day = localDate(new Date());
  await page.goto("/?view=calendar", { waitUntil: "networkidle" });
  await connectRead(page);
  await expect(page.getByTestId("calendar-day-input")).toHaveValue(day);
  const record = page.getByTestId("calendar-record").filter({ hasText: seed.body }).first();
  await expect(record).toBeVisible();
  await record.getByTestId("calendar-select").click();
  await expect(page.getByTestId("calendar-detail")).toContainText(seed.body);
  await expect(page.getByTestId("calendar-detail")).toContainText(seed.handle);
  await expect(page.getByTestId("calendar-mention-current-note")).toContainText("현재 지칭 해석");
  expect(
    await page.evaluate(() => {
      const detail = document.querySelector('[data-testid="calendar-detail"]');
      const holder = detail?.closest("li");
      return {
        inList: Boolean(holder?.closest("ol")),
        previousSelected: Boolean(holder?.previousElementSibling?.classList.contains("is-selected")),
      };
    }),
  ).toEqual({ inList: true, previousSelected: true });
  await page.getByTestId("calendar-anchor-link").filter({ hasText: seed.handle }).click();
  await expect(page.getByTestId("effort-view")).toBeVisible();
  await expect(page.getByTestId("effort-detail")).toContainText(seed.handle);
  await expect(page.getByTestId("effort-ref").filter({ hasText: seed.body }).first()).toBeVisible();
  await expect(page.getByTestId("effort-refs")).toContainText("기록 당시의 대상·소유 관계를 확정하지 않습니다");
  await page.getByTestId("effort-return-calendar").click();
  await expect(page.getByTestId("calendar-view")).toBeVisible();
  await expect(page.getByTestId("calendar-day-input")).toHaveValue(day);
  const returned = page.locator(
    `[data-testid="calendar-record"][data-log-id="${seed.logId}"].is-selected`,
  );
  await expect(returned).toBeVisible();
  await expect
    .poll(() => page.evaluate(() => document.activeElement?.getAttribute("data-testid")))
    .toBe("calendar-record");
  await expect
    .poll(() =>
      page.evaluate((logId) => {
        const node = document.querySelector(
          `[data-testid="calendar-record"][data-log-id="${logId}"]`,
        );
        if (!node) return null;
        const rect = node.getBoundingClientRect();
        const main = document.querySelector(".qs-main");
        const mainRect = main?.getBoundingClientRect();
        return mainRect ? rect.top >= mainRect.top - 2 && rect.bottom <= mainRect.bottom + 2 : null;
      }, seed.logId),
    )
    .toBe(true);

  await page.locator(`[data-testid="calendar-record"][data-log-id="${seed.logId}"]`)
    .getByTestId("calendar-select")
    .click();
  await page.getByTestId("calendar-anchor-link").filter({ hasText: seed.handle }).click();
  await page.getByTestId("effort-ref").filter({ hasText: seed.body }).first().getByTestId("effort-open-log").click();
  await expect(page.getByTestId("calendar-view")).toBeVisible();
  await expect(page.getByTestId("calendar-day-input")).toHaveValue(day);
  await expect(returned).toBeVisible();
});

test("Horizon shows server lenses and a read-only TTT queue and opens Effort", async ({ page, request }) => {
  const nonce = `${Date.now()}-${crypto.randomBytes(3).toString("hex")}`;
  const handle = `@due${nonce.replace(/[^a-zA-Z0-9._-]/g, "")}`;
  const anchorId = await createAnchor(request, { handle, tags: ["horizon"] });
  const until = new Date(Date.now() + 60 * 60 * 1000);
  await setTtt(request, { id: anchorId, state: "snoozed", at: until });
  const futureQueue = await request.get(
    `${backendUrl}/q/ttt/queue?as-of=${encodeURIComponent(new Date(until.getTime() + 60 * 60 * 1000).toISOString())}`,
    { headers: { ...authorization(tokens.read), Accept: "application/edn" } },
  );
  expect(futureQueue.status()).toBe(200);
  const queued = parseEnvelope(await futureQueue.text());
  expect(queued.data.items.map((item) => valueOf(item["ttt/target"]))).toContain(anchorId);
  await page.goto("/?view=horizon", { waitUntil: "networkidle" });
  await connectRead(page);
  await expect(page.getByTestId("horizon-view")).toBeVisible();
  await expect(page.getByTestId("horizon-item").filter({ hasText: handle }).first()).toBeVisible();
  const horizonItem = page.getByTestId("horizon-item").filter({ hasText: handle }).first();
  await expect(horizonItem).not.toContainText(/마감 \d+\.\d{4,}일/);
  await expect(page.getByTestId("horizon-queue")).toBeVisible();
  await expect(page.getByTestId("horizon-queue-empty")).toBeVisible();
  await expect(page.getByTestId("horizon-readonly")).toContainText("읽기 전용");
  await page.getByTestId("horizon-lens-review").click();
  await expect(page.getByTestId("horizon-lens-review")).toHaveAttribute("aria-pressed", "true");
  await expect(page.getByTestId("horizon-view")).toBeVisible();
  await page.getByTestId("horizon-lens-work").click();
  await expect(page.getByTestId("horizon-lens-work")).toHaveAttribute("aria-pressed", "true");
  await expect(page.getByTestId("horizon-item").filter({ hasText: handle }).first()).toBeVisible();
  await page
    .getByTestId("horizon-item")
    .filter({ hasText: handle })
    .first()
    .getByTestId("horizon-open-anchor")
    .click();
  await expect(page.getByTestId("effort-view")).toBeVisible();
  await expect(page.getByTestId("effort-detail")).toContainText(handle);
});

test("Calendar today recalculates after local midnight", async ({ page }) => {
  await page.clock.install({ time: new Date("2026-12-28T14:59:00Z") });
  await page.goto("/?view=calendar", { waitUntil: "networkidle" });
  await connectRead(page);
  await expect(page.getByTestId("calendar-day-input")).toHaveValue("2026-12-28");
  await page.clock.fastForward(2 * 60 * 1000);
  await page.getByTestId("calendar-today").click();
  await expect(page.getByTestId("calendar-day-input")).toHaveValue("2026-12-29");
});

test("Effort shows ambiguous candidates, merged and retired sources, and not-found", async ({ page, request }) => {
  const nonce = `${Date.now()}-${crypto.randomBytes(3).toString("hex")}`;
  const label = `공유 이름 ${nonce}`;
  const labelA = await createAnchor(request, { label, tags: ["ambiguous"] });
  const labelB = await createAnchor(request, { label, tags: ["ambiguous"] });
  const mergeSource = `@merge${nonce.replace(/[^a-zA-Z0-9._-]/g, "")}`;
  const mergeTarget = `@target${nonce.replace(/[^a-zA-Z0-9._-]/g, "")}`;
  const sourceId = await createAnchor(request, { handle: mergeSource });
  const targetId = await createAnchor(request, { handle: mergeTarget });
  await mergeAnchor(request, sourceId, targetId);
  const retiredHandle = `@retired${nonce.replace(/[^a-zA-Z0-9._-]/g, "")}`;
  const retiredCode = `RET-${nonce.replace(/[^A-Za-z0-9]/g, "")}`.toUpperCase();
  const retiredId = await createAnchor(request, { handle: retiredHandle, code: retiredCode });
  const retiredDetail = await getAnchorDetail(request, retiredId);
  const retiredDesig = retiredDetail.desigs.find((desig) => desig["desig/scheme"] === "code");
  await retireDesig(request, valueOf(retiredDesig["desig/id"]));

  await page.goto("/?view=effort", { waitUntil: "networkidle" });
  await connectRead(page);
  await page.getByTestId("effort-query").fill(label);
  await page.getByTestId("effort-search").click();
  await expect(page.getByTestId("effort-ambiguous")).toBeVisible();
  await expect(page.getByTestId("effort-candidate")).toHaveCount(2);
  await page.getByTestId("effort-candidate").first().click();
  await expect(page.getByTestId("effort-detail")).toBeVisible();
  await expect(page.getByTestId("effort-detail")).toContainText(label);

  await page.getByTestId("effort-query").fill(mergeSource);
  await page.getByTestId("effort-search").click();
  await expect(page.getByTestId("effort-resolve-note")).toContainText(shortId(sourceId));
  await expect(page.getByTestId("effort-resolve-note")).toContainText(shortId(targetId));
  await expect(page.getByTestId("effort-resolve-note")).toContainText("과거 기록의 대상·소유 관계를 확정한 것은 아닙니다");
  await expect(page.getByTestId("effort-detail")).toContainText(mergeTarget);
  await expect(page.getByTestId("effort-anchor-list")).toContainText("병합됨");

  await page.getByTestId("effort-query").fill(retiredCode);
  await page.getByTestId("effort-search").click();
  await expect(page.getByTestId("effort-resolve-note")).toContainText("retired-desig");
  await expect(page.getByTestId("effort-detail")).toContainText("퇴역");

  await page.getByTestId("effort-query").fill(`no-such-anchor-${nonce}`);
  await page.getByTestId("effort-search").click();
  await expect(page.getByTestId("effort-not-found")).toBeVisible();
  await expect(page.getByText("Atlas")).toHaveCount(0);
});

function shortId(id) {
  return String(id).slice(0, 8);
}

test("Calendar week shows retroactive and checkpoint records and an empty day honestly", async ({ page, request }) => {
  const now = new Date();
  const tz = "Asia/Seoul";
  const today = localDate(now, tz);
  const entryBody = `Calendar week entry ${now.getTime()}`;
  const checkpointBody = `Calendar week checkpoint ${now.getTime()}`;
  const retroBody = `Calendar week retro ${now.getTime()}`;
  await appendLog(request, { at: now, tz, body: entryBody });
  await appendLog(request, { at: now, tz, kind: "checkpoint", body: checkpointBody });
  await appendLog(request, {
    at: new Date(now.getTime() - 7 * 24 * 60 * 60 * 1000),
    tz,
    body: retroBody,
  });
  await page.goto("/?view=calendar", { waitUntil: "networkidle" });
  await connectRead(page);
  await expect(page.getByTestId("calendar-day")).toContainText(entryBody);
  await expect(page.getByTestId("calendar-day")).toContainText(checkpointBody);
  await expect(page.getByTestId("calendar-retroactive")).toContainText(retroBody);
  await page.getByTestId("calendar-mode-week").click();
  await expect(page.getByTestId("calendar-week")).toBeVisible();
  await expect(page.getByTestId("calendar-week-day")).toHaveCount(7);
  await expect(page.getByTestId("calendar-week")).toContainText(entryBody);
  await expect(page.getByTestId("calendar-week")).toContainText(checkpointBody);
  await expect(page.getByTestId("calendar-week")).toContainText(retroBody);
  await page.getByTestId("calendar-day-input").fill("2000-01-02");
  await expect(page.getByTestId("calendar-week-day").first()).toContainText("기록 없음");
  await page.getByTestId("calendar-mode-day").click();
  await expect(page.getByTestId("calendar-empty")).toBeVisible();
  await expect(page.getByTestId("calendar-empty")).toContainText("가용 시간");
});

test("Calendar week keeps loaded days when one day fails", async ({ page, request }) => {
  const now = new Date();
  const today = localDate(now);
  const week = weekDates(today);
  const failingDay = week.find((day) => day !== today);
  const seed = await seedAnchorAndLog(request);
  await page.route(`**/q/day/${failingDay}*`, (route) =>
    route.fulfill({
      status: 500,
      contentType: "application/edn",
      body: '{:ok false :error {:code :qs/internal :message "fixture failure"}}',
    }),
  );
  await page.goto("/?view=calendar", { waitUntil: "networkidle" });
  await connectRead(page);
  await page.getByTestId("calendar-mode-week").click();
  await expect(page.getByTestId("calendar-week")).toBeVisible();
  await expect(page.getByTestId("calendar-week-error")).toBeVisible();
  await expect(
    page.locator(`[data-testid="calendar-week-day"][data-day="${failingDay}"]`).getByTestId(
      "calendar-week-day-error",
    ),
  ).toBeVisible();
  await expect(
    page.getByTestId("calendar-record").filter({ hasText: seed.body }).first(),
  ).toBeVisible();
});

test("Calendar keeps the newly selected day when an older day response arrives late", async ({ page, request }) => {
  const now = new Date();
  const today = localDate(now);
  const tomorrow = addDays(today, 1);
  const seed = await seedAnchorAndLog(request);
  let delayed = false;
  await page.route(`**/q/day/${today}*`, async (route) => {
    if (!delayed) {
      delayed = true;
      await new Promise((resolve) => setTimeout(resolve, 1500));
    }
    await route.continue();
  });
  await page.goto("/?view=calendar", { waitUntil: "networkidle" });
  await connectRead(page);
  await page.getByTestId("calendar-day-input").fill(tomorrow);
  await expect(page.getByTestId("calendar-day-input")).toHaveValue(tomorrow);
  await expect(page.getByTestId("calendar-empty")).toBeVisible();
  await page.waitForTimeout(1800);
  await expect(page.getByTestId("calendar-day-input")).toHaveValue(tomorrow);
  await expect(page.getByTestId("calendar-record").filter({ hasText: seed.body })).toHaveCount(0);
  await expect(page.getByTestId("calendar-empty")).toBeVisible();
});

function weekDates(day) {
  const date = new Date(`${day}T12:00:00Z`);
  const dayOfWeek = date.getUTCDay();
  const mondayOffset = dayOfWeek === 0 ? -6 : 1 - dayOfWeek;
  date.setUTCDate(date.getUTCDate() + mondayOffset);
  return Array.from({ length: 7 }, (_, index) => {
    const item = new Date(date);
    item.setUTCDate(item.getUTCDate() + index);
    return item.toISOString().slice(0, 10);
  });
}

test("Resume reconstructs explicit props, source, time, target, and query scope", async ({ page, browser, request }) => {
  const now = new Date();
  const past = new Date(now.getTime() - 24 * 60 * 60 * 1000);
  const pastDay = localDate(past);
  const completedBody = `Resume completed ${now.getTime()}`;
  const incompleteBody = `Resume incomplete ${now.getTime()}`;
  const completedId = await appendLog(request, {
    at: past,
    body: completedBody,
    props:
      ':planning/outcome :completed :planning/spent-min 12 ' +
      ':planning/resume "다음에는 테스트부터" :planning/action-kind :main ' +
      ':planning/action "메인 작업"',
  });
  await appendLog(request, {
    at: now,
    body: incompleteBody,
    props: ':planning/outcome :incomplete :planning/action-kind :precheck ' +
      ':planning/action "사전 점검"',
  });
  await page.goto("/?view=resume", { waitUntil: "networkidle" });
  await connectRead(page);
  await expect(page.getByTestId("resume-list")).toBeVisible();
  await expect(page.getByTestId("resume-scope")).toContainText("전체 로그");
  await expect(page.getByTestId("resume-scope")).toContainText("서버 원문");
  await expect(page.getByTestId("resume-scope")).toContainText("최신순");
  await expect(page.getByTestId("resume-item").first().getByTestId("resume-memo")).toBeVisible();
  const completed = page.getByTestId("resume-item").filter({ hasText: completedBody });
  await expect(completed).toContainText(pastDay);
  await expect(completed).toContainText("행동: 메인 작업");
  await expect(completed).toContainText("실제 기록: 완료 · 12분");
  await expect(completed.getByTestId("resume-memo")).toContainText("다음에는 테스트부터");
  await expect(completed).toContainText(`log ${shortId(completedId)}`);
  const itemOrder = await page
    .getByTestId("resume-item")
    .evaluateAll((items) => items.map((item) => item.textContent ?? ""));
  expect(itemOrder.findIndex((text) => text.includes(completedBody))).toBeLessThan(
    itemOrder.findIndex((text) => text.includes(incompleteBody)),
  );
  const incomplete = page.getByTestId("resume-item").filter({ hasText: incompleteBody });
  await expect(incomplete).toContainText("실제 기록: 중단");
  await expect(incomplete.locator('[data-testid="resume-memo"]')).toHaveCount(0);
  const malformedBody = `Resume malformed ${now.getTime()}`;
  await appendLog(request, {
    at: now,
    body: malformedBody,
    props:
      ':planning/resume 123 :planning/action-kind "bogus" ' +
      ':planning/outcome :mystery :planning/action 42',
  });
  await page.getByTestId("resume-refresh").click();
  const malformed = page.getByTestId("resume-item").filter({ hasText: malformedBody });
  await expect(malformed).toBeVisible();
  await expect(malformed.locator('[data-testid="resume-memo"]')).toHaveCount(0);

  const secondContext = await browser.newContext({ viewport: { width: 412, height: 915 }, locale: "ko-KR", timezoneId: "Asia/Seoul" });
  const secondPage = await secondContext.newPage();
  await secondPage.goto("/?view=resume", { waitUntil: "networkidle" });
  await connectRead(secondPage);
  await expect(secondPage.getByTestId("resume-item").filter({ hasText: completedBody })).toBeVisible();
  await expect(secondPage.getByTestId("resume-item").filter({ hasText: completedBody })).toContainText(
    "다음에는 테스트부터",
  );
  await secondContext.close();
});

test("Read-missing exploration modes stay explicit and do not query records", async ({ page }) => {
  const queries = [];
  page.on("request", (request) => {
    if (request.url().includes("/q/")) queries.push(request.url());
  });
  await page.goto("/?view=calendar", { waitUntil: "networkidle" });
  await expect(page.getByTestId("calendar-view")).toBeVisible();
  await expect(page.getByTestId("mode-needs-read")).toContainText("Calendar");
  await page.getByTestId("activity-effort").click();
  await expect(page.getByTestId("mode-needs-read")).toContainText("Effort");
  await page.getByTestId("activity-horizon").click();
  await expect(page.getByTestId("mode-needs-read")).toContainText("Horizon");
  await page.getByTestId("activity-calendar").click();
  await expect(page.getByTestId("mode-needs-read")).toContainText("Calendar");
  await expect(page.getByTestId("mode-needs-read")).toContainText("읽기 토큰");
  expect(queries).toHaveLength(0);
});

test("Calendar anchor links wrap long mentions at 360px without overflow", async ({ page, request }) => {
  const seed = await seedAnchorAndLog(request);
  await page.setViewportSize({ width: 360, height: 800 });
  await page.goto("/?view=calendar", { waitUntil: "networkidle" });
  await connectRead(page);
  const record = page.getByTestId("calendar-record").filter({ hasText: seed.body }).first();
  await record.getByTestId("calendar-select").click();
  await expect(page.getByTestId("calendar-detail")).toContainText(seed.body);
  const link = page.getByTestId("calendar-anchor-link").filter({ hasText: seed.handle });
  await expect(link).toBeVisible();
  const box = await link.boundingBox();
  expect(box.x).toBeGreaterThanOrEqual(0);
  expect(box.x + box.width).toBeLessThanOrEqual(360);
  const overflow = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(overflow).toBeLessThanOrEqual(0);
});
