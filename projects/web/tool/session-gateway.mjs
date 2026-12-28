import crypto from "node:crypto";
import http from "node:http";
import https from "node:https";
import { parseEDNString } from "edn-data";

const DEFAULT_IDLE_MS = 30 * 24 * 60 * 60 * 1000;
const DEFAULT_ABSOLUTE_MS = 90 * 24 * 60 * 60 * 1000;
const MAX_BODY_BYTES = 64 * 1024;

const isApiPath = (pathname) =>
  pathname === "/sys" || pathname.startsWith("/sys/") ||
  pathname === "/q" || pathname.startsWith("/q/") ||
  pathname === "/cmd" || pathname.startsWith("/cmd/");

function parseEdnEnvelope(text) {
  return parseEDNString(text, { mapAs: "object", keywordAs: "string" });
}

function sendJson(res, status, value, extraHeaders = {}) {
  const body = JSON.stringify(value);
  res.writeHead(status, {
    "content-type": "application/json; charset=utf-8",
    "content-length": Buffer.byteLength(body),
    "cache-control": "no-store",
    "x-content-type-options": "nosniff",
    ...extraHeaders,
  });
  res.end(body);
}

function sendEdnError(res, status, code, message) {
  const escaped = String(message).replaceAll("\\", "\\\\").replaceAll('"', '\\"');
  const body = `{:ok false :error {:code :${code} :message "${escaped}"}}`;
  res.writeHead(status, {
    "content-type": "application/edn; charset=utf-8",
    "content-length": Buffer.byteLength(body),
    "cache-control": "no-store",
    "x-content-type-options": "nosniff",
  });
  res.end(body);
}

function parseCookies(header) {
  const cookies = {};
  for (const part of String(header || "").split(";")) {
    const index = part.indexOf("=");
    if (index > 0) {
      cookies[part.slice(0, index).trim()] = part.slice(index + 1).trim();
    }
  }
  return cookies;
}

function constantTimeEqual(left, right) {
  if (typeof left !== "string" || typeof right !== "string") return false;
  const leftBuffer = Buffer.from(left);
  const rightBuffer = Buffer.from(right);
  return leftBuffer.length === rightBuffer.length &&
    crypto.timingSafeEqual(leftBuffer, rightBuffer);
}

