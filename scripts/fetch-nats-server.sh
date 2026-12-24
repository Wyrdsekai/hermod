#!/usr/bin/env bash
# The message server that a carrier runs, from its makers, checked against the sum that is written here.
#   ./scripts/fetch-nats-server.sh [amd64|arm64]     -> ~/.cache/hermod/nats-server-linux-<arch>
#   ./scripts/fetch-nats-server.sh windows-amd64     -> ~/.cache/hermod/nats-server-windows-amd64.exe
# 'hermod install --carry' takes it from there.
set -euo pipefail
VERSION=v2.15.4
ARCH="${1:-$(uname -m | sed 's/x86_64/amd64/; s/aarch64/arm64/')}"
SYSTEM=linux
case "$ARCH" in
  amd64) SUM=f18e89a0646174fef4eae3ba9f6e8bec96f277657f089f1c2e6b51d3f37b9d85 ;;
  arm64) SUM=8ce448e40add804c5ed7be3fffe6d0e821d62afe4206c3241dad5c1266434d93 ;;
  windows-amd64) SUM=77775b4a249eaceb3c582c3332cd8861ad0588fbdfaef07107cacb8ab601530e; SYSTEM=windows; ARCH=amd64 ;;
  *) echo "no nats-server for '$ARCH' is known here" >&2; exit 1 ;;
esac
NAME="nats-server-$VERSION-$SYSTEM-$ARCH"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
if [ "$SYSTEM" = windows ]; then
  DEST="${XDG_CACHE_HOME:-$HOME/.cache}/hermod/nats-server-windows-$ARCH.exe"
  curl -fL --retry 3 --silent --show-error -o "$TMP/nats.zip" "https://github.com/nats-io/nats-server/releases/download/$VERSION/$NAME.zip"
  echo "$SUM  $TMP/nats.zip" | sha256sum --check --quiet
  unzip -q -j "$TMP/nats.zip" "$NAME/nats-server.exe" -d "$TMP"
  install -D -m 755 "$TMP/nats-server.exe" "$DEST"
else
  DEST="${XDG_CACHE_HOME:-$HOME/.cache}/hermod/nats-server-linux-$ARCH"
  curl -fL --retry 3 --silent --show-error -o "$TMP/nats.tar.gz" "https://github.com/nats-io/nats-server/releases/download/$VERSION/$NAME.tar.gz"
  echo "$SUM  $TMP/nats.tar.gz" | sha256sum --check --quiet
  tar -xzf "$TMP/nats.tar.gz" -C "$TMP" "$NAME/nats-server"
  install -D -m 755 "$TMP/$NAME/nats-server" "$DEST"
fi
echo "$DEST"
