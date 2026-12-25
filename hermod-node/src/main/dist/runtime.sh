#!/bin/sh
# Puts the Java that hermod brings along beside it, for hermod alone. install.sh and install-mac.sh run it before they
# change anything: sh runtime.sh <the directory that was copied here> <where hermod is now> <where the new one is made>
#
# The Java that came is taken; if none came, the one that hermod has here already; and if there is neither, nothing is
# done, and hermod runs on the machine's own Java. So it does too where a file the-machines-java came along: that was
# asked for (hermod install --runtime none). A Java that is put there has to run on this machine and to have every part that hermod
# uses, or this ends in a refusal. The machine's own Java is not looked at and not changed.
# On a Mac sudo keeps the PATH of whoever typed it, and on it can be folders that are not root's.
[ "$(/usr/bin/uname -s 2>/dev/null)" != Darwin ] || { PATH=/usr/bin:/bin:/usr/sbin:/sbin; export PATH; }
set -eu
from=$1 now=$2 new=$3
else=
no() { echo "hermod: $*. Where you install from: ./scripts/fetch-java.sh $kind, then hermod install once more$else" >&2; exit 1; }
kind=$(uname -s | tr '[:upper:]' '[:lower:]')-$(uname -m | sed 's/x86_64/amd64/; s/aarch64/arm64/')

rm -rf "$new/runtime"
[ ! -e "$from/the-machines-java" ] || exit 0
if [ -d "$from/runtime" ]; then cp -R "$from/runtime" "$new/runtime"
elif [ -d "$now/runtime" ]; then cp -R "$now/runtime" "$new/runtime"
else exit 0; fi

java=$new/runtime/bin/java
[ -f "$java" ] || no "what came along as a Java has no bin/java in it"
version=$("$java" --version 2>/dev/null | sed -n '1s/^[^ ]* \([0-9]*\).*/\1/p') || version=
[ -n "$version" ] || else=". If it was fetched for this kind already, this system cannot run it: give the machine a Java 21 or later of its own, and install with --runtime none"
[ -n "$version" ] || no "the Java that came along does not run on this machine ($kind)"
[ "$version" -ge 21 ] || no "the Java that came along is Java $version, and it needs 21 or later"
needs=$(sed 's/#.*//; s/[[:space:]]//g; /^$/d' "$from/java-modules.txt" | tr '\n' ',' | sed 's/,$//')
"$java" --add-modules "$needs" --version >/dev/null 2>&1 || no "the Java that came along lacks a part that this hermod uses"

# Its start-up file, with which a command starts in half the time. It is made by the Java itself, on the kind of machine
# that it is for, so what was made elsewhere comes without one. Without it everything works, only more slowly.
[ -f "$new/runtime/lib/server/classes.jsa" ] || "$java" -Xshare:dump >/dev/null 2>&1 || true
