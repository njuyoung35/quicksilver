# qs-tui (TX-035)

`qs-tui` is an independent Go terminal client for the Quicksilver HTTP gateway.
It is a keyboard-first way to capture a log, read Today/Timeline, look at
Horizon, and resume from explicit planning notes. It consumes the existing M4
HTTP/EDN contract; it does not add routes, storage, or planning logic.

The TUI displays server results. It never decides completion, expected versus
actual effort, or eligibility on its own.

## Build and run

The repository toolchain provides Go 1.27.5 through mise.

```sh
cd native/tui
mise x -- go test ./...
mise x -- go build ./cmd/qs-tui
./qs-tui
```

If your mise/machine needs isolated Go caches:

```sh
export GOPATH=/tmp/qs-go
export GOMODCACHE=/tmp/qs-go-mod
```

Run `go run ./cmd/qs-tui` as an alternative. The program must run in a
terminal; it uses Bubble Tea's alternate screen and restores the terminal on
normal exit and `Ctrl+C`.

### Module versions

`go.mod` pins:

| Module | Version |
| --- | --- |
| `github.com/charmbracelet/bubbles` | v1.0.1 |
| `github.com/charmbracelet/bubbletea` | v1.3.10 |
| `github.com/charmbracelet/lipgloss` | v1.1.0 |
| `github.com/mattn/go-runewidth` | v0.0.19 |

Bubbles v1.0.1 requires Bubble Tea v1.3.10 in its own `go.mod`, so Bubble Tea
v1.3.7 is not compatible with this Bubbles release; v1.3.10 is the minimal
compatible resolution. In Bubbles v1.0.1 the single-line input component is
`bubbles/textinput` (used for Settings); the composer uses `bubbles/textarea`.
`go.sum` is checked in.

## Configuration

Precedence is **flags > environment > config file > defaults**. Tokens are not
accepted as flags.

| Setting | Flag | Environment | Config file | Default |
| --- | --- | --- | --- | --- |
| Server URL | `--url` | `QS_URL` | `:url` | `http://127.0.0.1:18081` |
| Display/query zone | `--tz` | `QS_TZ` | `:tz` | local IANA zone (see below) |
| Config path | `--config` | `QS_CONFIG` | — | `$XDG_CONFIG_HOME/quicksilver/config.edn` or `$HOME/.config/quicksilver/config.edn` |

Other flags: `--version`, `--help`. No flag accepts a token.

The initial zone comes from, in order: `QS_TZ`, config `:tz`, the `TZ`
environment variable, the `/etc/localtime` zoneinfo link, `/etc/timezone`, and
finally `UTC`. The zone is editable at runtime in Settings (`s`). The original
`:log/tz` in each log is preserved for display; the view zone is only the
query/grouping context for `/q/today` and `/q/day/:day`.

`QS_CONFIG` exists for compatibility with the CLI's `config.edn`. The TUI reads
only `:url` and `:tz` from it. Every other key, including `:token`, is ignored.
A missing config file is not an error; a malformed file exits with status `2`.
The TUI never writes this file. `QS_CONFIG` is optional.

No tokens are read from any config file and none are written anywhere.

The URL must be `http` or `https`, include a host, and must not contain
userinfo, a query, or a fragment. Redirects are not followed, so a bearer token
is not forwarded to another location.

## Credentials

Two roles are kept separate:

| Purpose | Role-specific variable | Shared fallback |
| --- | --- | --- |
| GET queries (Today, day, logs, horizon, refs) | `QS_READ_TOKEN` | `QS_TOKEN` |
| `POST /cmd/log` (Capture only) | `QS_APPEND_TOKEN` | `QS_TOKEN` |

Precedence for each role is: in-memory value entered through Settings, then
that role's environment variable, then `QS_TOKEN`, then missing. Empty or
whitespace-only values are treated as absent.

