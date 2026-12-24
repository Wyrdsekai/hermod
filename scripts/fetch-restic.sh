#!/usr/bin/env bash
# The program that makes and locks the copies of 'hermod keep', from its makers, checked against the sum written here.
#   ./scripts/fetch-restic.sh [linux-amd64|linux-arm64|darwin-arm64|windows-amd64]     -> ~/.cache/hermod/restic-<system>-<processor>
# 'hermod install' takes it along from there.
set -euo pipefail
VERSION=0.20.0
WHICH="${1:-$(uname -s | tr '[:upper:]' '[:lower:]')-$(uname -m | sed 's/x86_64/amd64/; s/aarch64/arm64/')}"
case "$WHICH" in
  linux-amd64) SUM=0ccd9fa7885074a24603b051e01bf9bd8b5e45d6a1791e9d9887e9e9372107f7 ;;
  linux-arm64) SUM=1188daded239bccb5952a01d2ad33e77a0d3dc34f9d9fc1e7fdda618d44938ef ;;
  darwin-arm64) SUM=0962c515acd9fb6937a658e9d8505200f72a6a0c6a2d334c0290b8002377dfb7 ;;
  windows-amd64) SUM=bba9061c3dce081701ab353ec8cb73a78be73b71a538aad560f2d1067602b7fe ;;
  *) echo "no restic for '$WHICH' is known here" >&2; exit 1 ;;
esac
DEST="${XDG_CACHE_HOME:-$HOME/.cache}/hermod/restic-$WHICH"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
if [ "$WHICH" = windows-amd64 ]; then # for Windows its makers pack it otherwise
  DEST="$DEST.exe"
  curl -fL --retry 3 --silent --show-error -o "$TMP/restic.zip" "https://github.com/restic/restic/releases/download/v$VERSION/restic_${VERSION}_windows_amd64.zip"
  echo "$SUM  $TMP/restic.zip" | sha256sum --check --quiet
  unzip -q -j "$TMP/restic.zip" "restic_${VERSION}_windows_amd64.exe" -d "$TMP"
  install -D -m 755 "$TMP/restic_${VERSION}_windows_amd64.exe" "$DEST"
  echo "$DEST"
  exit 0
fi
curl -fL --retry 3 --silent --show-error -o "$TMP/restic.bz2" "https://github.com/restic/restic/releases/download/v$VERSION/restic_${VERSION}_${WHICH/-/_}.bz2"
echo "$SUM  $TMP/restic.bz2" | sha256sum --check --quiet
bunzip2 "$TMP/restic.bz2"
install -D -m 755 "$TMP/restic" "$DEST"
echo "$DEST"
