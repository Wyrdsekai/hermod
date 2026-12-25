#!/usr/bin/env bash
# Puts the native program beside a release on GitHub, with its sum. .github/workflows/release.yml runs it when a release is
# published; nobody has to.
#   ./scripts/attach-native.sh <tag, such as v0.4.0>
# Nothing is built here. The check on GitHub (ci.yml) builds and tries the program on every push to main and keeps the
# file; this takes the one that was made from the very commit that the tag names, and only if the whole check passed.
# If the check is not there yet or still going, this waits a little more than a minute for it, and then says what to do.
# What lies beside the release already is never replaced by something else. It needs GitHub's own command, gh, and what
# that takes to log in.
set -euo pipefail
tag=${1:?the tag of the release, such as v0.4.0}
name=hermod-${tag#v}-linux-amd64.tar.gz
patience=${HERMOD_PATIENCE:-75}
no() { echo "the native program is not beside the release $tag: $*" >&2; exit 1; }
again="gh workflow run release.yml -f tag=$tag"
T=$(mktemp -d)
trap 'rm -rf "$T"' EXIT
later() { [ $SECONDS -lt "$patience" ] || no "$1"; echo "waiting: $2"; sleep "${HERMOD_WAITS:-10}"; }

commit=$(gh api "repos/{owner}/{repo}/commits/$tag" --jq .sha) || no "GitHub knows no such tag"
# Only what a push to main ran: a proposal from somebody else runs the same check on their own code.
run=
while [ -z "$run" ]; do
  run=$(gh run list --workflow ci.yml --commit "$commit" --branch main --event push --limit 1 --json databaseId --jq '.[0].databaseId // empty')
  [ -n "$run" ] || later "there is no check of its commit, $commit. Push that commit to main; when its check is green: $again" "the check of its commit has not begun"
done
until [ "$(gh run view "$run" --json status --jq .status)" = completed ]; do
  later "the check of its commit is still going. When it is green (gh run watch $run): $again" "the check is still going"
done
[ "$(gh run view "$run" --json conclusion --jq .conclusion)" = success ] || no "the check of its commit did not pass. gh run rerun $run --failed, and when it is green: $again"

gh run download "$run" --name native-program --dir "$T/made" || no "the check does not have its file any more (it is kept for 90 days). gh run rerun $run, and when it is green: $again"
[ -f "$T/made/$name" ] || no "what the check made is of another version: $(ls "$T/made")"
(cd "$T/made" && sha256sum --check --status "$name.sha256") || no "the sum does not fit the file"

there=$(gh release view "$tag" --json assets --jq '.assets[].name')
for f in "$name" "$name.sha256"; do
  if grep -qxF "$f" <<< "$there"; then
    gh release download "$tag" --pattern "$f" --dir "$T/there"
    cmp -s "$T/made/$f" "$T/there/$f" || no "there is another $f beside it already, and this does not replace what was published. If it is to go: gh release delete-asset $tag $f, and then: $again"
  else
    gh release upload "$tag" "$T/made/$f"
  fi
done
echo "$name is beside the release $tag"
