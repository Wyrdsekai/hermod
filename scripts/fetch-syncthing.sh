#!/usr/bin/env bash
# The program that carries folders between a person's devices, from its makers, checked against the sum written here.
#   ./scripts/fetch-syncthing.sh [linux-amd64|linux-arm64]     -> ~/.cache/hermod/syncthing-<system>-<processor>
#   ./scripts/fetch-syncthing.sh windows-amd64                 -> ~/.cache/hermod/syncthing-windows-amd64.exe
# 'hermod folders' takes it along from there.
set -euo pipefail
VERSION=v2.2.0
WHICH="${1:-$(uname -s | tr '[:upper:]' '[:lower:]')-$(uname -m | sed 's/x86_64/amd64/; s/aarch64/arm64/')}"
case "$WHICH" in
  linux-amd64) SUM=7482a95771c7ac7adf1b59dd1c471ca11ab54387c35557a209d09a7b363dcda4 ;;
  linux-arm64) SUM=b318c3e4952685cc339587a5039a704e5f6c74fe39dd734b5623306f83ae4a36 ;;
  windows-amd64) SUM=b1d231de3656f3f0160f0cac88c6652da8e568827971a7b418b2c07de3184315 ;;
  *) echo "no syncthing for '$WHICH' is known here" >&2; exit 1 ;;
esac
DEST="${XDG_CACHE_HOME:-$HOME/.cache}/hermod/syncthing-$WHICH"
NAME="syncthing-$WHICH-$VERSION"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
if [ "$WHICH" = windows-amd64 ]; then
  DEST="$DEST.exe"
  curl -fL --retry 3 --silent --show-error -o "$TMP/syncthing.zip" "https://github.com/syncthing/syncthing/releases/download/$VERSION/$NAME.zip"
  echo "$SUM  $TMP/syncthing.zip" | sha256sum --check --quiet
  unzip -q -j "$TMP/syncthing.zip" "$NAME/syncthing.exe" -d "$TMP"
  install -D -m 755 "$TMP/syncthing.exe" "$DEST"
  echo "$DEST"
  exit 0
fi
curl -fL --retry 3 --silent --show-error -o "$TMP/syncthing.tar.gz" "https://github.com/syncthing/syncthing/releases/download/$VERSION/$NAME.tar.gz"
echo "$SUM  $TMP/syncthing.tar.gz" | sha256sum --check --quiet
tar -xzf "$TMP/syncthing.tar.gz" -C "$TMP" "$NAME/syncthing"
install -D -m 755 "$TMP/$NAME/syncthing" "$DEST"
echo "$DEST"
