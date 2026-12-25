#!/usr/bin/env bash
# Hermod as one native program, which needs no Java, for Linux on an x86-64 processor (Intel or AMD).
#   ./scripts/build-native.sh        -> ~/.cache/hermod/hermod-<version>-linux-amd64.tar.gz
# 'hermod install <machine> --native' takes it along from there. It takes a few minutes and about 3 GB of memory.
#
# It is made with GraalVM (the Community Edition), from its makers, checked against the sum written here. That is
# downloaded once, about 320 MB, kept in ~/.cache/hermod/ and unpacked beside it while this works, about 1 GB.
# Nothing is installed into the system. It needs a C compiler and zlib to build against: on Ubuntu or Debian,
# sudo apt install gcc zlib1g-dev.
#
# What the program has to be told of, because it is found only while it runs, is in hermod-node/src/main/native/.
set -euo pipefail
VERSION=25.6.5.1
FILE=graalvm-community-jdk-25i6-25.0.5.1_linux-x64_bin.tar.gz
SUM=d792848db26f1602f0a5cf2cd9279d9a652d32ab450d891ce616c9ca67e359d0
# For its size and not for its speed: smaller, and no slower at what Hermod does.
FOR=-Os
cd "$(dirname "$0")/.."
from=hermod-node/src/main/java/org/wyrdsekai/hermod/node

# Everything that goes beside the program: parts <a built hermod> <to>. What is only for a Java, for a Mac or for
# Windows stays out. With it go the license texts of everything that is inside the program, and the sum that says of which
# source it was made, as that hermod has it. 'build-native.sh parts <from> <to>' does only this, for a test.
parts() {
  mkdir -p "$2/licenses"
  for f in "$1"/*.sh "$1"/*.pl "$1"/*.conf "$1"/*.service; do
    case "$f" in */runtime.sh|*-mac.*) ;; *) cp "$f" "$2/" ;; esac
  done
  cp LICENSE NOTICE hermod-node/src/main/native/licenses/*.txt "$2/licenses/"
  [ ! -f "$1/made-from" ] || cp "$1/made-from" "$2/"
}
if [ "${1:-}" = parts ]; then parts "$2" "$3"; exit 0; fi

of=$(sed -n 's/.*String VERSION = "\([^"]*\)".*/\1/p' $from/Kind.java)
oldest=$(sed -n 's/.*String C_LIBRARY = "\([^"]*\)".*/\1/p' $from/NativeProgram.java)
[ -n "$of" ] && [ -n "$oldest" ]

# Whether a program is what an install says that it is; if not, it is not kept: looked_at <the program> <what GraalVM said
# while it made it>. 'build-native.sh looked-at <the program> <what was said>' does only this, for a test.
looked_at() {
  local libraries
  no() { echo "the program that was made is not kept: $*" >&2; exit 1; }
  grep -qE 'target machine: (compatibility|x86-64) *$' "$2" || no "it is not for every x86-64 processor: $(grep 'target machine' "$2" || echo 'GraalVM did not say for which')"
  libraries=$(readelf -d "$1" | sed -n 's/.*(NEEDED).*\[\(.*\)\]/\1/p' | sort | tr '\n' ' ')
  [ "$libraries" = "libc.so.6 " ] || no "it needs more of a machine than the C library: $libraries"
  needs=$(readelf -V "$1" | grep -o 'GLIBC_[0-9][0-9.]*' | sed 's/GLIBC_//' | sort -uV | tail -n 1) || true
  [ -n "$needs" ] && [ "$(printf '%s\n' "$needs" "$oldest" | sort -V | tail -n 1)" = "$oldest" ] || no "it needs version ${needs:-?} of the C library, and an install says that $oldest is enough. Build it on an older system"
  "$1" help 2>/dev/null | grep -q 'hermod install --here' || no "it does not run"
}
if [ "${1:-}" = looked-at ]; then looked_at "$2" "$3"; exit 0; fi