function readJsonBody(req) {
  return new Promise((resolve, reject) => {
    let size = 0;
    const chunks = [];
    req.on("data", (chunk) => {
      size += chunk.length;
      if (size > MAX_BODY_BYTES) {
        reject(Object.assign(new Error("Request body is too large."), { status: 413 }));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on("end", () => {
      try {
        const text = Buffer.concat(chunks).toString("utf8");
        resolve(text.trim() ? JSON.parse(text) : {});
      } catch (_) {
        reject(Object.assign(new Error("Invalid JSON body."), { status: 400 }));
      }
    });
    req.on("error", reject);
  });
}

function tokenField(value) {
  return typeof value === "string" && value.trim() ? value.trim() : null;
}

/**
 * Same-origin web adapter. M4 bearer tokens live only in this process's Map.
 * The browser receives an opaque HttpOnly cookie plus a per-session CSRF token.
 * The gateway restart intentionally invalidates every browser session.
 */
export function createSessionGateway({
  apiOrigin,
  publicOrigin = null,
  publicOriginExplicit = false,
  secureCookies = false,
  idleMs = DEFAULT_IDLE_MS,
  absoluteMs = DEFAULT_ABSOLUTE_MS,
  fetchImpl = fetch,
  now = () => Date.now(),
  randomBytes = (size) => crypto.randomBytes(size),
} = {}) {
  if (!apiOrigin) throw new Error("apiOrigin is required");
  const origin = new URL(apiOrigin);
  if (!["http:", "https:"].includes(origin.protocol)) throw new Error("apiOrigin must be http(s)");
  const cookieName = secureCookies ? "__Host-qs_session" : "qs_session";
  const sessions = new Map();

  const prune = () => {
    const current = now();
    for (const [id, session] of sessions) {
      if (current - session.lastSeen > idleMs || current - session.createdAt > absoluteMs) {
        sessions.delete(id);
      }
    }
  };

  const touch = (session) => {
    const current = now();
    if (current - session.lastSeen > idleMs || current - session.createdAt > absoluteMs) {
      sessions.delete(session.id);
      return null;
    }
    session.lastSeen = current;
    return session;
  };

  const currentSession = (req) => {
    const cookies = parseCookies(req.headers.cookie);
    const id = cookies[cookieName];
    if (!id) return null;
    const session = sessions.get(id);
    if (!session) return null;
    return touch(session);
  };

  const expectedOrigin = (req) => {
    if (publicOrigin) return publicOrigin;
    const forwardedProto = String(req.headers["x-forwarded-proto"] || "").split(",")[0].trim();
    const proto = forwardedProto || (req.socket.encrypted ? "https" : "http");
    const host = req.headers.host || new URL(apiOrigin).host;
    return `${proto}://${host}`;
  };

  const originAllowed = (req) => {
    const requestOrigin = req.headers.origin;
    return typeof requestOrigin === "string" && requestOrigin === expectedOrigin(req);
  };

  const csrfAllowed = (req, session) =>
    constantTimeEqual(req.headers["x-qs-csrf"], session.csrf);

  const upstreamEdn = async (path, token = null, method = "GET", body = null) => {
    const response = await fetchImpl(new URL(path, origin), {
      method,
      headers: {
        accept: "application/edn",
        ...(token ? { authorization: `Bearer ${token}` } : {}),
        ...(body ? { "content-type": "application/edn" } : {}),
      },
      body: body || undefined,
      signal: AbortSignal.timeout(7000),
    });
    const text = await response.text();
    let parsed = null;
    try {
      parsed = parseEdnEnvelope(text);
    } catch (_) {
      parsed = null;
    }
    return { status: response.status, ok: response.ok, parsed };
  };

  const validateRole = (field, role) => {
    if (role === "admin") {
      throw Object.assign(new Error("관리자 토큰은 웹에서 사용할 수 없습니다."), { status: 403 });
    }
    if (field === "read" && role !== "read") {
      throw Object.assign(new Error("읽기 토큰이 읽기 역할이 아닙니다."), { status: 403 });
    }
    if (field === "append" && role !== "append") {
      throw Object.assign(new Error("추가 토큰이 저장 역할이 아닙니다."), { status: 403 });
    }
  };

  const validateToken = async (field, token, authMode) => {
    if (!token) return { configured: false, role: null };
    const whoami = await upstreamEdn("/sys/whoami", token);
    if (whoami.status === 401 || whoami.status === 403) {
      throw Object.assign(new Error(`${field === "read" ? "읽기" : "추가"} 토큰이 거부되었습니다.`), {
        status: whoami.status,
      });
    }
    if (!whoami.ok || !whoami.parsed?.data) {
      throw Object.assign(new Error("토큰 역할을 확인하지 못했습니다."), { status: 502 });
    }
    const role = whoami.parsed.data["token/role"];
    validateRole(field, role);
    return { configured: true, role, token, authMode };
  };

  const createSession = ({ read, append, authMode, remember }) => {
    const current = now();
    const session = {
      id: crypto.randomBytes(32).toString("base64url"),
      csrf: crypto.randomBytes(32).toString("base64url"),
      readToken: read.token || null,
      appendToken: append.token || null,
      readRole: read.role || null,
      appendRole: append.role || null,
      readConfigured: Boolean(read.configured),
      appendConfigured: Boolean(append.configured),
      authMode,
      remember: Boolean(remember),
      createdAt: current,
      lastSeen: current,
    };
    sessions.set(session.id, session);
    return session;
  };

  const cookieHeader = (session, { clear = false } = {}) => {
    const parts = [
      `${cookieName}=${clear ? "" : session.id}`,
      "Path=/",
      "HttpOnly",
      "SameSite=Lax",
    ];
    if (secureCookies) parts.push("Secure");
    if (clear) {
      parts.push("Max-Age=0");
    } else if (session.remember) {
      parts.push(`Max-Age=${Math.floor(absoluteMs / 1000)}`);
    }
    return parts.join("; ");
  };

  const sessionView = (session) => {
    if (!session) {
      return {
        ok: true,
        authenticated: false,
        readConfigured: false,
        appendConfigured: false,
        readRole: null,
        appendRole: null,
        authMode: null,
        remember: null,
        csrfToken: null,
      };
    }
    return {
      ok: true,
      authenticated: true,
      readConfigured: session.readConfigured,
      appendConfigured: session.appendConfigured,
      readRole: session.readRole,
      appendRole: session.appendRole,
      authMode: session.authMode,
      remember: Boolean(session.remember),
      csrfToken: session.csrf,
    };
  };

  const handleSession = async (req, res, pathname) => {
    if (pathname !== "/web/session") return false;
    if (req.method === "GET") {
      const session = currentSession(req);
      sendJson(res, 200, sessionView(session));
      return true;
    }
    if (req.method === "POST") {
      if (!originAllowed(req)) {
        sendJson(res, 403, { ok: false, error: "요청 출처를 확인하지 못했습니다." });
        return true;
      }
      let body;
      try {
        body = await readJsonBody(req);
      } catch (error) {
        sendJson(res, error.status || 400, { ok: false, error: "로그인 요청을 읽지 못했습니다." });
        return true;
      }
      const readToken = tokenField(body.readToken);
      const appendToken = tokenField(body.appendToken);
      const remember = body.remember === true;
      try {
        const health = await upstreamEdn("/sys/health");
        if (!health.ok || !health.parsed?.data) {
          sendJson(res, 502, { ok: false, error: "서버 인증 모드를 확인하지 못했습니다." });
          return true;
        }
        const authMode = health.parsed.data["auth/mode"];
        let read;
        let append;
        if (authMode === "disabled") {
          read = { configured: true, role: "read", token: null };
          append = { configured: true, role: "append", token: null };
        } else if (authMode === "enabled") {
          if (!readToken && !appendToken) {
            sendJson(res, 400, { ok: false, error: "읽기 토큰 또는 추가 토큰을 입력해 주세요." });
            return true;
          }
          // Validate both fields before creating a session so a bad token never
          // leaves a half-configured cookie behind.
          read = await validateToken("read", readToken, authMode);
          append = await validateToken("append", appendToken, authMode);
          if (!read.configured && !append.configured) {
            sendJson(res, 400, { ok: false, error: "토큰을 입력해 주세요." });
            return true;
          }
        } else {
          sendJson(res, 502, { ok: false, error: "서버 인증 모드를 확인하지 못했습니다." });
          return true;
        }
        const previous = currentSession(req);
        if (previous) sessions.delete(previous.id);
        const session = createSession({ read, append, authMode, remember });
        sendJson(res, 200, sessionView(session), {
          "set-cookie": cookieHeader(session),
        });
      } catch (error) {
        sendJson(res, error.status || 503, {
          ok: false,
          error: error.status ? error.message : "서버에 연결할 수 없습니다.",
        });
      }
      return true;
    }
    if (req.method === "DELETE") {
      if (!originAllowed(req)) {
        sendJson(res, 403, { ok: false, error: "요청 출처를 확인하지 못했습니다." });
        return true;
      }
      const session = currentSession(req);
      if (!session || !csrfAllowed(req, session)) {
        sendJson(res, session ? 403 : 200, { ok: !session, error: session ? "요청을 확인하지 못했습니다." : undefined });
        return true;
      }
      sessions.delete(session.id);
      sendJson(res, 200, { ok: true, authenticated: false }, {
        "set-cookie": cookieHeader(session, { clear: true }),
      });
      return true;
    }
    res.writeHead(405, { allow: "GET, POST, DELETE", "cache-control": "no-store" });
    res.end();
    return true;
  };

  const proxy = (req, res, upstreamPath, { session = null, bearer = null } = {}) => {
    const target = new URL(apiOrigin);
    const transport = target.protocol === "https:" ? https : http;
    const authorization = bearer || (session
      ? (upstreamPath === "/cmd" || upstreamPath.startsWith("/cmd/")
        ? session.appendToken
        : upstreamPath === "/sys/health"
          ? null
          : session.readToken)
      : null);
    const headers = { ...req.headers, host: target.host, "cache-control": "no-store" };
    delete headers.cookie;
    delete headers["x-qs-csrf"];
    delete headers.origin;
    delete headers.referer;
    if (bearer) {
      // The native M4 entrypoint keeps its bearer-token contract. Never mix a
      // browser session into this path, and never log the authorization value.
      if (!headers.authorization) delete headers.authorization;
    } else {
      delete headers.authorization;
      if (authorization) headers.authorization = `Bearer ${authorization}`;
    }
    const upstream = transport.request(
      {
        protocol: target.protocol,
        hostname: target.hostname,
        port: target.port || (target.protocol === "https:" ? 443 : 80),
        method: req.method,
        path: upstreamPath,
        headers,
      },
      (upstreamRes) => {
        res.writeHead(upstreamRes.statusCode || 502, {
          ...upstreamRes.headers,
          "cache-control": "no-store",
        });
        upstreamRes.pipe(res);
      },
    );
    upstream.on("error", () => {
      if (!res.headersSent) {
        res.writeHead(502, {
          "content-type": "text/plain; charset=utf-8",
          "cache-control": "no-store",
        });
      }
      res.end("API proxy error\n");
    });
    req.pipe(upstream);
  };

  const handleNativeApi = (req, res, url) => {
    const prefix = "/.api";
    if (url.pathname !== prefix && !url.pathname.startsWith(prefix + "/")) return false;
    const upstreamPath = url.pathname === prefix ? "/" : url.pathname.slice(prefix.length);
    // This entrypoint is the unmodified M4 HTTP API for CLI/TUI clients: it
    // forwards the caller's bearer token and never accepts or uses a browser
    // session cookie or the web CSRF token.
    proxy(req, res, upstreamPath + url.search, { bearer: req.headers.authorization || null });
    return true;
  };

  const handleApi = (req, res, url) => {
    const pathname = url.pathname;
    if (!isApiPath(pathname)) return false;
    if (pathname === "/sys/health" && ["GET", "HEAD"].includes(req.method)) {
      proxy(req, res, pathname + url.search, { session: { readToken: null, appendToken: null } });
      return true;
    }
    const session = currentSession(req);
    if (!session) {
      sendEdnError(res, 401, "unauthorized", "세션이 없거나 만료되었습니다. 다시 로그인해 주세요.");
      return true;
    }
    if (!["GET", "HEAD"].includes(req.method)) {
      if (!originAllowed(req)) {
        sendEdnError(res, 403, "bad-origin", "요청 출처를 확인하지 못했습니다.");
        return true;
      }
      if (!csrfAllowed(req, session)) {
        sendEdnError(res, 403, "bad-csrf", "요청을 확인하지 못했습니다.");
        return true;
      }
    }
    const appendPath = pathname === "/cmd" || pathname.startsWith("/cmd/");
    const roleConfigured = appendPath ? session.appendConfigured : session.readConfigured;
    if (!roleConfigured) {
      sendEdnError(res, 403, "forbidden",
        appendPath ? "추가 토큰에 저장 권한이 없습니다." : "읽기 토큰에 조회 권한이 없습니다.");
      return true;
    }
    proxy(req, res, pathname + url.search, { session });
    return true;
  };

  return {
    cookieName,
    sessions,
    async handle(req, res, url) {
      prune();
      if (handleNativeApi(req, res, url)) return true;
      if (url.pathname === "/web/session") {
        return handleSession(req, res, url.pathname);
      }
      if (url.pathname.startsWith("/web/")) {
        sendJson(res, 404, { ok: false, error: "Not found" });
        return true;
      }
      return handleApi(req, res, url);
    },
    async close() {
      sessions.clear();
    },
  };
}

export { isApiPath, parseEdnEnvelope };