Settings (`s`) has separate masked Read token and Append token fields. Pressing
Enter applies non-empty fields to memory; blank fields keep the current
credential. `Ctrl+X` clears both in-memory overrides so the environment values
apply again. Tokens are printed nowhere: input uses password echo, the header
shows only `mem` / `env` / `none`, Settings shows only the source
(`memory (not persisted)`, `env QS_READ_TOKEN`, `env QS_TOKEN`, or `missing`),
and errors contain the server's reason/role text rather than headers or
tokens. Tokens are never written to disk. Closing the process forgets them.

The header displays the effective source of each role, for example
`read:env append:mem`. A missing token is not pre-rejected locally: the request
is sent without an Authorization header, so auth-disabled development servers
still work and auth-enabled servers return their own `401` reason
(`:missing-token` versus `:invalid-token`). `403` is reported separately as an
insufficient role with required/current roles. Connection failures are a third,
separate state.

There is no offline spool or queue in the TUI. A failed capture stays only in
the current process's memory and is lost when the process exits.

## Keyboard and views

Normal views:

| Key | Action |
| --- | --- |
| `c` | Open Capture |
| `t` | Today / Timeline (`GET /q/today`) |
| `h` | Horizon (`GET /q/horizon`) |
| `r` | Resume (`GET /q/logs`) |
| `s` | Settings (zone and in-memory credentials) |
| `?` | Help |
| `j` / `k` (or Down / Up) | Move selection when not typing |
| `Enter` | Today/Resume: open the source log detail. Horizon: load `/q/refs?id=<UUID>` for the selected anchor |
| `[` / `]` (or Left / Right) | Previous / next day in Today |
| `i` | Toggle `include-retroactive` and reload Today |
| `l` | Cycle Horizon lens: `work` -> `review` -> `all` |
| `Ctrl+R` | Reload the active view |
| `Esc` | Clear status; in overlays, close or cancel |
| `Ctrl+C` | Quit and let Bubble Tea restore the terminal |

Today/Timeline:

- `GET /q/today?tz=<IANA>&include-retroactive=<bool>` and
  `GET /q/day/YYYY-MM-DD?tz=<IANA>&include-retroactive=<bool>`.
- The initial TUI request uses `include-retroactive=true`; `i` toggles it.
- Entries, checkpoints, and retroactive-recorded logs are distinct groups.
  The source list and the selected source body are separate panes; selection
  moves the body. `Enter` opens the complete source log, including props.
- Day focus, zone, counts, load, empty, auth/permission errors, server errors,
  and connection failures are displayed distinctly. An empty day is shown as
  "no logs returned", not as evidence of available time.
- A late response for an older day/lens/zone request is discarded using a
  request sequence number.

Horizon:

- `GET /q/horizon?lens=work|review|all` is read-only. The TUI shows server
  tier/rank/state/rule/flags/metrics and selected node details; it does not
  recompute tiers or flags. `Enter` issues `GET /q/refs?id=<entity UUID>` for
  the selected anchor and shows the resolution, keys, count, and referenced
  logs in a scrollable detail overlay.

Resume:

- Reads `GET /q/logs` (the complete vector) and keeps only logs whose
  `:log/props` map contains a non-nil `:planning/resume` value. Notes are sorted
  newest source first.
- The detail shows the resume text, source log time and ID, and
  `:planning/spent-min` and `:planning/outcome` only when those explicit props
  exist. Other explicit `:planning/*` props (for example a target or evidence)
  are shown verbatim with their keys. The source log body is shown as the
  recorded source. `Enter` opens the full source log detail.
- A log without `:planning/resume` is never turned into a resume candidate even
  if it has an outcome, spent minutes, or resume-like prose. Missing props are
  left missing; the TUI does not infer completion or compare expected and
  actual values.

Capture:

- `c` opens a Bubbles textarea. `Enter` saves; `Ctrl+J` (or Alt+Enter) adds a
  newline; `Esc` cancels. `Ctrl+C` always quits. All other keys, including
  `j`, `k`, `c`, `t`, and `?`, are typed into the textarea. Key handling while
  a text input is focused never reaches the navigation shortcuts.
