#!/usr/bin/env bash
# Bootstrap project-local tools for this ephemeral container.
# Installs `just` into .tools/ (workspace-local, survives only while the container does).
# Every tool installed here must also be recorded in docs/dev/installs.md.
set -euo pipefail

ROOT=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
JUST_VERSION=${JUST_VERSION:-1.59.0}
TOOLS="$ROOT/.tools"
BIN="$TOOLS/just"

if [ -x "$BIN" ]; then
  echo "just already installed: $($BIN --version) ($BIN)"
  exit 0
fi

mkdir -p "$TOOLS"
case "$(uname -m)" in
  x86_64) TARGET=x86_64-unknown-linux-musl ;;
  aarch64) TARGET=aarch64-unknown-linux-musl ;;
  *) echo "unsupported architecture: $(uname -m)" >&2; exit 1 ;;
esac

URL="https://github.com/casey/just/releases/download/${JUST_VERSION}/just-${JUST_VERSION}-${TARGET}.tar.gz"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT

echo "downloading $URL"
curl -fsSL "$URL" -o "$TMP/just.tar.gz"
tar -xzf "$TMP/just.tar.gz" -C "$TMP"
install -m 0755 "$TMP/just" "$BIN"
echo "installed $($BIN --version) to $BIN"
echo "add to PATH: export PATH=\"$TOOLS:\$PATH\""
