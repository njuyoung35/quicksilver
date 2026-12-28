# Quicksilver

Quicksilver is a local-first personal workbench for daily logs, explicit planning
notes, anchor/designation identity, and the TTT/horizon read model. M4 provides
the durable kernel; M5 adds the browser workbench, PWA Pocket Capture, and an
independent Go TUI. Every client consumes the same HTTP/EDN contract and never
reaches into the store or server internals.

## At a glance

- **Core kernel:** immutable `:log/*`, natural `:day/*`, anchors/designations,
  TTT records, an Aux `:evt/*` ledger, and a single Datalevin store. The active
  HTTP surface remains 37 routes with read, append, and admin token roles.
- **Web workbench:** Capture, Today/Timeline, Resume, Calendar, Effort, Horizon,
  session candidates, and versioned planning knowledge. Calendar/Effort/Horizon
  are read-only views over the same Life facts; Atlas and external calendars are
  intentionally outside M5.
- **Pocket Capture:** installable PWA, static-shell service worker, and an
  origin-scoped IndexedDB outbox. The frozen UUIDv7/at/tz/body/props payload is
  replayed on retry; the server's UUID idempotency keeps exactly one record.
- **Go TUI:** an independent Go module at [`native/tui`](native/tui/README.md)
  with Bubble Tea/Lip Gloss/Bubbles, the same HTTP/EDN client, and keyboard
  Today, Horizon, Resume, and Capture views.
- **Local gates:** 200 JVM tests/3321 assertions, 53 CLI tests/876 assertions,
  11 CLJS Node tests/203 assertions, 34 Playwright browser tests, and 11 Go
  package test suites. These are exact at the M5 verification point.

## Quick start

The toolchain is declared in [`mise.toml`](mise.toml). The host needs only
`git` and `mise`.

```sh
mise trust && mise install
mise x -- bb doctor
mise x -- just check
mise x -- just web-test
```

Quality gates run clj-kondo, actionlint, cljfmt, splint, `poly check`,
clj-depend, and the JVM tests. `web-test` runs the CLJS Node suite and the
disposable-backend Playwright suite. See [operations](docs/operations.md) for
token initialization, systemd, backup/restore, PWA install, and SSH/TUI notes.

## Run the pieces

### API server

```sh
mise x -- just dev        # HTTP :18081 plus nREPL :8001 and Portal :8002
# or
mise x -- just server     # production entrypoint, HTTP :18081
```

Create ignored development auth material with `mise x -- just dev-auth-init`.
The full token contract is in [operations](docs/operations.md).

### Web workbench

```sh
mise x -- just web-install
mise x -- just web-build
cd projects/web && mise x -- npm run preview   # static dist + API proxy :4173
```

For a single-origin preview on the public port, start a disposable M4 backend
(18082) and the web gateway (18081):

```sh
QS_PREVIEW_PUBLIC_ORIGIN=https://qs.example.ts.net scripts/preview-web.sh start
scripts/preview-web.sh status
scripts/preview-web.sh stop
```

The gateway serves the web at `/`, sessions at `/web/session`, the browser BFF
at `/q`·`/cmd`·`/sys`, and the unchanged M4 API at `/.api` for CLI/TUI bearer clients.
The browser submits read/append tokens once to the gateway and receives an
HttpOnly/Secure session cookie plus a per-session CSRF token; raw bearer tokens
are never retained by the browser. The admin token is rejected. On HTTPS the
cookie is `__Host-qs_session`; local HTTP E2E uses `qs_session` only as a test
exception. Preview and production must not share an origin, database, or token
set at the same time. The existing `just web-dev` local loop still uses
port 18081 for the API and 4173 for the static preview.

The connection dialog shows the active session type. **이 브라우저에서 로그인 유지**
is checked by default and sets a 90-day Max-Age cookie that survives a full browser
process restart; unchecking it gives a browser-session cookie (`이번만`) that is
intentionally cleared when Chrome itself is fully closed. The remembered case is
covered by a Playwright persistent-profile restart test.

Planning evaluation is experimental and deliberately separated from the daily
loop. Today shows the day's records without a candidate card; the candidate,
window, estimate, and knowledge evaluation live in the explicit `?view=lab`
surface (titlebar **실험**). Candidate labels are scoped as session-local rule
evaluation and never adopted plans, execution, or schedule fit. Calendar and
Effort anchor links follow the current `/q/resolve` and `/q/refs` only, and the
UI labels them as current-handle interpretation rather than historical
ownership. The tablet secondary sidebar is a layout-spec drawer (92vw, max
360px); the desktop sidebar remains 260px.

### Go TUI

```sh
mise x -- just tui-build
QS_URL=http://127.0.0.1:18081 \
QS_READ_TOKEN="<read token>" \
QS_APPEND_TOKEN="<append token>" \
native/tui/qs-tui
```

`t` Today, `h` Horizon, `r` Resume, `c` Capture, `s` Settings, `?` help.
`Ctrl+C` restores the terminal. The TUI has no offline spool; see the
[Go TUI README](native/tui/README.md).

## Workspace layout

- `bases/` — runtime entry points: HTTP gateway, Babashka CLI, web lifecycle
- `components/` — pure domain and UI bricks; public contracts are
  `quicksilver.<brick>.api`
- `projects/` — deployable builds: CLI, server, web, and the development project
- `native/tui/` — independent Go module for the terminal client
- `docs/` — current contracts, architecture, operations, ADRs, and TX history
- `scripts/` — Babashka environment, diagnostics, and backup helpers

## Documentation

- [Architecture](docs/architecture.md) — Polylith bricks, host boundaries, M5
  web/TUI/PWA/exploration decisions, and the legacy asset disposition
- [Contracts](docs/contracts.md) — data, store, HTTP/CLI, and client contracts
- [Operations](docs/operations.md) — startup, auth, backup/restore drills, PWA,
  and TUI operation
- [Milestones](docs/milestones.md) — M0–M5 status and deferred work
- [ADRs](docs/adr/) — accepted decisions, including [ADR-0009](docs/adr/ADR-0009-m5-web-workbench-and-independent-tui.md)
  and [ADR-0013](docs/adr/ADR-0013-calendar-effort-horizon-read-views.md)
- [Transaction history](docs/tx/) — one entry per approved TX
- [Changelog](CHANGELOG.md)

## Verification boundaries

The M5 checks use Chromium emulation at 360, 412, 768, 1024, and 1440 widths,
disposable API/DB fixtures, and local PTY/tmux captures of the compiled TUI.
An actual smartphone over public HTTPS, a real SSH terminal, and third-party
calendar/Atlas integrations remain **unverified** and are intentionally outside
this milestone. Secrets, real personal data, and admin credentials are never
required for the verification suites.