- On the first `Enter`, the TUI freezes `:log/id` (UUIDv7), `:log/at`
  (millisecond UTC), `:log/tz`, `:log/kind :entry`, and the body, encodes the
  exact EDN bytes, and sends those bytes. Retries reuse the same bytes, UUID,
  timestamp, zone, and body. The server owns `:log/sys-at` and `:log/day`.
- A `201` receipt is `inserted`; a `200` receipt is `skipped`; empty `:entries`
  is accepted for either. The receipt shows the HTTP status, outcome, full log
  ID, and inserted/skipped counts. A `200` on retry is the normal idempotent
  skipped case.
- A failed send keeps the body and the frozen payload. `Enter` retries that
  payload. `Esc` closes the overlay but keeps the unsent payload (the header
  shows `unsent` and `c` reopens it). `Ctrl+N` turns the failed draft into a
  new draft with a fresh UUID/timestamp. `Ctrl+C` quits.
- Pressing `Esc` while a request is in flight cancels it; the outcome is
  unknown, the same frozen payload can be retried, and a late result is
  ignored.
- Terminal control characters and escape sequences are removed from typed or
  pasted capture text; tabs become spaces. Log bodies and props are sanitized
  again before every display path. Terminal bracketed paste is the supported
  paste path (use the terminal's own paste gesture); the Bubbles clipboard
  command produced by its default Ctrl+V binding is not run.

## Layout

The four acceptance sizes are explicit breakpoints:

| Terminal | Mode |
| --- | --- |
| `< 80` cols | compact single column (`60x20` fallback) |
| `80..119` cols | single column (`80x24`) |
| `120..159` cols | left source list 28 cells + body (`120x32`) |
| `>= 160` cols | expanded list/body with extra facts (`160x40`) |

One row each is reserved for tabs/header, context, status, and key hints. In a
single column the source list is stacked above the selected body with a divider.
Bubbles textinput, textarea, and viewport components are used; the source list
itself is a small custom width-aware renderer so selection and the
"no shortcuts while typing" rule stay in one deterministic place. Content is
measured and fitted first, then Lip Gloss styles are applied, so
ANSI escape bytes never affect the layout width. Hangul and other wide
characters count as two cells (`go-runewidth`), with ambiguous-width characters
counted as one cell for deterministic output. Lists keep the selected row in a
scrolling window. All views respond to `WindowSizeMsg` and repaint at the new
size.

## HTTP/EDN details

The client uses `net/http` only, with `Accept: application/edn` and
`Content-Type: application/edn` on the capture POST. The EDN codec supports
`nil`, booleans, integers, floats, strings, keywords, symbols, vectors, lists,
sets, maps, `#uuid`, and `#inst`, plus standard success/error envelopes. Strings,
keywords, sets, maps, UUIDs and instants round-trip; Clojure's
`#inst "...-00:00"` form is normalized to UTC. Real Clojure EDN output uses
commas between map entries; the reader treats commas as whitespace.

Endpoints used:

- `GET /q/today`, `GET /q/day/:day`, `GET /q/logs`, `GET /q/horizon`,
  `GET /q/refs?id=UUID`
- `POST /cmd/log`

The client uses a 20-second per-request context timeout and a 16 MiB response
limit. A 401/403/4xx/5xx response is parsed for the standard error envelope;
malformed EDN, missing `:ok`/`:data`, and unexpected success statuses are
reported as protocol errors.

## Tests

`go test ./...` covers:

- EDN parsing/serialization round-trips, UUID/instant/keyword/props, M4
  success/error envelope fixtures, and syntax errors.
- HTTP client against `httptest`: 201 inserted, 200 skipped with empty
  `:entries`, retry with identical bytes, 401 missing/invalid token, 403 role
  details, connection failure, malformed/protocol responses, URL validation,
  and redirect refusal. Tokens are asserted absent from error strings.
- UUIDv7 version/variant/timestamp and uniqueness; log input encoding.
- Control-character sanitization, terminal sequence removal, bidi controls,
  and display-width wrapping/truncation for Hangul and combining marks.
- Responsive geometry and list-window logic at `60x20`, `80x24`, `120x32`,
  `160x40`.
- Resume projection only from explicit `:planning/resume`, raw values, and no
  inference from outcome-only logs.
- App key handling while Capture or Settings inputs are focused, Ctrl+C quit
  command in every overlay, paste sanitization, Ctrl+J newline, capture retry
  payload identity, 201/200 receipts, pending-draft retention, settings
  validation/memory credentials, Horizon lens/refs, Resume source detail,
  and 401/403/connection states.
- A Bubble Tea program-loop test with an in-memory output writer (no TTY):
  entering the alternate screen and exiting via the Ctrl+C key emit the
  alt-screen-exit and cursor-show sequences.
- Deterministic text golden transcripts for Today at all four terminal sizes
  in `internal/app/testdata/`. Regenerate intentionally after layout changes:

```sh
cd native/tui
UPDATE_GOLDEN=1 go test ./internal/app -run TestTodayGoldenTranscripts
```

The tests do not require a TTY. Golden files are UTF-8 text with a final
newline; assertions also verify every line fits the target width and the view
has exactly the target height.

### Optional live smoke test

The committed suite is hermetic. A live check against a disposable M4 server
can be run by setting `QS_LIVE_URL`, `QS_LIVE_READ_TOKEN`, and
`QS_LIVE_APPEND_TOKEN` and running:

```sh
cd native/tui
QS_LIVE_URL=http://127.0.0.1:18182 \
QS_LIVE_READ_TOKEN="$(cat /path/to/read.token)" \
QS_LIVE_APPEND_TOKEN="$(cat /path/to/append.token)" \
mise x -- go test ./internal/qsapi ./internal/app -run TestLive -v
```

`TestLiveM4Responses` appends unique logs with the append role, verifies the
real 201/200 responses and the returned 401/403 envelopes when auth is enabled,
and reads the logs back through `/q/logs`, `/q/day/:day`, `/q/today` and
`/q/horizon`. If `QS_LIVE_ANCHOR_ID` names an existing anchor, it also checks a
real `/q/refs?id=...` response and real Horizon item decoding.
`TestLiveCaptureThroughApp` drives the real Bubble Tea model headlessly through
the Capture key sequence, checks the receipt by log ID, confirms the same ID
and body through `/q/logs`, and reloads Today from the real server. Both tests
must only be pointed at a disposable database, never production data; they
append records to it.

## Limitations and unverified areas

- A genuine remote SSH session and a real phone/terminal device were not
  available for this change. The program-loop test checks the emitted terminal
  restore sequences on a key-level Ctrl+C, but raw-mode terminal behavior,
  signal-driven shutdown on a real TTY, real SSH, IME composition, and
  right-to-left scripts remain unverified.
- Terminal IME composition is owned by the terminal; Bubble Tea receives the
  composed runes. The TUI forwards them to the focused input without treating
  them as shortcuts, but real IME behavior was not measured.
- `Resume` scans the complete `/q/logs` result because the HTTP contract has no
  props-key filter. Very large histories may be slower than the rest of the
  UI; nothing is filtered or inferred client-side beyond the explicit prop
  check.
- The EDN reader covers the M4 response subset listed above. Unusual free-form
  `:log/props` values using ratios, bigint/decimal suffixes, character
  literals, metadata, or namespaced maps would be reported as invalid EDN;
  TUI-authored logs never produce those forms.
- The TUI does not edit existing logs, create anchors, expose admin operations,
  use a mouse, or persist drafts. It uses only read queries and `/cmd/log`.
- The configured `QS_TOKEN` is a shared fallback by design; use
  `QS_READ_TOKEN` and `QS_APPEND_TOKEN` separately for least privilege.
- `/q/refs` is called only after pressing Enter on a Horizon anchor, not on
  every selection change.
