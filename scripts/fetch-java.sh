#!/usr/bin/env bash
# The Java that Hermod brings along, so that no machine needs one of its own: Eclipse Temurin, from its makers, checked
# against the sums written here, and cut down to the parts that Hermod uses (hermod-node/src/main/dist/java-modules.txt).
#   ./scripts/fetch-java.sh [linux-amd64|linux-arm64|darwin-arm64|darwin-amd64|windows-amd64]
#                                                      -> ~/.cache/hermod/java-<system>-<processor>.tar.gz
# 'hermod install' takes it along from there. It runs on Linux, as the installing does.
#
# Java's own tool for cutting it down, jlink, makes it for any system, from the parts for that system. It takes only
# parts of its own release, and refuses others: so the jlink used here is fetched too, at the same version, and the Java
# on this computer has no say in what comes out. For this computer's own system it needs no parts beside it. What was
# downloaded stays in ~/.cache/hermod/temurin-<version>/ for the next system, and may be deleted.
set -euo pipefail
VERSION=25.0.5.1+2
here="$(uname -s | tr '[:upper:]' '[:lower:]')-$(uname -m | sed 's/x86_64/amd64/; s/aarch64/arm64/')"
WHICH="${1:-$here}"
case "$here" in
  linux-amd64) TOOL=x64_linux; TOOL_SUM=760f91b22c3efc9bd1b64ff950598231be82928cc807e30691a0e7a2995a62c0 ;;
  linux-arm64) TOOL=aarch64_linux; TOOL_SUM=c37879e0d08eeb1baa69fcbb7758cd455b7b1c0ceab1e2a136ccb1713c530984 ;;
  *) echo "this runs on a Linux computer with an x86-64 or ARM64 processor, and this one is $here" >&2; exit 1 ;;
esac
case "$WHICH" in
  linux-amd64) PARTS=x64_linux; SUM=dc3ddb2debedd571473622a77e847dc6627959e7031f0a8ff17ad88b8f4f7f20 ;;
  linux-arm64) PARTS=aarch64_linux; SUM=f82ed3990f3921f04936727c65943f4ee76a9aefca246d49e9fe9990f1187f41 ;;
  darwin-arm64) PARTS=aarch64_mac; SUM=a0ed7960eb9c59bdbebfdb11597760ef76de4a2ac45487fa9cbeabf58ebe4e1a ;;
  darwin-amd64) PARTS=x64_mac; SUM=e6bed093f82af7f89f010e2845a7ebb12659cd795495be342a546eccf157d3b8 ;;
  windows-amd64) PARTS=x64_windows; SUM=27262773630249d4173336a35dd8c10636f18a167a648b1dede6380c07d0f39e ;;
  *) echo "no Java for '$WHICH' is known here" >&2; exit 1 ;;
esac
if [ "$WHICH" = windows-amd64 ] && ! command -v unzip >/dev/null; then echo "for Windows this needs unzip, and there is none here" >&2; exit 1; fi
MODULES="$(sed 's/#.*//; s/[[:space:]]//g; /^$/d' "$(dirname "$0")/../hermod-node/src/main/dist/java-modules.txt" | paste -sd, -)"
CACHE="${XDG_CACHE_HOME:-$HOME/.cache}/hermod"
KEPT="$CACHE/temurin-$VERSION"
DEST="$CACHE/java-$WHICH.tar.gz"
FROM="https://github.com/adoptium/temurin25-binaries/releases/download/jdk-${VERSION/+/%2B}"
FILE_VERSION="${VERSION/+/_}"
mkdir -p "$KEPT"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

# One file from its makers, unless it is here and is the right one: brought <name> <sum>
brought() {
  if [ -f "$KEPT/$1" ] && echo "$2  $KEPT/$1" | sha256sum --check --status; then return; fi
  curl -fL --retry 3 --silent --show-error -o "$TMP/$1" "$FROM/$1"
  echo "$2  $TMP/$1" | sha256sum --check --quiet
  mv "$TMP/$1" "$KEPT/$1"
}

tool="OpenJDK25U-jdk_${TOOL}_hotspot_$FILE_VERSION.tar.gz"
brought "$tool" "$TOOL_SUM"
mkdir "$TMP/jdk"
tar -xzf "$KEPT/$tool" -C "$TMP/jdk" --strip-components 1
own=(--generate-cds-archive) # its start-up file can be made only where it runs; on another system the install makes it
if [ "$WHICH" != "$here" ]; then
  parts="OpenJDK25U-jmods_${PARTS}_hotspot_$FILE_VERSION"
  mkdir "$TMP/parts"
  if [ "$WHICH" = windows-amd64 ]; then # for Windows its makers pack it otherwise
    brought "$parts.zip" "$SUM"
    unzip -q -j "$KEPT/$parts.zip" '*.jmod' -d "$TMP/parts"
  else
    brought "$parts.tar.gz" "$SUM"
    tar -xzf "$KEPT/$parts.tar.gz" -C "$TMP/parts" --strip-components 1
  fi
  own=(--module-path "$TMP/parts")
fi
"$TMP/jdk/bin/jlink" "${own[@]}" --add-modules "$MODULES" --strip-java-debug-attributes --no-header-files --no-man-pages \
  --compress zip-6 --output "$TMP/runtime" >"$TMP/said" || { cat "$TMP/said" >&2; exit 1; }
rm -f "$TMP/runtime/lib/server/classes_nocoops.jsa" # the same once more, for a program with 32 GB of memory or more
tar -czf "$TMP/java.tar.gz" --owner=0 --group=0 -C "$TMP" runtime
mv "$TMP/java.tar.gz" "$DEST"
echo "$DEST"
