#!/bin/sh
# Takes hermod off this machine: everything that install.sh and firewall.sh made, and what hermod kept, its keys
# included. Run as root. Lines in the system's journal stay until that forgets them.
#
# What fails here does not stop it (there is no 'set -e'): it takes away everything else that it can, and says at the
# end what it could not.
# On a Mac sudo keeps the PATH of whoever typed it, and on it can be folders that are not root's.
[ "$(/usr/bin/uname -s 2>/dev/null)" != Darwin ] || { PATH=/usr/bin:/bin:/usr/sbin:/sbin; export PATH; }
set -u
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
  echo "hermod: if you have the paper: /bin/sh /opt/hermod/uninstall.sh --with-the-house-key" >&2
  exit 1
fi
[ "$(uname -s)" != Darwin ] || exec /bin/sh "$(dirname "$0")/uninstall-mac.sh"

left=
devices_left=
stays() { left="$left${left:+, }$1"; }
# Takes each of these away. One that does not go is tried again for a moment. What is mounted below one of them is
# somebody's other disk: it is not emptied, and is in the way until it is taken off there.
away() {
  for f in "$@"; do
    i=0
    while [ -e "$f" ] || [ -L "$f" ]; do
      rm -rf --one-file-system "$f" 2>/dev/null
      [ -e "$f" ] || [ -L "$f" ] || break
      i=$((i + 1))
      if [ $i -ge 6 ]; then stays "${f#"$tree"}"; break; fi
      sleep 0.5
    done
  done
}
# The same for the account and its group: nobody <what says that it is there> <what deletes it> <what it is called when it stays>
nobody() {
  i=0
  while $1 "$account" >/dev/null 2>&1; do
    if [ $i -ge 6 ]; then stays "$3 $account"; break; fi
    [ $i = 0 ] || sleep 0.5
    $2 "$account" 2>/dev/null
    i=$((i + 1))
  done
}

systemctl disable --quiet --now hermod.service 2>/dev/null || true
# The rooms, and what was put on the machine for them, go first: afterwards nothing here would know how to take them away.
# Whether there are any is said by what root made for them, and never by a file that the service could make.
if [ -d "$tree/etc/hermod-rooms" ] || [ -f "$tree/etc/systemd/system/hermod-rooms-doors.service" ]; then
  [ ! -f "$tree/opt/hermod/rooms.sh" ] || sh "$tree/opt/hermod/rooms.sh" remove || { echo "hermod: the rooms could not all be taken away" >&2; stays "all of the rooms"; }
fi
[ ! -f "$tree/etc/systemd/system/hermod-upkeep.socket" ] || [ ! -f "$tree/opt/hermod/upkeep.sh" ] || sh "$tree/opt/hermod/upkeep.sh" remove >/dev/null || { echo "hermod: the way by which the house had this machine bring itself up to date could not be closed" >&2; stays "all that was made for updates"; }
systemctl disable --quiet --now hermod-upkeep.socket 2>/dev/null || true   # also where the helper itself is gone already
away "$tree/etc/systemd/system/hermod-upkeep.socket" "$tree/etc/systemd/system/hermod-upkeep@.service" "$tree/run/hermod-upkeep.sock" "$tree/run/hermod-upkeep.lock"
# The devices that it lends come back to it, what it borrows is let go, and what was put here for that goes, with the
# packages that came with it: afterwards nothing here would know which those were.
if [ -f "$tree/etc/systemd/system/hermod-devices.socket" ] || [ -d "$tree/etc/hermod-devices" ] || [ -d "$tree/run/hermod-devices" ]; then
  [ ! -f "$tree/opt/hermod/devices.sh" ] || sh "$tree/opt/hermod/devices.sh" remove >/dev/null || { echo "hermod: what was put here to lend and borrow devices could not all be taken away" >&2; devices_left=yes; }
