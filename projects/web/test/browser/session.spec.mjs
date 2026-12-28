import crypto from "node:crypto";
import fs from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import { test, expect, chromium } from "@playwright/test";
import { clientTokens, authorization, parseEnvelope, backendUrl } from "./helpers.mjs";

const tokens = clientTokens();

async function login(page, { remember = true } = {}) {
  await page.getByTestId("connection-open").click();
  await page.getByTestId("read-token").fill(tokens.read);
  await page.getByTestId("append-token").fill(tokens.append);
  if (!remember) await page.getByTestId("session-remember").uncheck();
  await page.getByTestId("connection-submit").click();
  await expect(page.getByTestId("connection-dialog")).toHaveCount(0);
}

async function expectReadableToday(page) {
  await expect(page.getByTestId("today-needs-read")).toHaveCount(0);
  await expect(
    page.getByTestId("today-loaded").or(page.getByTestId("today-empty")),
  ).toBeVisible();
}

async function sessionCookie(context) {
  const cookies = await context.cookies();
  return cookies.find((cookie) => cookie.name === "qs_session" || cookie.name === "__Host-qs_session");
}

async function logsFor(request, body) {
  const response = await request.get(`${backendUrl}/q/logs?limit=200`, {
    headers: authorization(tokens.read),
  });
  expect(response.status()).toBe(200);
  return parseEnvelope(await response.text()).data.filter((entry) => entry["log/body"] === body);
}

test("a remembered web session survives reload and keeps bearer tokens out of browser storage", async ({ page, context }) => {
  const consoleMessages = [];
  page.on("console", (message) => consoleMessages.push(message.text()));
  await page.goto("/?view=today", { waitUntil: "networkidle" });
  await login(page);
  await expectReadableToday(page);

  const cookie = await sessionCookie(context);
  expect(cookie, "web session cookie").toBeTruthy();
  expect(cookie.httpOnly).toBe(true);
  expect(cookie.sameSite).toBe("Lax");
  expect(cookie.path).toBe("/");
  expect(cookie.expires).toBeGreaterThan(Date.now() / 1000);
  expect(cookie.secure).toBe(false);
  await page.getByTestId("connection-open").click();
  await expect(page.getByTestId("session-persistence")).toContainText("이 브라우저에 저장");
  await page.keyboard.press("Escape");

  const leaked = await page.evaluate(async (bearerTokens) => {
    const values = [location.href, document.cookie, document.documentElement.outerHTML];
    for (const storage of [localStorage, sessionStorage]) {
      for (let index = 0; index < storage.length; index += 1) {
        values.push(storage.getItem(storage.key(index)));
      }
    }
    const databases = await indexedDB.databases();
    for (const info of databases) {
      const records = await new Promise((resolve, reject) => {
        const request = indexedDB.open(info.name);
        request.onerror = () => reject(request.error);
        request.onsuccess = () => {
          const db = request.result;
          const storeNames = [...db.objectStoreNames];
          if (storeNames.length === 0) {
            db.close();
            resolve([]);
            return;
          }
          const transaction = db.transaction(storeNames, "readonly");
          const rows = [];
          for (const storeName of storeNames) {
            const get = transaction.objectStore(storeName).getAll();
            get.onsuccess = () => rows.push(...get.result);
          }
          transaction.oncomplete = () => {
            db.close();
            resolve(rows);
          };
          transaction.onerror = () => reject(transaction.error);
        };
      });
      values.push(JSON.stringify(records));
    }
    if (window.caches) {
      for (const name of await caches.keys()) {
        const cache = await caches.open(name);
        values.push(name);
        for (const request of await cache.keys()) values.push(request.url);
      }
    }
    return bearerTokens.filter((token) => values.some((value) => typeof value === "string" && value.includes(token)));
  }, [tokens.read, tokens.append, tokens.admin]);
  expect(leaked).toEqual([]);
  expect(consoleMessages.join(" ")).not.toContain(tokens.read);
  expect(consoleMessages.join(" ")).not.toContain(tokens.append);
  expect(await page.evaluate(() => document.cookie)).not.toContain("qs_session");

  await page.reload({ waitUntil: "networkidle" });
  await expectReadableToday(page);
  await expect(page.getByTestId("connection-dialog")).toHaveCount(0);
});

