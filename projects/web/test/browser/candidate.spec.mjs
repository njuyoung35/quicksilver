import crypto from "node:crypto";
import { execFileSync } from "node:child_process";
import path from "node:path";
import { parseEDNString } from "edn-data";
import { test, expect } from "@playwright/test";
import { clientTokens, authorization, parseEnvelope, backendUrl } from "./helpers.mjs";

const tokens = clientTokens();
const repoRoot = path.resolve(import.meta.dirname, "../../../..");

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

function ednValue(value) {
  if (typeof value === "string" && value.startsWith(":")) return value;
  return JSON.stringify(value);
}

function logEdn({ id, at, tz = "Asia/Seoul", kind = "entry", body, props }) {
  const propsEdn = props
    ? ` :log/props {${Object.entries(props)
        .map(([key, value]) => `${key} ${ednValue(value)}`)
        .join(" ")}}`
    : "";
  return `{:log/id #uuid "${id}" :log/at #inst "${at}" :log/tz "${tz}" :log/kind :${kind} :log/body ${JSON.stringify(body)}${propsEdn}}`;
}

async function appendLog(request, { id = uuidv7(), at, tz, kind, body, props }) {
  const response = await request.post(`${backendUrl}/cmd/log`, {
    headers: {
      ...authorization(tokens.append),
      "Content-Type": "application/edn",
      Accept: "application/edn",
    },
    data: logEdn({ id, at, tz, kind, body, props }),
  });
  expect(response.status()).toBe(201);
  const envelope = parseEnvelope(await response.text());
  expect(envelope.ok).toBe(true);
  return id;
}

async function connectBoth(page) {
  await page.getByTestId("connection-open").click();
  await page.getByTestId("read-token").fill(tokens.read);
  await page.getByTestId("append-token").fill(tokens.append);
  await page.getByTestId("connection-submit").click();
  await expect(page.getByTestId("connection-dialog")).toHaveCount(0);
}

async function connectRead(page) {
  await page.getByTestId("connection-open").click();
  await page.getByTestId("read-token").fill(tokens.read);
  await page.getByTestId("connection-submit").click();
  await expect(page.getByTestId("connection-dialog")).toHaveCount(0);
}

async function ensureCandidateFormOpen(page) {
  if (!(await page.getByTestId("candidate-name").isVisible())) {
    await page.getByTestId("candidate-form").locator("summary").first().click();
  }
}

async function ensureOccupiedOpen(page) {
  if (!(await page.getByTestId("candidate-prep-start").isVisible())) {
    await page.getByTestId("candidate-occupied").locator("summary").click();
  }
}

async function fillActualCandidate(page) {
  await ensureCandidateFormOpen(page);
  await page.getByTestId("candidate-name").fill("검사 오류 재현");
  await page.getByTestId("candidate-estimate").fill("35");
  await page.getByTestId("candidate-equipment").selectOption("ready");
  await page.getByTestId("candidate-prerequisites").selectOption("met");
  await page.getByTestId("candidate-window-start").fill("19:00");
  await page.getByTestId("candidate-window-end").fill("21:00");
  await ensureOccupiedOpen(page);
  const pairs = [
    ["candidate-prep-start", "19:00"],
    ["candidate-prep-end", "19:15"],
    ["candidate-appointment1-start", "19:40"],
    ["candidate-appointment1-end", "20:10"],
    ["candidate-appointment2-start", "20:00"],
    ["candidate-appointment2-end", "20:20"],
    ["candidate-finish-start", "20:50"],
    ["candidate-finish-end", "21:00"],
  ];
  for (const [testid, value] of pairs) {
    await page.getByTestId(testid).fill(value);
  }
  await page.getByTestId("candidate-evaluate").click();
  await expect(page.getByTestId("candidate-main-status")).toHaveText("규칙상 차단");
}

