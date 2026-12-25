#!/bin/sh
# Builds Hermod's helper for a Mac, on a Mac: sh build.sh
#
# 'sh build.sh trial' builds another program instead, Trial.app: the same helper with a made-up source in the place of the camera and the
# microphone, under a name of its own, for trial.pl beside it. No install carries it.
#
# It makes Hermod.app beside itself, from the three files that lie here, with Apple's command line tools and nothing else, and
# signs it with no account at Apple ("ad hoc"). macOS knows it by what is in it: as long as the same comes out it is the same
# program, and one that was changed has to be allowed again by whoever allowed it. Nothing else is changed on this Mac.
PATH=/usr/bin:/bin:/usr/sbin:/sbin
export PATH
set -eu
no() { echo "hermod: $*" >&2; exit 1; }
here=$(cd "$(dirname "$0")" && pwd -P)
case "${1:-}" in "") name=Hermod; id=org.wyrdsekai.hermod.helper; more=-DHERMOD ;; trial) name=Trial; id=org.wyrdsekai.hermod.trial; more="-DHERMOD_TRIAL -DHERMOD_SEATS=SEATS" ;; *) no "sh build.sh, or sh build.sh trial" ;; esac
[ "$(uname -s)" = Darwin ] || no "the helper for a Mac is built on a Mac, and this is none"
# Asked first whether they are there: a Mac without them would put a window on its screen when one of them is called.
tools=$(xcode-select -p 2>/dev/null) && [ -d "$tools" ] || no "this Mac does not have Apple's command line tools, with which the helper is built. Nothing was made. To get them, at this Mac: xcode-select --install"
clang=$(xcrun --find clang 2>/dev/null) || no "Apple's command line tools are not whole on this Mac. Nothing was made. To get them anew, at this Mac: xcode-select --install"
new=$(mktemp -d "$here/new.XXXXXX")
trap 'rm -rf "$new"' EXIT
app=$new/$name.app
mkdir -p "$app/Contents/MacOS"
sed "s/org\.wyrdsekai\.hermod\.helper/$id/; s/<string>Hermod</<string>$name</" "$here/Info.plist" > "$app/Contents/Info.plist"
# shellcheck disable=SC2086
(cd "$here" && "$clang" $more "-DSEATS=\"$here/seats\"" -isysroot "$(xcrun --show-sdk-path)" -arch arm64 -arch x86_64 -mmacosx-version-min=13.0 -std=gnu17 -fobjc-arc -Os -Wall -Wextra -Wno-unused-parameter \
  -framework AVFoundation -framework Cocoa -framework CoreAudio -framework CoreMedia -framework CoreMediaIO -framework CoreVideo -framework ScreenCaptureKit -framework VideoToolbox \
  -o "$app/Contents/MacOS/$name" Hermod.m) || no "the helper could not be built, and nothing was left"
# What is made up is in the one and never in the other, whatever was handed to the compiler.
if grep -q HERMOD-MADE-UP-SOURCE "$app/Contents/MacOS/$name"; then [ "$name" = Trial ] || no "this would be a helper with a made-up source in it, and nothing was left"
else [ "$name" != Trial ] || no "the trial build has no made-up source in it, and nothing was left"; fi
chmod -R u=rwX,go=rX "$app"
# Held to what it says that it is (runtime): no other program of the same person can put parts of its own into it, and use what it was allowed.
codesign --force --sign - --options runtime --identifier "$id" --entitlements "$here/Hermod.entitlements" "$app" 2>/dev/null || no "the helper could not be signed, and nothing was left"
codesign --verify --strict "$app" || no "the helper that was built is not as it was signed, and nothing was left"
rm -rf "$here/$name.app"
mv "$app" "$here/$name.app"
# By this macOS knows it: the same on every Mac that builds the same source with the same tools.
codesign -d -r- "$here/$name.app" 2>/dev/null | sed "s/^# designated => /macOS knows it by: /"
echo "$here/$name.app"
