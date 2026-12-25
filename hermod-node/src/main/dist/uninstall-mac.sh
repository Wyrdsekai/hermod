#!/bin/sh
# uninstall.sh for a Mac, which runs it, after it has looked whether the key of the house is here. Run as root.
# 'sh uninstall-mac.sh stop' does only the first part, for install-mac.sh: it ends the service, and waits until it has ended.
#
# What fails here does not stop it (there is no 'set -e'): it takes away everything else that it can, and says at the
# end what it could not.
# What runs here is root. sudo on a Mac keeps the PATH of whoever typed it, and on it can be folders that are not root's: so
# only the system's own folders are looked in, and each program is named by its whole path in them.
PATH=/usr/bin:/bin:/usr/sbin:/sbin
export PATH
set -u
# For a test, the machine's files can be a made-up tree, where this runs as a pretend root in a space of its own
# (unshare -r, on Linux). As the machine's own root they cannot, whatever its environment says.
{ read -r a b c < /proc/self/uid_map; } 2>/dev/null && [ "$a $b $c" != "0 0 4294967295" ] || unset HERMOD_TREE HERMOD_PATIENCE HERMOD_TOOLS
tree=${HERMOD_TREE:-}
x=${HERMOD_TOOLS:-} # and the programs of the system those of a folder
name=org.wyrdsekai.hermod
# The service, and the job that makes the machine's own daily copies. A newer version leaves that one as it is.
jobs="$name $name.keep"
[ "${1:-}" != stop ] || jobs=$name

# The processes that are the service's or the daily copy's: those that launchd names, and those of the service's account.
# macOS runs small helpers of its own under any account; those are not ours, and do not end with it.
running() {
  for job in $jobs; do "$x"/bin/launchctl print "system/$job" 2>/dev/null | "$x"/usr/bin/sed -n 's/^[[:space:]]*pid = \([0-9][0-9]*\)$/\1/p'; done
  uid=$("$x"/usr/bin/id -u _hermod 2>/dev/null) || return 0
  "$x"/bin/ps -axo pid=,uid=,command= 2>/dev/null | "$x"/usr/bin/awk -v u="$uid" '$2 == u && $3 !~ "^/(System|usr/libexec|usr/sbin)/" { print $1 }'
}
# launchctl comes back before the service has ended, and what the service writes on its way down would be in the way of
# what is done next. launchd itself ends by force what has not ended after twenty seconds, so this waits a little longer.
stop() {
  for job in $jobs; do "$x"/bin/launchctl bootout "system/$job" 2>/dev/null; done
  i=0
  while [ -n "$(running)" ]; do
    i=$((i + 1))
    if [ $i -gt $((${HERMOD_PATIENCE:-30} * 2)) ]; then
      echo "hermod: the service did not end within ${HERMOD_PATIENCE:-30} seconds, and is ended by force" >&2
      for job in $jobs; do "$x"/bin/launchctl bootout "system/$job" 2>/dev/null; done
      for p in $(running); do kill -9 "$p" 2>/dev/null; done
      "$x"/bin/sleep 1
      [ -z "$(running)" ] || echo "hermod: it still runs, as process $(running | "$x"/usr/bin/sort -u | "$x"/usr/bin/tr '\n' ' ')" >&2
      break
    fi
    "$x"/bin/sleep 0.5
  done
}
if [ "${1:-}" = stop ]; then stop; exit 0; fi

left=
stays() { left="$left${left:+, }$1"; }
# Takes each of these away. One that does not go is tried again for a moment: something may just have been written there.
away() {
  for f in "$@"; do
    i=0
    while [ -e "$f" ] || [ -L "$f" ]; do
      "$x"/bin/rm -rf "$f" 2>/dev/null
      [ -e "$f" ] || [ -L "$f" ] || break
      i=$((i + 1))
      if [ $i -ge 6 ]; then stays "${f#"$tree"}"; break; fi
      "$x"/bin/sleep 0.5
    done
  done
}
# The same for the account and its group: nobody <Users or Groups> <what it is called when it stays>
nobody() {
  i=0
  while "$x"/usr/bin/dscl . -read "/$1/_hermod" >/dev/null 2>&1; do
    if [ $i -ge 6 ]; then stays "$2"; break; fi
    [ $i = 0 ] || "$x"/bin/sleep 0.5
    "$x"/usr/bin/dscl . -delete "/$1/_hermod" 2>/dev/null
    i=$((i + 1))
  done
}