function normalizeCliLogs(dayView) {
  return (dayView.entries ?? []).map((entry) => {
    const log = entry?.tag === ":log" ? entry.val : entry;
    const props = log?.props?.tag ? log.props.val : (log?.props ?? {});
    return { ...log, props, id: log?.id?.val ?? log?.id };
  });
}

function runCli(args, token) {
  return execFileSync("mise", ["x", "--", "./scripts/qs", ...args], {
    cwd: repoRoot,
    env: {
      ...process.env,
      QS_URL: backendUrl,
      QS_TOKEN: token,
      QS_TZ: "Asia/Seoul",
    },
    encoding: "utf8",
    timeout: 30_000,
  });
}

test("Resume is a real third destination with an honest empty state", async ({ page }) => {
  await page.goto("/", { waitUntil: "networkidle" });
  await connectBoth(page);
  await page.getByTestId("activity-resume").click();
  await expect(page.getByTestId("resume-view")).toBeVisible();
  await expect(page.getByTestId("resume-heading")).toHaveText("다음 재개 지점");
  await expect(page.getByTestId("resume-empty")).toBeVisible();
  await expect(page.getByTestId("resume-empty")).toContainText("기록이 없다고 과거를 미수행으로 단정하지 않습니다");
  await expect(page.getByTestId("activity-resume")).toHaveAttribute("aria-current", "page");
  await expect(page.getByTestId("activity-capture")).toBeVisible();
});

test("Today keeps Planning experimental and the lab boundary is explicit", async ({ page }) => {
  await page.goto("/", { waitUntil: "networkidle" });
  await expect(page.getByTestId("today-view")).toBeVisible();
  await expect(page.getByTestId("candidate-card")).toHaveCount(0);
  await expect(page.getByTestId("candidate-name")).toHaveCount(0);
  await page.getByTestId("open-lab").click();
  await expect(page.getByTestId("lab-view")).toBeVisible();
  await expect(page.getByTestId("lab-heading")).toHaveText("Planning 실험 표면");
  await expect(page.getByTestId("lab-boundary")).toContainText("Today 기본 화면과 분리");
  await expect(page.getByTestId("candidate-card")).toBeVisible();
  await expect(page.getByTestId("candidate-heading")).toContainText("세션 조건으로 평가한 후보");
  await expect(page.getByTestId("candidate-main-task-state")).toContainText("저장된 채택 아님");
  await expect(page.getByTestId("candidate-main-task-state")).not.toContainText("계획: 채택됨");
  await page.getByTestId("activity-today").click();
  await expect(page.getByTestId("today-view")).toBeVisible();
  await expect(page.getByTestId("candidate-card")).toHaveCount(0);
});

test("knowledge failure limits candidate judgment instead of guessing", async ({ page }) => {
  await page.route("**/knowledge/planning.edn", (route) =>
    route.fulfill({ status: 404, contentType: "text/plain", body: "missing" }));
  await page.goto("/?view=lab", { waitUntil: "networkidle" });
  await page.getByTestId("candidate-load-demo").click();
  await expect(page.getByTestId("candidate-main-status")).toHaveText("지식 정본 오류");
  await expect(page.getByTestId("candidate-main-status")).not.toContainText("규칙상 가능");
});

