#!/usr/bin/env bash
# Makes the list anew of what the libraries and Java itself find by its name while Hermod runs, which the native program
# has to be told of: hermod-node/src/main/native/theirs.json, and beside it made-with.txt, the libraries that it is for.
#   ./scripts/native-list.sh
# It runs the tests of hermod-nats and hermod-node on GraalVM, whose agent writes down what was found by name. That takes
# as long as those tests do, half an hour. Needed when a library changes, or when Hermod begins to use one, or a part of
# Java, that finds things so; the build says when (./gradlew :hermod-node:checkNativeList). Name the real programs, as
# CONTRIBUTING.md has them (HERMOD_TEST_...), or what only those tests reach is not in the list.
#
# What Hermod itself has, its records and files, is in ours.json, and needs none of this: ./gradlew :hermod-node:writeNativeList
set -euo pipefail
cd "$(dirname "$0")/.."
CACHE="${XDG_CACHE_HOME:-$HOME/.cache}/hermod"
mkdir -p "$CACHE"
T="$(mktemp -d "$CACHE/native-list.XXXXXX")"
trap 'rm -rf "$T"' EXIT
./scripts/build-native.sh graalvm "$T/graalvm"
mkdir "$T/seen"
cat > "$T/agent.init.gradle.kts" <<KTS
allprojects { tasks.withType<Test>().configureEach {
    executable = "$T/graalvm/bin/java"
    ignoreFailures = true // the agent makes everything slower, and a test that is late is no matter here
    outputs.upToDateWhen { false }
    jvmArgs("-agentlib:native-image-agent=config-output-dir=$T/seen/{pid}-{datetime}")
} }
KTS
./gradlew --init-script "$T/agent.init.gradle.kts" :hermod-nats:test :hermod-node:test
python3 -I scripts/native-list.py "$T/seen" hermod-node/build/install/hermod-node/lib hermod-node/src/main/native
./gradlew -q :hermod-node:checkNativeList
