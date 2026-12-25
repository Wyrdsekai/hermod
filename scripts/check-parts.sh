#!/usr/bin/env bash
# Hermod brings some programs of others along, drives one that the machine's own packages bring, and is built with
# some libraries. Each is held to the version that Hermod was tried with. This says which of them have a newer
# release, and changes nothing.
#   ./scripts/check-parts.sh
#
# To take a newer one: change the number and the checksums in its fetch script (or the number in the build file),
# run the tests that use the real program,
#   HERMOD_TEST_NATS_SERVER=... HERMOD_TEST_RESTIC=... HERMOD_TEST_SYNCTHING=... HERMOD_TEST_JAVA=... ./gradlew test
# read what its makers say changed, and commit both together. Never by itself: a newer Syncthing once changed its
# database and its switches, and a program that is driven by its words breaks when the words change.
#
# It asks GitHub and Maven Central for the newest releases, and says nothing to them of this tree but which
# projects it asks about.
set -uo pipefail
cd "$(dirname "$0")/.."
ask() { curl -fsS --max-time 20 -H 'Accept: application/vnd.github+json' "$1" 2>/dev/null; }
newer=0
line() { # <part> <held to> <newest> <what it is for>
  local mark="  "
  if [ -z "$3" ]; then mark="? "; elif [ "$2" != "$3" ]; then mark="! "; newer=$((newer + 1)); fi
  printf '%s%-22s %-12s %-12s %s\n' "$mark" "$1" "$2" "${3:-not answered}" "$4"
}
latest() { ask "https://api.github.com/repos/$1/releases/latest" | sed -n 's/.*"tag_name": *"\([^"]*\)".*/\1/p' | head -n 1; }
pin() { sed -n 's/^VERSION=//p' "scripts/$1" | head -n 1; }
# The newest that is a release and no trial of one: the list of the archive itself, without what has letters in its number.
central() { ask "https://repo1.maven.org/maven2/$(echo "$1" | tr . /)/$2/maven-metadata.xml" | sed -n 's/.*<version>\([0-9][0-9.]*\)<\/version>.*/\1/p' | sort -V | tail -n 1; }
built() { grep -h -o "$1:[0-9][0-9A-Za-z.-]*" build.gradle.kts hermod-*/build.gradle.kts | head -n 1 | sed 's/.*://'; }

printf '  %-22s %-12s %-12s %s\n' "part" "held to" "newest" ""
echo "programs that Hermod brings along (scripts/fetch-*.sh, with their checksums):"
line syncthing "$(pin fetch-syncthing.sh)" "$(latest syncthing/syncthing)" "carries folders; the program also refuses to start another line than $(sed -n 's/.*static final String VERSION = "\(v[0-9.]*\)".*/\1/p' hermod-node/src/main/java/org/wyrdsekai/hermod/node/Syncthing.java)x"
line restic "v$(pin fetch-restic.sh)" "$(latest restic/restic)" "keeps copies"
line nats-server "$(pin fetch-nats-server.sh)" "$(latest nats-io/nats-server)" "carries messages"
java=$(pin fetch-java.sh)
line java "$java" "$(latest "adoptium/temurin${java%%.*}-binaries" | sed 's/^jdk-//')" "Eclipse Temurin; runs hermod itself. Only its line ${java%%.*} is looked at. A version has seven sums"

line graalvm "$(pin build-native.sh)" "$(latest graalvm/graalvm-ce-builds | sed 's/^graal-//')" "makes the native program; nothing of it goes along but what is in that program. After a change: ./scripts/native-list.sh"

echo "a program that the machine's own packages bring, and bring up to date:"
tried=$(sed -n 's/^tried="\(.*\)"$/\1/p' hermod-node/src/main/dist/rooms.sh | sed 's/.* //') # the newest of the lines that it was tried with
series=$(ask "https://api.github.com/repos/lxc/incus/tags?per_page=100" | sed -n 's/.*"name": *"v\([0-9]*\.0\)\.[0-9]*".*/\1/p' | sort -t. -k1,1n | tail -n 1)
line incus "${tried}x" "${series:+$series.x}" "makes the rooms; only its long-term lines count, and rooms are refused with another one than was tried"

echo "libraries that it is built with (the build files):"
line jnats "$(built io.nats:jnats)" "$(central io.nats jnats)" "2.27.0 was taken and put back: SeveralMachinesOfOneHouseTest failed two runs in five with it, and why is not known"
line jackson-databind "$(built com.fasterxml.jackson.core:jackson-databind)" "$(central com.fasterxml.jackson.core jackson-databind)" ""
line slf4j "$(built org.slf4j:slf4j-api)" "$(central org.slf4j slf4j-api)" ""
line qrcodegen "$(built io.nayuki:qrcodegen)" "$(central io.nayuki qrcodegen)" ""

echo
if [ "$newer" = 0 ]; then echo "nothing newer was found"; else echo "$newer marked with ! have a newer release. Read what changed before taking one; the top of this file says how."; fi