test("demo candidate shows the 55/30 blocked fixture and explicit demo boundary", async ({ page }) => {
  await page.goto("/?view=lab", { waitUntil: "networkidle" });
  await expect(page.getByTestId("candidate-status")).toHaveText("미확인");
  await page.getByTestId("candidate-load-demo").click();
  await expect(page.getByTestId("candidate-main-status")).toHaveText("규칙상 차단");
  await expect(page.getByTestId("candidate-precheck-status")).toHaveText("규칙상 가능");
  await expect(page.getByTestId("candidate-window-summary")).toContainText("가용 합계 55분 · 최장 연속 30분");
  await expect(page.getByTestId("candidate-window-summary")).toContainText("점유 65분 · 겹침 10분");
  await expect(page.getByTestId("candidate-main-reasons")).toContainText("연속 가용 구간 · 연속 구간 부족");
  await expect(page.getByTestId("candidate-demo-badge")).toHaveText("가상 예시 · 실제 일정 아님");
  await expect(page.getByTestId("candidate-main-record-button")).toBeDisabled();
  await expect(page.getByTestId("candidate-main-select")).toBeDisabled();
  await expect(page.getByTestId("candidate-name")).not.toBeVisible();

  await page.getByTestId("candidate-call-cancelled").check();
  await expect(page.getByTestId("candidate-main-status")).toHaveText("규칙상 가능");
  await expect(page.getByTestId("candidate-window-summary")).toContainText("가용 합계 65분 · 최장 연속 40분");
  await expect(page.getByTestId("candidate-window-summary")).toContainText("점유 55분");

  await ensureCandidateFormOpen(page);
  await page.getByTestId("candidate-equipment").selectOption("unknown");
  await expect(page.getByTestId("candidate-main-status")).toHaveText("미확인");
  await expect(page.getByTestId("candidate-main-reasons")).toContainText("장비 · 미확인");
});

test("candidate and Resume cards hold across all five viewport widths", async ({ page, request }) => {
  const body = `M5 resume card ${Date.now()}`;
  await appendLog(request, {
    at: new Date().toISOString(),
    body,
    props: {
      ":planning/outcome": ":completed",
      ":planning/spent-min": 12,
      ":planning/resume": "다음에는 테스트부터",
    },
  });
  for (const viewport of [
    { width: 360, height: 800 },
    { width: 412, height: 915 },
    { width: 768, height: 1024 },
    { width: 1024, height: 768 },
    { width: 1440, height: 900 },
  ]) {
    await page.setViewportSize(viewport);
    await page.goto("/", { waitUntil: "networkidle" });
    await connectRead(page);
    await page.getByTestId(viewport.width < 768 ? "bottom-resume" : "activity-resume").click();
    await expect(page.getByTestId("resume-view")).toBeVisible();
    const item = page.locator('[data-testid="resume-item"]').filter({ hasText: body });
    await expect(item).toBeVisible();
    const overflow = await page.evaluate(
      () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
    );
    expect(overflow, `${viewport.width}x${viewport.height}`).toBeLessThanOrEqual(0);
    const padding = await item.evaluate((element) => getComputedStyle(element).padding);
    expect(padding).toBe("16px");
    const radius = await item.evaluate((element) => getComputedStyle(element).borderRadius);
    expect(radius).toBe("12px");

    await page.goto("/?view=lab", { waitUntil: "networkidle" });
    await page.getByTestId("candidate-load-demo").click();
    await expect(page.getByTestId("candidate-main-status")).toHaveText("규칙상 차단");
    const candidateOverflow = await page.evaluate(
      () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
    );
    expect(candidateOverflow, `${viewport.width}x${viewport.height}`).toBeLessThanOrEqual(0);
    const cardPadding = await page.getByTestId("candidate-card").evaluate(
      (element) => getComputedStyle(element).padding,
    );
    expect(cardPadding).toBe("16px");
  }
});

