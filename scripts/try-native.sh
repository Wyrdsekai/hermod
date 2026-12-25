#!/usr/bin/env bash
# Tries the native program that ./scripts/build-native.sh made, in a folder of its own, for a few seconds: it starts, it
# serves, a house is made with it, and it answers about itself. The unit tests run on Java and say nothing about it.
#   ./scripts/try-native.sh [<the file>]
# It changes nothing on this computer, and needs no install.
set -euo pipefail
cd "$(dirname "$0")/.."
of=$(sed -n 's/.*String VERSION = "\([^"]*\)".*/\1/p' hermod-node/src/main/java/org/wyrdsekai/hermod/node/Kind.java)
file=${1:-${XDG_CACHE_HOME:-$HOME/.cache}/hermod/hermod-$of-linux-amd64.tar.gz}
T=$(mktemp -d)
service=
trap '[ -z "$service" ] || kill "$service" 2>/dev/null || true; rm -rf "$T"' EXIT
no() { echo "the native program does not do: $*" >&2; cat "$T/said" >&2 2>/dev/null || true; exit 1; }
tar -xzf "$file" -C "$T" --strip-components 1
hermod=$T/bin/hermod
"$hermod" >"$T/said" 2>&1 && grep -q 'hermod install --here' "$T/said" || no "a command with nothing after it"

# In a folder whose name has a letter that is not English: a program that was built in no language could open nothing there.
export HERMOD_HOME="$T/häuslich"
mkdir -m 700 "$HERMOD_HOME"
"$hermod" serve >"$T/service" 2>&1 & service=$!
for _ in $(seq 100); do [ ! -S "$HERMOD_HOME/hermod.sock" ] || break; sleep 0.1; done
[ -S "$HERMOD_HOME/hermod.sock" ] || { cat "$T/service" >&2; no "its service does not start"; }
printf 'home\nsam\ncorrect horse battery\ncorrect horse battery\n2468\n2468\n' | "$hermod" house create >"$T/said" 2>&1 || no "a house"
"$hermod" status >"$T/said" 2>&1 && grep -q 'Hermod runs as a native program here' "$T/said" || no "it does not say what it is"
"$hermod" people >"$T/said" 2>&1 && grep -q '^sam' "$T/said" || no "who is in the house"
"$hermod" look >"$T/said" 2>&1 && grep -q '^memory' "$T/said" || no "how the machine is"
# Every word is hermod's, also one that begins as an option of a Java would.
for word in -Dinner=ready -Xmx1g -XX:+Fine; do
  "$hermod" look "$word" >"$T/said" 2>&1 && no "a word that begins with a minus" || true
  grep -qF "there is no machine '$word' in the house" "$T/said" || no "the word $word does not arrive"
done
"$hermod" can-read >"$T/said" 2>&1 || no "it cannot read what it wrote"
kill "$service"
code=0; wait "$service" || code=$?
service=
[ "$code" = 143 ] || { cat "$T/service" >&2; no "an orderly end ($code)"; }
echo "the native program starts, serves, makes a house and ends"
