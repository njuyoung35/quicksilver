#!/usr/bin/env bash
set -euo pipefail

QS_DB_PATH="${QS_DB_PATH:-${XDG_DATA_HOME:-$HOME/.local/share}/quicksilver/db}"
QS_HOST="${QS_HOST:-127.0.0.1}"
QS_PORT="${QS_PORT:-18081}"

# Keep relative DB paths stable across the directory change below.
case "$QS_DB_PATH" in
  /*) ;;
  *) QS_DB_PATH="$PWD/$QS_DB_PATH" ;;
esac

export QS_DB_PATH QS_HOST QS_PORT
export LC_ALL=C.UTF-8
mkdir -p "$(dirname "$QS_DB_PATH")"

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$root/projects/server"
# exec replaces this shell so SIGTERM is delivered directly to the JVM.
exec clojure -M:server
