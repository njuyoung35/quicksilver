import assert from "node:assert/strict";
import http from "node:http";
import test from "node:test";
import { createSessionGateway } from "./session-gateway.mjs";

const roles = new Map([
  ["read-token", "read"],
  ["append-token", "append"],
  ["admin-token", "admin"],
]);

function write(res, status, body, headers = {}) {
  res.writeHead(status, { "content-type": "application/edn; charset=utf-8", ...headers });
  res.end(body);
}

async function startUpstream() {
  const seen = [];
  const server = http.createServer((req, res) => {
    const authorization = req.headers.authorization || null;
    const token = authorization ? authorization.replace(/^Bearer /, "") : null;
    seen.push({ path: req.url, authorization, method: req.method });
    if (req.url === "/sys/health") {
      write(res, 200, "{:ok true :data {:status :ok :auth/mode :enabled} :meta {:tx-id 1}}");
      return;
    }
    if (req.url === "/sys/whoami") {
      const role = roles.get(token);
      if (!role) {
        write(res, 401, '{:ok false :error {:code :unauthorized :message "no"}}');
        return;
      }
      write(res, 200, `{:ok true :data {:token/role :${role}} :meta {:tx-id 1}}`);
      return;
    }
    if (req.url.startsWith("/q/") || req.url === "/q") {
      if (!["read", "append", "admin"].includes(roles.get(token))) {
        write(res, 401, "{:ok false :error {:code :unauthorized :message \"no\"}}");
        return;
      }
      write(res, 200, "{:ok true :data {:items []} :meta {:tx-id 2}}");
      return;
    }
    if (req.url.startsWith("/cmd/")) {
      if (roles.get(token) !== "append") {
        write(res, 403, "{:ok false :error {:code :forbidden :message \"no\"}}");
        return;
      }
      write(res, 200, "{:ok true :data {:inserted 1 :skipped 0 :entries []} :meta {:tx-id 3}}");
      return;
    }
    write(res, 404, "{:ok false :error {:code :not-found :message \"no\"}}");
  });
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const port = server.address().port;
  return {
    url: `http://127.0.0.1:${port}`,
    seen,
    close: () => new Promise((resolve) => server.close(resolve)),
  };
}

async function startGateway(options) {
  const gateway = createSessionGateway(options);
  const server = http.createServer(async (req, res) => {
    const url = new URL(req.url, "http://localhost");
    try {
      if (await gateway.handle(req, res, url)) return;
      write(res, 404, "not found");
    } catch (_) {
      if (!res.headersSent) write(res, 500, "gateway error");
      else res.end();
    }
  });
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const port = server.address().port;
  return {
    gateway,
    origin: `http://127.0.0.1:${port}`,
    close: () => new Promise((resolve) => server.close(resolve)),
  };
}

function cookieFrom(response) {
  const header = response.headers.get("set-cookie") || "";
  return header.split(";")[0];
}

async function login(origin, body, headers = {}) {
  return fetch(`${origin}/web/session`, {
    method: "POST",
    headers: { "content-type": "application/json", origin, ...headers },
    body: JSON.stringify(body),
  });
}

