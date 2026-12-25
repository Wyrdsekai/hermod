#!/usr/bin/env bash
# Hermod's helper for a Mac, which macOS is asked to allow the camera, the microphone and the screen (hermod-node/src/main/mac).
# Only a Mac with Apple's command line tools can build it, so it is built on one, which this reaches over SSH:
#   ./scripts/build-mac-helper.sh <the Mac's name for ssh>     -> ~/.cache/hermod/mac-helper.tar.gz
#   ./scripts/build-mac-helper.sh                              the same, typed at the Mac itself
#   ./scripts/build-mac-helper.sh --trial [<the Mac>]          builds it with a made-up source in the place of the camera and the
#                                                              microphone, runs it through its rules there, and says which held. For
#                                                              two minutes its notices come and go on the screen of that Mac; it asks
#                                                              for nothing, makes no sound, and leaves nothing there
# 'hermod install <a Mac>' takes it along from there. It runs on Apple's own chips and on Intel, from macOS 13 on. Built on one Mac
# it serves every Mac of the house; the file has one folder in it, with which it can also be tried without an install (INSTALL.md).
# On the Mac it is built in a folder of its own, which is gone afterwards.
set -euo pipefail
trial=
[ "${1:-}" != --trial ] || { trial=yes; shift; }
[ $# -le 1 ] || { echo "say the name of one Mac: ./scripts/build-mac-helper.sh south" >&2; exit 1; }
tree="$(cd "$(dirname "$0")/.." && pwd)"
cache="${XDG_CACHE_HOME:-$HOME/.cache}/hermod"
name="${1:-}"
case "$name" in -*) echo "that is no name of a Mac" >&2; exit 1 ;; esac
# In one command there, so that one connection is enough: what is typed to it is the source, and what it writes is the helper.
# shellcheck disable=SC2016
there='set -eu; PATH=/usr/bin:/bin:/usr/sbin:/sbin; d=$(mktemp -d); trap "rm -rf \"$d\"" EXIT; mkdir "$d/hermod-mac"; cd "$d/hermod-mac"; tar -xf -
sh build.sh >&2; rm build.sh Hermod.m Info.plist Hermod.entitlements; COPYFILE_DISABLE=1 tar -C "$d" -czf - hermod-mac/Hermod.app hermod-mac/from-mac.sh'
if [ -n "$trial" ]; then
  # shellcheck disable=SC2016
  there='set -eu; PATH=/usr/bin:/bin:/usr/sbin:/sbin; d=$(mktemp -d /tmp/hermod-trial.XXXXXX); trap "rm -rf \"$d\"" EXIT; cd "$d"; tar -xf -
  sh build.sh trial; perl trial.pl </dev/null'
  what_it_takes() { COPYFILE_DISABLE=1 tar -cf - -C "$tree/hermod-node/src/main/mac" build.sh Hermod.m Trial.m trial.pl Info.plist Hermod.entitlements; }
  if [ -n "$name" ]; then what_it_takes | ssh -o BatchMode=yes "$name" "/bin/sh -c '$there'"; else what_it_takes | /bin/sh -c "$there"; fi
  exit
fi
mkdir -p "$cache"
new="$(mktemp "$cache/mac-helper.XXXXXX")"
trap 'rm -f "$new"' EXIT
what_it_takes() { COPYFILE_DISABLE=1 tar -cf - -C "$tree/hermod-node/src/main/mac" build.sh Hermod.m Info.plist Hermod.entitlements -C "$tree/hermod-node/src/main/dist" from-mac.sh; }
if [ -n "$name" ]; then what_it_takes | ssh -o BatchMode=yes "$name" "/bin/sh -c '$there'" > "$new"
else what_it_takes | /bin/sh -c "$there" > "$new"; fi
tar -tzf "$new" | grep -x 'hermod-mac/Hermod.app/Contents/MacOS/Hermod' >/dev/null || { echo "no helper came back" >&2; exit 1; }
chmod 644 "$new"
mv "$new" "$cache/mac-helper.tar.gz"
echo "$cache/mac-helper.tar.gz"