# GraalVM, unpacked: graalvm <to>. 'build-native.sh graalvm <to>' does only this, for scripts/native-list.sh.
CACHE="${XDG_CACHE_HOME:-$HOME/.cache}/hermod"
graalvm() {
  if ! { [ -f "$CACHE/$FILE" ] && echo "$SUM  $CACHE/$FILE" | sha256sum --check --status; }; then
    mkdir -p "$CACHE"
    local coming; coming=$(mktemp "$CACHE/$FILE.XXXXXX")
    curl -fL --retry 3 --silent --show-error -o "$coming" "https://github.com/graalvm/graalvm-ce-builds/releases/download/graal-$VERSION/$FILE" \
      && echo "$SUM  $coming" | sha256sum --check --quiet && mv "$coming" "$CACHE/$FILE" || { rm -f "$coming"; echo "GraalVM could not be fetched, or what came is not what is expected" >&2; exit 1; }
  fi
  mkdir -p "$1"
  tar -xzf "$CACHE/$FILE" -C "$1" --strip-components 1
}

[ "$(uname -s)-$(uname -m)" = Linux-x86_64 ] || { echo "this runs on a Linux computer with an x86-64 processor (Intel or AMD), and this one is $(uname -s) on $(uname -m)" >&2; exit 1; }
for needs in gcc readelf curl; do command -v $needs >/dev/null || { echo "this needs $needs. On Ubuntu or Debian: sudo apt install gcc zlib1g-dev curl" >&2; exit 1; }; done
[ -f "$(gcc -print-file-name=libz.a)" ] || { echo "this needs zlib to build against. On Ubuntu or Debian: sudo apt install zlib1g-dev" >&2; exit 1; }
if [ "${1:-}" = graalvm ]; then graalvm "$2"; exit 0; fi
name=hermod-$of-linux-amd64

mkdir -p "$CACHE"
T="$(mktemp -d "$CACHE/building-native.XXXXXX")" # beside what is kept: the temporary folder can be too small for this
trap 'rm -rf "$T"' EXIT
since=$SECONDS
step() { echo "  $((SECONDS - since)) s: $*"; since=$SECONDS; }

graalvm "$T/graalvm"
step "GraalVM is here"

./gradlew -q :hermod-node:installDist
built=$T/built # set aside, so that the program, its parts and its sum are of one build, whatever is built here meanwhile
cp -R hermod-node/build/install/hermod-node "$built"
step "Hermod is built"

for list in ours theirs; do
  mkdir -p "$T/lists/META-INF/native-image/hermod/$list"
  cp "hermod-node/src/main/native/$list.json" "$T/lists/META-INF/native-image/hermod/$list/reachability-metadata.json"
done
mkdir -p "$T/$name/bin"
# The language of the build is what the program takes for the names of files, for good: without this, one that was built where
# no language is set could open no file with an "ä" in its name. And it leaves every word that somebody types to hermod: of
# its own, such a program takes what begins with -D or -X for itself.
# For any processor of the kind, and not only those of the last ten years; with everything in it but the C library; and
# with as much memory at most as the one on Java is given.
LC_ALL=C.UTF-8 "$T/graalvm/bin/native-image" -H:+UnlockExperimentalVMOptions -H:-ParseRuntimeOptions -cp "$(printf '%s:' "$built"/lib/*.jar)$T/lists" $FOR -march=compatibility --static-nolibc -R:MaxHeapSize=192m \
  -o "$T/$name/bin/hermod" org.wyrdsekai.hermod.node.Hermod >"$T/said" 2>&1 || { cat "$T/said" >&2; exit 1; }
step "the native program is made"

looked_at "$T/$name/bin/hermod" "$T/said"

parts "$built" "$T/$name"
cp "$T/graalvm/LICENSE_NATIVEIMAGE.txt" "$T/$name/licenses/GRAALVM"
tar -czf "$T/$name.tar.gz" --owner=0 --group=0 -C "$T" "$name"
mv "$T/$name.tar.gz" "$CACHE/$name.tar.gz"
step "it is looked at and packed; it runs with the C library $needs or later"
echo "$CACHE/$name.tar.gz"