test("browser session roles, admin rejection, cookie, and CSRF boundary", async (t) => {
  const upstream = await startUpstream();
  const gateway = await startGateway({
    apiOrigin: upstream.url,
    idleMs: 60_000,
    absoluteMs: 120_000,
  });
  t.after(async () => {
    await gateway.close();
    await upstream.close();
  });

  const anon = await fetch(`${gateway.origin}/web/session`);
  assert.equal(anon.status, 200);
  assert.equal((await anon.json()).authenticated, false);
  assert.equal(anon.headers.get("access-control-allow-origin"), null);

  const admin = await login(gateway.origin, { readToken: "admin-token", appendToken: "", remember: true });
  assert.equal(admin.status, 403);
  assert.match(await admin.text(), /관리자 토큰/);
  assert.equal(admin.headers.get("set-cookie"), null);

  const wrongField = await login(gateway.origin, { readToken: "read-token", appendToken: "read-token", remember: true });
  assert.equal(wrongField.status, 403);
  assert.match(await wrongField.text(), /추가 토큰/);

  const loginResponse = await login(gateway.origin, {
    readToken: "read-token",
    appendToken: "append-token",
    remember: true,
  });
  assert.equal(loginResponse.status, 200);
  const sessionBody = await loginResponse.json();
  assert.equal(sessionBody.authenticated, true);
  assert.equal(sessionBody.readRole, "read");
  assert.equal(sessionBody.appendRole, "append");
  assert.equal(sessionBody.remember, true);
  assert.doesNotMatch(JSON.stringify(sessionBody), /read-token|append-token|admin-token/);
  const cookieHeader = loginResponse.headers.get("set-cookie");
  assert.match(cookieHeader, /HttpOnly/);
  assert.match(cookieHeader, /SameSite=Lax/);
  assert.match(cookieHeader, /Path=\//);
  assert.match(cookieHeader, /Max-Age=120/);
  assert.equal(loginResponse.headers.get("cache-control"), "no-store");
  const cookie = cookieFrom(loginResponse);

  const bff = await fetch(`${gateway.origin}/q/today?tz=Asia%2FSeoul`, { headers: { cookie } });
  assert.equal(bff.status, 200);
  assert.equal(
    upstream.seen.some((item) => item.path === "/q/today?tz=Asia%2FSeoul"),
    true,
  );
  const noCsrf = await fetch(`${gateway.origin}/cmd/log`, {
    method: "POST",
    headers: { cookie, origin: gateway.origin, "content-type": "application/edn" },
    body: "{}",
  });
  assert.equal(noCsrf.status, 403);
  assert.match(await noCsrf.text(), /bad-csrf/);
  const csrf = await fetch(`${gateway.origin}/cmd/log`, {
    method: "POST",
    headers: {
      cookie,
      origin: gateway.origin,
      "x-qs-csrf": sessionBody.csrfToken,
      "content-type": "application/edn",
    },
    body: "{}",
  });
  assert.equal(csrf.status, 200);

  const nativeWithoutBearer = await fetch(`${gateway.origin}/.api/q/today`, { headers: { cookie } });
  assert.equal(nativeWithoutBearer.status, 401);
  const nativeWithRead = await fetch(`${gateway.origin}/.api/q/today`, {
    headers: { authorization: "Bearer read-token" },
  });
  assert.equal(nativeWithRead.status, 200);
  assert.equal(upstream.seen.some((item) => item.path === "/q/today" && item.authorization === "Bearer read-token"), true);
  const nativeHealth = await fetch(`${gateway.origin}/.api/sys/health`);
  assert.equal(nativeHealth.status, 200);

  const logout = await fetch(`${gateway.origin}/web/session`, {
    method: "DELETE",
    headers: { cookie, origin: gateway.origin, "x-qs-csrf": sessionBody.csrfToken },
  });
  assert.equal(logout.status, 200);
  assert.match(logout.headers.get("set-cookie"), /Max-Age=0/);
  assert.equal((await fetch(`${gateway.origin}/q/today`, { headers: { cookie } })).status, 401);
});

test("idle, absolute, and gateway restart require a fresh login", async (t) => {
  const upstream = await startUpstream();
  let now = 1_000_000;
  const first = await startGateway({
    apiOrigin: upstream.url,
    idleMs: 100,
    absoluteMs: 500,
    now: () => now,
  });
  t.after(async () => {
    await first.close();
    await upstream.close();
  });
  const loginResponse = await login(first.origin, { readToken: "read-token", remember: false });
  assert.equal(loginResponse.status, 200);
  const cookie = cookieFrom(loginResponse);
  now += 101;
  assert.equal((await fetch(`${first.origin}/q/today`, { headers: { cookie } })).status, 401);

  const again = await login(first.origin, { readToken: "read-token", remember: false });
  const secondCookie = cookieFrom(again);
  now += 501;
  assert.equal((await fetch(`${first.origin}/q/today`, { headers: { cookie: secondCookie } })).status, 401);

  const third = await login(first.origin, { readToken: "read-token", remember: false });
  const thirdCookie = cookieFrom(third);
  const restarted = await startGateway({ apiOrigin: upstream.url, now: () => now });
  t.after(() => restarted.close());
  const afterRestart = await fetch(`${restarted.origin}/web/session`, {
    headers: { cookie: thirdCookie },
  });
  assert.equal(afterRestart.status, 200);
  assert.equal((await afterRestart.json()).authenticated, false);
});

test("secure preview uses __Host cookie, Secure, and no CORS headers", async (t) => {
  const upstream = await startUpstream();
  const gateway = await startGateway({
    apiOrigin: upstream.url,
    publicOrigin: "https://qs.example.test",
    secureCookies: true,
  });
  t.after(async () => {
    await gateway.close();
    await upstream.close();
  });
  const response = await fetch(`${gateway.origin}/web/session`, {
    method: "POST",
    headers: {
      "content-type": "application/json",
      origin: "https://qs.example.test",
    },
    body: JSON.stringify({ readToken: "read-token", remember: true }),
  });
  assert.equal(response.status, 200);
  const setCookie = response.headers.get("set-cookie");
  assert.match(setCookie, /^__Host-qs_session=/);
  assert.match(setCookie, /Secure/);
  assert.match(setCookie, /HttpOnly/);
  assert.equal(response.headers.get("access-control-allow-origin"), null);
});