fi
systemctl disable --quiet --now hermod-devices.socket 2>/dev/null || true   # also where the helper itself is gone already
away "$tree/etc/systemd/system/hermod-devices.socket" "$tree/etc/systemd/system/hermod-devices@.service" "$tree/run/hermod-devices.sock"
# A stick that this machine lent and that could not be let go by that, or where that is gone: what works with it is ended, and
# it is mounted no more once what was written is on it. Where that cannot be, it is said, because it should not be pulled out.
# Where its card was exchanged for another meanwhile, the disk takes nothing until the first is let go, or the second would be
# written to; and then it works again, whoever stopped it.
card_of() { # what was written down of the disk that is mounted there for a loan: sets $disk, and $card to same or other: <where>
  disk=; card=same; often=-
  for f in "$tree"/run/hermod-devices/working/*; do
    [ -f "$f" ] || continue
    place=; bus=; plug=; of=; seq=; poll=
    read -r _ place bus plug of seq poll < "$f" || true
    [ "$place/box/files" = "$1" ] || continue
    case "$bus" in ""|*[!0-9.-]*) return ;; esac
    case "$of" in ""|-*|*[!A-Za-z0-9-]*) return ;; esac
    at="$tree/sys/bus/usb/devices/$bus"
    [ "$(cat "$at/busnum" 2>/dev/null)-$(cat "$at/devnum" 2>/dev/null)" = "$plug" ] || return # pulled out: there is nothing to write to
    case "$(readlink -f "$tree/sys/class/block/$of")" in "$(readlink -f "$at")"/*) disk="$tree/sys/class/block/$of" ;; *) return ;; esac
    [ "$seq" != - ] || return
    often=${poll:--}
    [ "$(cat "$disk/diskseq" 2>/dev/null)" = "$seq" ] && [ "$(cat "$disk/size" 2>/dev/null)" != 0 ] || card=other
    return
  done
}
its_mounts() { awk 'index($5, "/run/hermod-seats/") == 1 { print $5 }' "$tree/proc/1/mountinfo" 2>/dev/null; }
for m in $(its_mounts); do # before what works with it is ended: that deletes what is left of a copy
  card_of "$m"
  if [ "$card" = other ] && [ -e "$disk/device/state" ]; then ( echo offline > "$disk/device/state" ) 2>/dev/null; fi
done
systemctl stop 'hermod-files-*' 'hermod-scan-*' 2>/dev/null || true
for m in $(its_mounts); do
  card_of "$m"
  if [ "$card" = other ] && [ "$(cat "$disk/device/state" 2>/dev/null)" != offline ]; then
    stays "a card that was lent, which is still mounted, and another is in its reader now (pull the reader out, and then: umount $m)"
    continue
  fi
  sync -f "$m" 2>/dev/null
  umount -- "$m" 2>/dev/null || { stays "a stick that was lent, which is still mounted (do not pull it out before: umount $m)"; continue; }
  if [ -n "$disk" ] && [ "$(cat "$disk/device/state" 2>/dev/null)" = offline ]; then
    # First the rule that stops it when anything changes, which this is; then the kernel is told to look what is in it, or it takes
    # the reader for empty; and what it remembers of the card before is forgotten, or it would be given out for this one.
    away "$tree"/run/udev/rules.d/00-hermod-lent-*.rules
    udevadm control --reload 2>/dev/null; udevadm settle -t 3 2>/dev/null
    ( echo running > "$disk/device/state"; echo 1 > "$disk/device/rescan" ) 2>/dev/null
    for p in "$disk" "$disk"/*/partition; do
      p=${p%/partition}
      case "$p" in *'/*') ;; *) blockdev --flushbufs "/dev/${p##*/}" 2>/dev/null ;; esac
    done
  fi
  # How often the kernel asks whether its card is there: as before the loan.
  [ -z "$disk" ] || [ "$often" = - ] || [ ! -e "$disk/events_poll_msecs" ] || ( echo "$often" > "$disk/events_poll_msecs" ) 2>/dev/null
