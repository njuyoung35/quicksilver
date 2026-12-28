default:
    @just --list

# Check the project toolchain.
doctor:
    mise x -- bb doctor

repl:
    LC_ALL=C.UTF-8 mise x -- clj -A:dev

# Start an nREPL server for the development workbench.
nrepl:
    LC_ALL=C.UTF-8 mise x -- clojure -M:dev:nrepl -m nrepl.cmdline --bind "${QS_NREPL_HOST:-127.0.0.1}" --port "${QS_NREPL_PORT:-8001}"

# Run HTTP, nREPL, and headless Portal in one JVM for headless development.
dev:
    QS_HOST="${QS_HOST:-0.0.0.0}" \
    QS_PORT="${QS_PORT:-18081}" \
    QS_NREPL_HOST="${QS_NREPL_HOST:-0.0.0.0}" \
    QS_NREPL_PORT="${QS_NREPL_PORT:-8001}" \
    QS_PORTAL_HOST="${QS_PORTAL_HOST:-0.0.0.0}" \
    QS_PORTAL_PORT="${QS_PORTAL_PORT:-8002}" \
    LC_ALL=C.UTF-8 mise x -- clojure -X:dev:nrepl dev/start-dev-stack!

# Run the local HTTP server via the production entrypoint.
server:
    mise x -- bash scripts/qs-server.sh

# Generate a hashed token entry and a one-time client token.
[positional-arguments]
token-new id role:
    @mise x -- bb token-new "$@"

# Create ignored .local/auth tokens and dev.env; use -- --dir <path> if needed.
[positional-arguments]
dev-auth-init *args:
    @mise x -- bb dev-auth-init "$@"

# Verify a backup by restoring it to a disposable DB and comparing snapshots.
[positional-arguments]
backup-drill snapshot *options:
    @mise x -- bb backup-drill "$@"

# Restore a backup to an empty or new directory; never replace a nonempty DB.
[positional-arguments]
restore snapshot target *options:
    @mise x -- bb restore "$@"

# Archive Aux events from the local DB; stop the server first.
[positional-arguments]
evt-archive out *options:
    @mise x -- bb evt-archive "$@"

# Verify an Aux event archive and its checksum without opening the DB.
[positional-arguments]
evt-verify archive *options:
    @mise x -- bb evt-verify "$@"

# Import an Aux event archive into the local DB idempotently.
[positional-arguments]
evt-import archive *options:
    @mise x -- bb evt-import "$@"

# Preview or apply Aux event GC on the local DB; stop the server first.
[positional-arguments]
evt-gc *options:
    @mise x -- bb evt-gc "$@"

# Run the Babashka CLI from projects/cli via scripts/qs.
qs *args:
    ./scripts/qs {{args}}

# Install the qs CLI as a symlink in ${XDG_BIN_HOME:-~/.local/bin}.
install-cli:
    @target="${XDG_BIN_HOME:-$HOME/.local/bin}/qs"; \
    if [ -e "$target" ] && [ ! -L "$target" ]; then \
        echo "Refusing to overwrite existing non-symlink: $target" >&2; \
        exit 1; \
    fi; \
    mkdir -p "$(dirname "$target")"; \
    ln -sfn "{{justfile_directory()}}/scripts/qs" "$target"; \
    echo "Installed qs -> $target"; \
    echo "Ensure $(dirname "$target") is on your PATH."

# Run the same quality gates and tests as CI.
check:
    mise x -- bb check

# Format Clojure source and test files in place.
fmt:
    mise x -- bb fmt

# Run Polylith unit tests alone.
test:
    mise x -- bb test

# Install web dependencies from the committed npm lockfile.
web-install:
    cd projects/web && mise x -- npm ci

# Run the web client preview with the local API reverse proxy (default port 4173).
web-dev:
    cd projects/web && mise x -- npm run dev

# Build the release static web bundle into projects/web/dist.
web-build:
    cd projects/web && mise x -- npm run build

# Run focused ClojureScript (Node) tests for the web client.
web-test-cljs:
    cd projects/web && mise x -- npm run test:cljs

# Run the web session-gateway unit tests.
web-test-gateway:
    cd projects/web && mise x -- npm run test:gateway

# Run Playwright browser tests against a disposable authenticated backend.
web-test-browser:
    cd projects/web && mise x -- npm run test:browser

# Run the web CLJS and real-browser test suites.
web-test: web-test-cljs web-test-gateway web-test-browser

# Run the Go TUI unit tests.
tui-test:
    cd native/tui && mise x -- go test ./...

# Run the Go TUI tests with the race detector.
tui-test-race:
    cd native/tui && mise x -- go test -race ./...

# Check Go formatting, vet, and tests for the TUI.
tui-check:
    cd native/tui && files="$(mise x -- gofmt -l .)" && test -z "$files" && mise x -- go vet ./... && mise x -- go test ./...

# Build the independent Go TUI executable.
tui-build:
    cd native/tui && mise x -- go build -o qs-tui ./cmd/qs-tui

# Run the Go TUI in a terminal.
tui:
    cd native/tui && mise x -- go run ./cmd/qs-tui

# Run clj-kondo without the other checks.
lint:
    mise x -- bb kondo

# Show the Polylith workspace structure.
poly-info:
    mise x -- clojure -M:poly info

# Check Polylith boundaries.
poly-check:
    mise x -- clojure -M:poly check

# Show the working tree and recent commits.
status:
    mise x -- git status -sb
    mise x -- git log -5 --oneline

# 사람 작업 커밋 메시지용 변경 출력 (staged 우선, 없으면 working tree diff)
diff *args:
    @git status --short
    @echo "---"
    @if ! git diff --cached --quiet; then \
        git diff --cached {{args}}; \
    else \
        git diff {{args}}; \
    fi

qs_url := "http://" + env("QS_HOST", "127.0.0.1") + ":" + env("QS_PORT", "18081")
qs_fmt := env("QS_FMT", "edn")

# 실행 중인 로컬 서버 테스트 (body 없으면 GET, 있으면 POST / 기본: EDN)
[positional-arguments]
curl path="/sys/health" body="":
    @path="$1"; body="${2:-}"; \
    if [ -n "$body" ]; then \
        curl -sS -w "\n[HTTP %{http_code}]\n" \
            -X POST \
            -H "Accept: application/{{qs_fmt}}" \
            -H "Content-Type: application/{{qs_fmt}}" \
            --data-raw "$body" \
            "{{qs_url}}$path"; \
    else \
        curl -sS -w "\n[HTTP %{http_code}]\n" \
            -H "Accept: application/{{qs_fmt}}" \
            "{{qs_url}}$path"; \
    fi