#!/bin/sh
# Takes hermod off this machine: everything that install.sh and firewall.sh made, and what hermod kept, its keys
# included. Run as root. Lines in the system's journal stay until that forgets them.
set -eu
# For a test, the machine's files can be a made-up tree and the service's account another, where this runs as a pretend
# root in a space of its own (unshare -r). As the machine's own root they cannot, whatever its environment says.
{ read -r a b c < /proc/self/uid_map; } 2>/dev/null && [ "$a $b $c" != "0 0 4294967295" ] || unset HERMOD_TREE HERMOD_ACCOUNT
tree=${HERMOD_TREE:-}
account=${HERMOD_ACCOUNT:-hermod}
[ "$(id -u)" = 0 ] || { echo "hermod: this needs root" >&2; exit 1; }
# The service may write this file itself, and so stop this here; it can do nothing worse with it than such a stop, which
# says how to go on.
if [ -f "$tree/var/lib/hermod/owner-secret.json" ] && [ "${1:-}" != --with-the-house-key ]; then
  echo "hermod: the key of the house is kept on this machine. With the 24 words on paper it can be made again; without them the house is lost." >&2
  echo "hermod: if you have the paper: sh /opt/hermod/uninstall.sh --with-the-house-key" >&2
  exit 1
fi
[ "$(uname -s)" != Darwin ] || exec sh "$(dirname "$0")/uninstall-mac.sh"
systemctl disable --quiet --now hermod.service 2>/dev/null || true
# The rooms, and what was put on the machine for them, go first: afterwards nothing here would know how to take them away.
# Whether there are any is said by what root made for them, and never by a file that the service could make.
if [ -d "$tree/etc/hermod-rooms" ] || [ -f "$tree/etc/systemd/system/hermod-rooms-doors.service" ]; then
  [ ! -f "$tree/opt/hermod/rooms.sh" ] || sh "$tree/opt/hermod/rooms.sh" remove || echo "hermod: the rooms could not all be taken away" >&2
fi
[ ! -f "$tree/etc/systemd/system/hermod-upkeep.socket" ] || [ ! -f "$tree/opt/hermod/upkeep.sh" ] || sh "$tree/opt/hermod/upkeep.sh" remove >/dev/null || echo "hermod: the way by which the house had this machine bring itself up to date could not be closed" >&2
systemctl disable --quiet --now hermod-upkeep.socket 2>/dev/null || true   # also where the helper itself is gone already
rm -f "$tree/etc/systemd/system/hermod-upkeep.socket" "$tree/etc/systemd/system/hermod-upkeep@.service" "$tree/run/hermod-upkeep.sock" "$tree/run/hermod-upkeep.lock"
# The devices that it lends come back to it, what it borrows is let go, and what was put here for that goes, with the
# packages that came with it: afterwards nothing here would know which those were.
if [ -f "$tree/etc/systemd/system/hermod-devices.socket" ] || [ -d "$tree/etc/hermod-devices" ] || [ -d "$tree/run/hermod-devices" ]; then
  [ ! -f "$tree/opt/hermod/devices.sh" ] || sh "$tree/opt/hermod/devices.sh" remove >/dev/null || echo "hermod: what was put here to lend and borrow devices could not all be taken away" >&2
fi
systemctl disable --quiet --now hermod-devices.socket 2>/dev/null || true   # also where the helper itself is gone already
rm -f "$tree/etc/systemd/system/hermod-devices.socket" "$tree/etc/systemd/system/hermod-devices@.service" "$tree/run/hermod-devices.sock"
if [ -f "$tree/etc/udev/rules.d/90-hermod-borrowed.rules" ]; then rm -f "$tree/etc/udev/rules.d/90-hermod-borrowed.rules"; udevadm control --reload 2>/dev/null || true; fi
systemctl disable --quiet --now hermod-keep.timer 2>/dev/null || true   # the copies of the machine's own folders, if root kept any
rm -f "$tree/etc/systemd/system/hermod-keep.service" "$tree/etc/systemd/system/hermod-keep.timer" "$tree/root/.config/hermod/keep.json"
# The key that locks those copies stays: they are whoever runs this machine's, and without it nobody could read them again.
[ ! -f "$tree/root/.config/hermod/keep.key" ] || echo "hermod: the key of this machine's own copies stays, in /root/.config/hermod/keep.key: without it they cannot be read"
# And each person's own: the timer in their account that makes their copies once a day, and what it keeps to. Left
# there it would fire every day and fail, with no hermod to call. Their folders and their copies are not touched.
# What is in their home is taken out by their own account, with none of its groups: root follows nothing that they put
# there, and a link of theirs leads only where they could delete anyway.
# shellcheck disable=SC2016
own='cd / && h=$1 && rm -f "$h/.config/systemd/user/hermod-keep.service" "$h/.config/systemd/user/hermod-keep.timer" "$h/.config/systemd/user/timers.target.wants/hermod-keep.timer" "$h/.config/hermod/keep.json"; rm -rf "$h/.cache/hermod/copies"; for d in .cache/hermod .config/hermod .config/systemd/user/timers.target.wants .config/systemd/user .config/systemd .config; do rmdir "$h/$d" 2>/dev/null || true; done'
getent passwd | awk -F: '$3 >= 1000 && $4 ~ /^[0-9]+$/ && $6 != "" {print $1 ":" $3 ":" $4 ":" $6}' | while IFS=: read -r who uid gid home; do
  [ -e "$home/.config/systemd/user/hermod-keep.timer" ] || [ -e "$home/.config/hermod/keep.json" ] || [ -d "$home/.cache/hermod/copies" ] || continue
  systemctl --machine="$who@.host" --user disable --quiet --now hermod-keep.timer 2>/dev/null || true
  # what restic remembered of their copies, to be quicker, goes too; the copies themselves are elsewhere
  setpriv --reuid="$uid" --regid="$gid" --clear-groups --no-new-privs -- sh -c "$own" sh "$home" </dev/null || true
  systemctl --machine="$who@.host" --user daemon-reload 2>/dev/null || true
done
systemctl disable --quiet --now hermod-page-cert.timer 2>/dev/null || true   # the certificate from Tailscale for the page, if it had one
rm -f "$tree/etc/systemd/system/hermod-page-cert.service" "$tree/etc/systemd/system/hermod-page-cert.timer"
[ ! -f "$tree/etc/systemd/system/hermod.service.d/space.conf" ] || echo "hermod: what people of the house kept on this machine stays: $(sed -n 's/^ReadWritePaths=-//p' "$tree/etc/systemd/system/hermod.service.d/space.conf")"
rm -rf "$tree/etc/systemd/system/hermod.service" "$tree/etc/systemd/system/hermod.service.d"
systemctl daemon-reload
systemctl reset-failed hermod.service 2>/dev/null || true
[ ! -f "$tree/opt/hermod/firewall.sh" ] || sh "$tree/opt/hermod/firewall.sh" remove
[ "$(readlink "$tree/usr/local/bin/hermod" 2>/dev/null)" != /opt/hermod/bin/hermod ] || rm -f "$tree/usr/local/bin/hermod"
# Also what the rooms once kept in the service's folder goes with it, and is not read.
rm -rf "$tree/opt/hermod" "$tree/etc/hermod" "$tree/var/lib/hermod" "$tree/run/hermod"
! id "$account" >/dev/null 2>&1 || userdel "$account"
! getent group "$account" >/dev/null 2>&1 || groupdel "$account"
echo "hermod: gone from $(hostname)"