done
# What was hidden from the desktop here is shown to it again, at once and not only when it is plugged in anew.
rules=; hidden=
for f in "$tree"/etc/udev/rules.d/90-hermod-storage.rules "$tree"/run/udev/rules.d/00-hermod-lent-*.rules; do
  [ -e "$f" ] || continue
  rules=yes
  set -f # each is a pattern, and is none for names of files
  for where in $(sed -n 's/^SUBSYSTEM=="block", DEVPATH=="\([^" ]*\)".*UDISKS_IGNORE.*/\1/p' "$f"); do
    set +f
    for d in "$tree"/sys/class/block/*; do
      at=$(readlink -f "$d") || continue
      # shellcheck disable=SC2254
      case "${at#"$(readlink -f "$tree/sys")"}" in $where) hidden="$hidden $d" ;; esac
    done
  done
  set +f
  away "$f"
done
[ -z "$rules" ] || udevadm control --reload 2>/dev/null || true
# shellcheck disable=SC2086
[ -z "$hidden" ] || udevadm trigger --action=change $hidden 2>/dev/null || true
# Where the helper did not come to its end, what is said is what is here still: all of it, or what still runs.
if [ -n "$devices_left" ]; then
  if [ -d "$tree/etc/hermod-devices" ]; then stays "all that was put here for devices"
  elif runs=$(systemctl list-units --plain --no-legend --all 'hermod-see-*' 'hermod-hear-*' 'hermod-try-*' 'hermod-watch-*' 'hermod-files-*' 'hermod-scan-*' 2>/dev/null); then
    [ -z "$runs" ] || stays "what works with a device here, and may still run ($(echo "$runs" | awk '{ printf("%s%s", NR > 1 ? " " : "", $1) }'))"
  else stays "what works with a device here, if any of it still runs: the system does not say"
  fi
fi
away "$tree/run/hermod-seats" "$tree/run/hermod-devices"
if [ -f "$tree/etc/udev/rules.d/90-hermod-borrowed.rules" ]; then away "$tree/etc/udev/rules.d/90-hermod-borrowed.rules"; udevadm control --reload 2>/dev/null || true; fi
systemctl disable --quiet --now hermod-keep.timer 2>/dev/null || true   # the copies of the machine's own folders, if root kept any
away "$tree/etc/systemd/system/hermod-keep.service" "$tree/etc/systemd/system/hermod-keep.timer" "$tree/root/.config/hermod/keep.json"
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
away "$tree/etc/systemd/system/hermod-page-cert.service" "$tree/etc/systemd/system/hermod-page-cert.timer"
[ ! -f "$tree/etc/systemd/system/hermod.service.d/space.conf" ] || echo "hermod: what people of the house kept on this machine stays: $(sed -n 's/^ReadWritePaths=-//p' "$tree/etc/systemd/system/hermod.service.d/space.conf")"
away "$tree/etc/systemd/system/hermod.service" "$tree/etc/systemd/system/hermod.service.d"
systemctl daemon-reload
systemctl reset-failed hermod.service 2>/dev/null || true
[ ! -f "$tree/opt/hermod/firewall.sh" ] || sh "$tree/opt/hermod/firewall.sh" remove || stays "all of its rules in the firewall"
[ "$(readlink "$tree/usr/local/bin/hermod" 2>/dev/null)" != /opt/hermod/bin/hermod ] || away "$tree/usr/local/bin/hermod"
# Also what the rooms once kept in the service's folder goes with it, and is not read.
away "$tree/opt/hermod" "$tree/opt/hermod.new" "$tree/opt/hermod.old" "$tree/opt/hermod.gone" "$tree/run/hermod-install" "$tree/etc/hermod" "$tree/var/lib/hermod" "$tree/run/hermod"
nobody id userdel "the user"
nobody "getent group" groupdel "the group"
if [ -n "$left" ]; then
  echo "hermod: taken off $(hostname), but this could not be removed: $left" >&2
  exit 1
fi
echo "hermod: gone from $(hostname)"
