#!/usr/bin/env bash
# Start/stop a disposable, auth-enabled preview on the single public web port.
# The M4 native API is exposed at /.api with bearer tokens; the browser uses
# the same origin at / with the HttpOnly session adapter. The existing DB and
# tokens are never opened by this script.
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
action="${1:-status}"
preview_dir="${QS_PREVIEW_DIR:-$root/.local/preview}"
public_port="${QS_PREVIEW_PORT:-18081}"
backend_port="${QS_PREVIEW_BACKEND_PORT:-18082}"
public_origin="${QS_PREVIEW_PUBLIC_ORIGIN:-}"
db_path="${QS_PREVIEW_DB_PATH:-$preview_dir/db}"
tokens_file="$preview_dir/auth-tokens.edn"
client_file="$preview_dir/client-tokens.json"
pid_dir="$preview_dir/pids"
log_dir="$preview_dir/logs"

port_open() {
  curl -fsS --max-time 1 "http://127.0.0.1:$1/sys/health" >/dev/null 2>&1
}

require_free() {
  if curl -fsS --max-time 1 "http://127.0.0.1:$1/" >/dev/null 2>&1 || curl -fsS --max-time 1 "http://127.0.0.1:$1/sys/health" >/dev/null 2>&1; then
    echo "Port $1 is already serving. Refusing to replace it; stop it explicitly first." >&2
    exit 1
  fi
}

start() {
  if [ -z "$public_origin" ]; then
    echo "QS_PREVIEW_PUBLIC_ORIGIN is required (for example https://qs.example.ts.net)." >&2
    exit 1
  fi
  mkdir -p "$preview_dir" "$pid_dir" "$log_dir"
  chmod 700 "$preview_dir"
  require_free "$public_port"
  require_free "$backend_port"
  if [ ! -f "$tokens_file" ]; then
    read_token="qs_preview_read_$(node -e 'process.stdout.write(crypto.randomUUID())')_$(node -e 'process.stdout.write(crypto.randomUUID())')"
    append_token="qs_preview_append_$(node -e 'process.stdout.write(crypto.randomUUID())')_$(node -e 'process.stdout.write(crypto.randomUUID())')"
    admin_token="qs_preview_admin_$(node -e 'process.stdout.write(crypto.randomUUID())')_$(node -e 'process.stdout.write(crypto.randomUUID())')"
    cat > "$tokens_file" <<TOKENS
[{:token/id "preview-read" :token/role :read :token/secret "$read_token"}
 {:token/id "preview-append" :token/role :append :token/secret "$append_token"}
 {:token/id "preview-admin" :token/role :admin :token/secret "$admin_token"}]
TOKENS
    chmod 600 "$tokens_file"
    printf '{"read":"%s","append":"%s","admin":"%s"}\n' "$read_token" "$append_token" "$admin_token" > "$client_file"
    chmod 600 "$client_file"
  fi
  echo "Starting disposable preview backend on 127.0.0.1:$backend_port"
  (cd "$root" && QS_HOST=127.0.0.1 QS_PORT="$backend_port" QS_DB_PATH="$db_path" QS_AUTH_TOKENS_FILE="$tokens_file" mise x -- bash scripts/qs-server.sh) > "$log_dir/backend.log" 2>&1 &
  backend_pid=$!
  echo "$backend_pid" > "$pid_dir/backend.pid"
  for _ in $(seq 1 120); do
    if curl -fsS --max-time 1 "http://127.0.0.1:$backend_port/sys/health" >/dev/null 2>&1; then break; fi
    sleep 1
  done
  curl -fsS --max-time 3 "http://127.0.0.1:$backend_port/sys/health" >/dev/null || { echo "Preview backend did not start; see $log_dir/backend.log" >&2; exit 1; }
  echo "Starting preview gateway on 0.0.0.0:$public_port"
  (cd "$root" && QS_API_ORIGIN="http://127.0.0.1:$backend_port" QS_WEB_HOST=0.0.0.0 QS_WEB_PORT="$public_port" QS_PUBLIC_ORIGIN="$public_origin" node projects/web/tool/serve.mjs) > "$log_dir/gateway.log" 2>&1 &
  gateway_pid=$!
  echo "$gateway_pid" > "$pid_dir/gateway.pid"
  for _ in $(seq 1 60); do
    if curl -fsS --max-time 1 "http://127.0.0.1:$public_port/" >/dev/null 2>&1; then break; fi
    sleep 1
  done
  curl -fsS --max-time 3 "http://127.0.0.1:$public_port/" >/dev/null || { echo "Preview gateway did not start; see $log_dir/gateway.log" >&2; exit 1; }
  echo "Preview URL: $public_origin/"
  echo "Native M4 API: $public_origin/.api (bearer tokens, e.g. QS_URL=$public_origin/.api)"
  echo "Session: HttpOnly __Host-qs_session cookie, CSRF per session"
  echo "Build: $(cat "$root/projects/web/dist/version.json" 2>/dev/null || echo 'missing version.json')"
  echo "Preview credentials (disposable, stored only in $client_file):"
  node -e 'const t=require(process.argv[1]); console.log("  read:   "+t.read); console.log("  append: "+t.append)' "$client_file"
}

stop() {
  for name in gateway backend; do
    file="$pid_dir/$name.pid"
    if [ -f "$file" ]; then
      pid="$(cat "$file")"
      if kill -0 "$pid" 2>/dev/null; then
        kill "$pid" 2>/dev/null || true
        for _ in $(seq 1 20); do kill -0 "$pid" 2>/dev/null || break; sleep 0.2; done
      fi
      rm -f "$file"
    fi
  done
  echo "Stopped preview processes (if any). The old/operating DB was not touched."
}

case "$action" in
  start) start ;;
  stop) stop ;;
  status)
    echo "Preview directory: $preview_dir"
    for name in gateway backend; do
      file="$pid_dir/$name.pid"
      if [ -f "$file" ] && kill -0 "$(cat "$file")" 2>/dev/null; then echo "$name: running (pid $(cat "$file"))"; else echo "$name: stopped"; fi
    done
    ;;
  *) echo "usage: $0 {start|stop|status}" >&2; exit 2 ;;
esac
