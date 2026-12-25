#!/usr/bin/env bash
# Hermod as one native program, which needs no Java, for Linux on an x86-64 processor (Intel or AMD): the one that was
# published with the release that this repository is at. ./scripts/build-native.sh builds it here instead.
#   ./scripts/fetch-native.sh        -> ~/.cache/hermod/hermod-<version>-linux-amd64.tar.gz
# 'hermod install <machine> --native' takes it along from there.
#
# It is checked against the sum that is published beside it. That shows that it arrived whole and as it lies there. It
# does not show who put it there: the sum comes from the same place, so for that you rely on GitHub and on who may
# publish in Hermod's repository. Whoever does not want to, builds it.
set -euo pipefail
cd "$(dirname "$0")/.."
of=$(sed -n 's/.*String VERSION = "\([^"]*\)".*/\1/p' hermod-node/src/main/java/org/wyrdsekai/hermod/node/Kind.java)
[ -n "$of" ]
name=hermod-$of-linux-amd64.tar.gz
from="${HERMOD_RELEASES:-https://github.com/Wyrdsekai/hermod/releases/download}/v$of" # another place only for a trial of this
CACHE="${XDG_CACHE_HOME:-$HOME/.cache}/hermod"
mkdir -p "$CACHE"
T="$(mktemp -d "$CACHE/fetching-native.XXXXXX")"
trap 'rm -rf "$T"' EXIT
for f in "$name" "$name.sha256"; do
  curl -fL --retry 3 --silent --show-error -o "$T/$f" "$from/$f" || { echo "there is no $f at $from. A version that is not released yet has none: ./scripts/build-native.sh builds it here" >&2; exit 1; }
done
sum=$(sed -n '1s/^\([0-9a-f]\{64\}\) .*/\1/p' "$T/$name.sha256")
[ -n "$sum" ] && echo "$sum  $T/$name" | sha256sum --check --status || { echo "what came is not what was published: the sum of $name is another. Nothing was kept" >&2; exit 1; }
mv "$T/$name" "$CACHE/$name"
echo "$CACHE/$name"