test("precheck completion leaves the main task open and Resume stores the evidence", async ({ page, request }) => {
  test.setTimeout(120_000);
  const today = localDate(new Date(), "Asia/Seoul");
  const pastDay = addDays(today, -1);
  const body = `M5 precheck completion ${Date.now()}`;
  const pastBody = `M5 previous-day resume ${Date.now()}`;
  const pastAt = new Date(`${pastDay}T03:00:00Z`).toISOString();
  const pastId = await appendLog(request, {
    at: pastAt,
    body: pastBody,
    props: {
      ":planning/outcome": ":completed",
      ":planning/spent-min": 5,
      ":planning/resume": "어제 남긴 재개 지점",
    },
  });

  await page.goto("/?view=lab", { waitUntil: "networkidle" });
  await connectBoth(page);
  await fillActualCandidate(page);
  await expect(page.getByTestId("candidate-precheck-status")).toHaveText("규칙상 가능");
  await page.getByTestId("candidate-precheck-record-button").click();
  await expect(page.getByTestId("capture-context")).toContainText("10분 읽기 점검");
  await page.getByTestId("capture-input").fill(body);
  await page.getByTestId("capture-spent-min").fill("10");
  await page.getByTestId("capture-outcome").selectOption("completed");
  await page.getByTestId("capture-resume").fill("오류 재현 화면부터 이어서");
  await page.getByTestId("capture-submit").click();
  await expect(page.getByTestId("capture-receipt")).toBeVisible();
  const logId = await page.getByTestId("capture-receipt").getAttribute("data-log-id");
  expect(logId).toBeTruthy();

  const logResponse = await request.get(`${backendUrl}/q/logs`, { headers: authorization(tokens.read) });
  expect(logResponse.status()).toBe(200);
  const logs = parseEnvelope(await logResponse.text()).data;
  const saved = logs.find((entry) => entry["log/body"] === body);
  expect(saved).toBeTruthy();
  expect(saved["log/props"]).toMatchObject({
    "planning/outcome": "completed",
    "planning/spent-min": 10,
    "planning/resume": "오류 재현 화면부터 이어서",
    "planning/action-kind": "precheck",
    "planning/action": "10분 읽기 점검",
  });
  expect(saved["log/props"]["planning/action-kind"]).not.toBe("main");

  await page.getByTestId("open-lab").click();
  await expect(page.getByTestId("lab-view")).toBeVisible();
  await expect(page.getByTestId("candidate-precheck-record")).toContainText("최근 기록: 완료 · 10분");
  await expect(page.getByTestId("candidate-main-record")).toContainText("기록 없음 · 실제 소요 미상");
  await expect(page.getByTestId("candidate-main-task-state")).toContainText("Task 상태: open");
  await expect(page.getByTestId("candidate-main-status")).toHaveText("규칙상 차단");
  await page.getByTestId("activity-today").click();
  await expect(page.getByTestId("timeline-item").filter({ hasText: body })).toBeVisible();

  await page.getByTestId("activity-resume").click();
  await expect(page.getByTestId("resume-list")).toBeVisible();
  const item = page.locator('[data-testid="resume-item"]').filter({ hasText: body });
  await expect(item).toBeVisible();
  await expect(item.locator('[data-testid="resume-memo"]')).toContainText("오류 재현 화면부터 이어서");
  await expect(item).toContainText("본 검사와 별개");
  await expect(page.locator('[data-testid="resume-item"]').filter({ hasText: pastBody })).toBeVisible();

  const cliToday = parseEDNString(
    runCli(["today", "--format", "edn", "--tz", "Asia/Seoul"], tokens.read),
    { mapAs: "object", keywordAs: "string" },
  );
  const cliSaved = normalizeCliLogs(cliToday).find((entry) => entry.body === body);
  expect(cliSaved).toBeTruthy();
  expect(cliSaved.props.outcome).toBe("completed");
  expect(cliSaved.props["spent-min"]).toBe(10);
  expect(cliSaved.props.resume).toBe("오류 재현 화면부터 이어서");
  expect(cliSaved.props["action-kind"]).toBe("precheck");

  await page.getByTestId("activity-today").click();
  await page.getByTestId("day-input").fill(pastDay);
  await expect(page.getByTestId("candidate-card")).toHaveCount(0);
  await expect(page.getByTestId("timeline-item").filter({ hasText: pastBody })).toBeVisible();
  const cliPast = parseEDNString(
    runCli(["day", pastDay, "--format", "edn", "--tz", "Asia/Seoul"], tokens.read),
    { mapAs: "object", keywordAs: "string" },
  );
  expect(normalizeCliLogs(cliPast).some((entry) => entry.id === pastId)).toBeTruthy();
});