# What plays or shows here for another machine is ended, and what was put here to lend and borrow goes, with what Homebrew brought
# for it: afterwards nothing here would know what that was.
if [ -d "$tree/etc/hermod-devices" ] || [ -e "$tree/Library/LaunchDaemons/$name.devices.plist" ] || [ -d "$tree/var/lib/hermod-seats" ]; then
  if [ -f "$tree/opt/hermod/devices-mac.pl" ]; then
    "$x"/usr/bin/perl "$tree/opt/hermod/devices-mac.pl" remove </dev/null >/dev/null || { echo "hermod: what was put here to lend and borrow devices could not all be taken away" >&2; stays "all that was put here for devices"; }
  fi
  "$x"/bin/launchctl bootout "system/$name.devices" 2>/dev/null || true # also where the helper itself is gone already
fi
stop
away "$tree/Library/LaunchDaemons/$name.devices.plist" "$tree/var/run/hermod-devices.sock"
# Where Homebrew keeps what it brought, because something else has come to need it, what that is stays written down.
if [ -s "$tree/etc/hermod-devices/.packages" ]; then echo "hermod: what Homebrew brought for Hermod stays, and is written down in /etc/hermod-devices/.packages"; else away "$tree/etc/hermod-devices"; fi
away "$tree/var/lib/hermod-seats"
away "$tree/Library/LaunchDaemons/$name.keep.plist" "$tree/var/root/.config/hermod/keep.json"
# The key that locks those copies stays: they are whoever runs this machine's, and without it nobody could read them again.
[ ! -f "$tree/var/root/.config/hermod/keep.key" ] || echo "hermod: the key of this machine's own copies stays, in /var/root/.config/hermod/keep.key: without it they cannot be read"
# And each person's own: the agent in their account that makes their copies once a day, and what it keeps to. Left
# there it would run every day and fail. Their folders and their copies are not touched. What is in their home is taken
# out by their own account: root follows nothing that they put there. A home that is root's or the system's, such as the
# shared one that anybody may write, is nobody's to be cleaned up.
# shellcheck disable=SC2016
own='cd / && h=$1 && /bin/rm -f "$h/Library/LaunchAgents/$2.keep.plist" "$h/.config/hermod/keep.json"; for d in .config/hermod .config; do /bin/rmdir "$h/$d" 2>/dev/null || true; done'
for home in "$tree"/Users/*; do
  [ -e "$home/Library/LaunchAgents/$name.keep.plist" ] || [ -e "$home/.config/hermod/keep.json" ] || continue
  uid=$("$x"/usr/bin/stat -f %u "$home" 2>/dev/null || echo "")
  case "$uid" in ""|*[!0-9]*) continue ;; esac
  [ "$uid" -ge 500 ] || continue
  "$x"/bin/launchctl bootout "gui/$uid/$name.keep" 2>/dev/null || true
  "$x"/usr/bin/sudo -u "#$uid" /bin/sh -c "$own" sh "$home" "$name" </dev/null || true
done
away "$tree/Library/LaunchDaemons/$name.plist" "$tree/etc/newsyslog.d/hermod.conf" "$tree/var/log/hermod.log" "$tree"/var/log/hermod.log.*
[ "$("$x"/usr/bin/readlink "$tree/usr/local/bin/hermod" 2>/dev/null)" != /opt/hermod/bin/hermod ] || away "$tree/usr/local/bin/hermod"
away "$tree/opt/hermod" "$tree/opt/hermod.new" "$tree/opt/hermod.old" "$tree/opt/hermod.gone" "$tree/var/run/hermod-install" "$tree/etc/hermod" "$tree/var/lib/hermod" "$tree/var/lib/hermod-run"
nobody Users "the user _hermod"
nobody Groups "the group _hermod"
if [ -n "$left" ]; then
  echo "hermod: taken off $("$x"/bin/hostname -s), but this could not be removed: $left" >&2
  exit 1
fi
echo "hermod: gone from $("$x"/bin/hostname -s)"