test("this-time-only login uses a browser-session cookie without Max-Age", async ({ page, context }) => {
  await page.goto("/?view=today", { waitUntil: "networkidle" });
  await login(page, { remember: false });
  await expectReadableToday(page);
  const cookie = await sessionCookie(context);
  expect(cookie).toBeTruthy();
  expect(cookie.expires).toBe(-1);
  await page.getByTestId("connection-open").click();
  await expect(page.getByTestId("session-persistence")).toContainText("이번만");
  await page.keyboard.press("Escape");
  const response = await page.evaluate(async () => {
    const session = await (await fetch("/web/session")).json();
    return session.authenticated;
  });
  expect(response).toBe(true);
  await page.reload({ waitUntil: "networkidle" });
  await expectReadableToday(page);
});

test("a remembered session survives a full browser process restart", async () => {
  const userDataDir = await fs.mkdtemp(path.join(os.tmpdir(), "qs-session-profile-"));
  const webUrl = `http://127.0.0.1:${process.env.QS_E2E_WEB_PORT || "14173"}/?view=today`;
  try {
    const first = await chromium.launchPersistentContext(userDataDir, {
      headless: true,
      viewport: { width: 1440, height: 900 },
      locale: "ko-KR",
      timezoneId: "Asia/Seoul",
    });
    try {
      const page = first.pages()[0] ?? (await first.newPage());
      await page.goto(webUrl, { waitUntil: "networkidle" });
      await login(page);
      await expectReadableToday(page);
    } finally {
      await first.close();
    }
    const second = await chromium.launchPersistentContext(userDataDir, {
      headless: true,
      viewport: { width: 1440, height: 900 },
      locale: "ko-KR",
      timezoneId: "Asia/Seoul",
    });
    try {
      const page = second.pages()[0] ?? (await second.newPage());
      await page.goto(webUrl, { waitUntil: "networkidle" });
      await expect(page.getByTestId("connection-dialog")).toHaveCount(0);
      await expectReadableToday(page);
    } finally {
      await second.close();
    }
  } finally {
    await fs.rm(userDataDir, { recursive: true, force: true });
  }
});

test("logout clears the web session and returns to the login boundary", async ({ page, context }) => {
  await page.goto("/?view=today", { waitUntil: "networkidle" });
  await login(page);
  await expectReadableToday(page);
  await page.getByTestId("connection-open").click();
  await page.getByTestId("session-logout").click();
  await expect(page.getByTestId("session-logout")).toHaveCount(0);
  await expect(page.getByTestId("connection-dialog")).toBeVisible();
  expect(await sessionCookie(context)).toBeUndefined();
  expect(
    await page.evaluate(async () => (await (await fetch("/web/session")).json()).authenticated),
  ).toBe(false);
  await page.getByTestId("connection-dialog").getByRole("button", { name: "닫기" }).first().click();
  await expect(page.getByTestId("today-needs-read")).toBeVisible();
});

test("web session changes require the per-session CSRF header", async ({ page, request }) => {
  await page.goto("/?view=capture", { waitUntil: "networkidle" });
  await login(page);
  const csrf = await page.evaluate(async () => (await (await fetch("/web/session")).json()).csrfToken);
  const body = `M5 csrf ${Date.now()}`;
  const id = crypto.randomUUID();
  const at = new Date().toISOString();
  const edn = `{:log/id #uuid "${id}" :log/at #inst "${at}" :log/tz "Asia/Seoul" :log/kind :entry :log/body ${JSON.stringify(body)}}`;
  const send = (csrfToken) =>
    page.evaluate(async ({ edn, csrfToken }) => {
      const response = await fetch("/cmd/log", {
        method: "POST",
        headers: {
          "Content-Type": "application/edn",
          Accept: "application/edn",
          ...(csrfToken ? { "X-QS-CSRF": csrfToken } : {}),
        },
        body: edn,
      });
      return {
        status: response.status,
        text: await response.text(),
        allowOrigin: response.headers.get("access-control-allow-origin"),
        cacheControl: response.headers.get("cache-control"),
      };
    }, { edn, csrfToken });

  const blocked = await send(null);
  expect(blocked.status).toBe(403);
  expect(blocked.text).toContain("bad-csrf");
  expect(blocked.allowOrigin).toBeNull();
  expect(blocked.cacheControl).toBe("no-store");
  expect(blocked.text).not.toContain(tokens.read);
  expect(blocked.text).not.toContain(tokens.append);

  const accepted = await send(csrf);
  expect(accepted.status).toBe(201);
  expect(accepted.allowOrigin).toBeNull();
  expect(accepted.cacheControl).toBe("no-store");
  const matches = await logsFor(request, body);
  expect(matches).toHaveLength(1);
  expect(matches[0]["log/id"]?.val ?? matches[0]["log/id"]).toBe(id);
  expect(await page.evaluate(() => document.cookie)).not.toContain("qs_session");
});
