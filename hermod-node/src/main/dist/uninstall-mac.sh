#!/bin/sh
# uninstall.sh for a Mac, which runs it, after it has looked whether the key of the house is here. Run as root.
set -eu
# For a test, the machine's files can be a made-up tree, where this runs as a pretend root in a space of its own
# (unshare -r, on Linux). As the machine's own root they cannot, whatever its environment says.
{ read -r a b c < /proc/self/uid_map; } 2>/dev/null && [ "$a $b $c" != "0 0 4294967295" ] || unset HERMOD_TREE
tree=${HERMOD_TREE:-}
name=org.wyrdsekai.hermod
launchctl bootout system/$name 2>/dev/null || true
launchctl bootout system/$name.keep 2>/dev/null || true
rm -f "$tree/Library/LaunchDaemons/$name.keep.plist" "$tree/var/root/.config/hermod/keep.json"
# The key that locks those copies stays: they are whoever runs this machine's, and without it nobody could read them again.
[ ! -f "$tree/var/root/.config/hermod/keep.key" ] || echo "hermod: the key of this machine's own copies stays, in /var/root/.config/hermod/keep.key: without it they cannot be read"
# And each person's own: the agent in their account that makes their copies once a day, and what it keeps to. Left
# there it would run every day and fail. Their folders and their copies are not touched. What is in their home is taken
# out by their own account: root follows nothing that they put there. A home that is root's or the system's, such as the
# shared one that anybody may write, is nobody's to be cleaned up.
# shellcheck disable=SC2016
own='cd / && h=$1 && rm -f "$h/Library/LaunchAgents/$2.keep.plist" "$h/.config/hermod/keep.json"; for d in .config/hermod .config; do rmdir "$h/$d" 2>/dev/null || true; done'
for home in "$tree"/Users/*; do
  [ -e "$home/Library/LaunchAgents/$name.keep.plist" ] || [ -e "$home/.config/hermod/keep.json" ] || continue
  uid=$(stat -f %u "$home" 2>/dev/null || echo "")
  case "$uid" in ""|*[!0-9]*) continue ;; esac
  [ "$uid" -ge 500 ] || continue
  launchctl bootout "gui/$uid/$name.keep" 2>/dev/null || true
  sudo -u "#$uid" sh -c "$own" sh "$home" "$name" </dev/null || true
done
rm -f "$tree/Library/LaunchDaemons/$name.plist" "$tree/etc/newsyslog.d/hermod.conf" "$tree/var/log/hermod.log" "$tree"/var/log/hermod.log.*
[ "$(readlink "$tree/usr/local/bin/hermod" 2>/dev/null)" != /opt/hermod/bin/hermod ] || rm -f "$tree/usr/local/bin/hermod"
rm -rf "$tree/opt/hermod" "$tree/etc/hermod" "$tree/var/lib/hermod" "$tree/var/lib/hermod-run"
! dscl . -read /Users/_hermod >/dev/null 2>&1 || dscl . -delete /Users/_hermod
! dscl . -read /Groups/_hermod >/dev/null 2>&1 || dscl . -delete /Groups/_hermod
echo "hermod: gone from $(hostname -s)"
