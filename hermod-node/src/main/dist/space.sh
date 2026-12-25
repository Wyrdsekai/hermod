#!/bin/sh
# Sets a folder aside on a disk of this machine, for the space that it lends, and lets the service write there and nowhere
# else. 'hermod space' runs it as root: sh space.sh <a folder that is there> [folders]. It prints the new folder.
# With 'folders' the service may take more memory, for the Syncthing that runs under it: measured, that one took 214 MB
# while 60,000 files came.
#
# Root makes <folder>/hermod-space and gives it to the service, and the system lets the service write there by that name,
# which it follows anew each time the service starts. So the folder, and every folder above it, must be one that nobody
# but root can change: or somebody else could put a link where the space is to be, or in the place of a folder on the
# way to it, and root would give the service whatever the link leads to, such as the folder of the system's units.
# On a Mac sudo keeps the PATH of whoever typed it, and on it can be folders that are not root's.
[ "$(/usr/bin/uname -s 2>/dev/null)" != Darwin ] || { PATH=/usr/bin:/bin:/usr/sbin:/sbin; export PATH; }
set -eu
in=${1:-}
no() { echo "hermod: $*" >&2; exit 1; }
# For a test, the machine's files can be a made-up tree and the service's account another, where this runs as a pretend
# root in a space of its own (unshare -r). As the machine's own root they cannot, whatever its environment says.
{ read -r a b c < /proc/self/uid_map; } 2>/dev/null && [ "$a $b $c" != "0 0 4294967295" ] || unset HERMOD_TREE HERMOD_ACCOUNT
tree=${HERMOD_TREE:-}
user=hermod; [ "$(uname -s)" != Darwin ] || user=_hermod
user=${HERMOD_ACCOUNT:-$user}
[ "$(id -u)" = 0 ] || no "this needs root"
case "$in" in /*) ;; *) no "say the whole path of the folder, such as /mnt/pool" ;; esac
nl='
'
case "$in" in *'"'*|*\\*|*%*|*"$nl"*) no "the name of the folder has a quote, a backslash, a % or a new line in it: take another" ;; esac
[ -d "$in" ] || no "there is no folder $in on $(hostname): make it there first"
real=$(cd "$in" && pwd -P) || no "the folder $in cannot be looked at"
[ "$real" = "$in" ] || no "$in leads to $real: say that one"

root_alone() { # whether a file or a directory is root's alone: root's, no link, and nobody else may write it
  [ -e "$1" ] && [ ! -L "$1" ] || return 1
  um=$(stat -c '%u %a' "$1" 2>/dev/null || stat -f '%u %Lp' "$1") || return 1
  [ "${um%% *}" = 0 ] || return 1
  # The last two digits are what its group and everybody else may: none of them may write.
  m=${um#* }; g=${m%?}; g=${g#"${g%?}"}; e=${m#"${m%?}"}
  case "$g$e" in *[2367]*) return 1 ;; esac
}

case "${real#"$tree"}" in /home|/home/*|/root|/root/*|/run/user/*|/Users|/Users/*) no "that is somebody's home, and the service sees none of those: take a folder on a disk" ;; esac
for own in /etc/hermod /var/lib/hermod /var/lib/hermod-run /run/hermod /private/etc/hermod /private/var/lib/hermod /private/var/lib/hermod-run; do
  case "${real#"$tree"}/" in "$own"/*) no "$in is in the service's own folder: take a folder on a disk" ;; esac
done
d=$real
while :; do
  root_alone "$d" || no "$d can be changed by others than root, and the space is set aside only where nobody but root can change anything on the way to it"
  [ "$d" != "${tree:-/}" ] && [ "$d" != / ] || break
  d=$(dirname "$d")
done
dir=$real/hermod-space
[ ! -L "$dir" ] || no "$dir is a link, and the space is not set aside through one: take it away first"
[ -e "$dir" ] || mkdir -m 700 "$dir"
[ -d "$dir" ] && [ ! -L "$dir" ] || no "$dir is there, and is no folder"
# A network disk may not let root give a folder away; then it has to be writable by itself.
chown -h "$user" "$dir" 2>/dev/null && chmod 700 "$dir" || true
if [ -d "$tree/run/systemd/system" ]; then
  install -d -m 755 "$tree/etc/systemd/system/hermod.service.d"
  printf '[Service]\nReadWritePaths=-"%s"\n' "$dir" > "$tree/etc/systemd/system/hermod.service.d/space.conf"
  if [ "${2:-}" = folders ]; then printf '[Service]\nMemoryMax=1G\nTasksMax=800\n' > "$tree/etc/systemd/system/hermod.service.d/folders.conf"
  else rm -f "$tree/etc/systemd/system/hermod.service.d/folders.conf"; fi
  systemctl daemon-reload
  systemctl restart hermod.service
  i=0
  while [ ! -S "$tree/run/hermod/hermod.sock" ] || ! hermod status >/dev/null 2>&1; do
    i=$((i + 1)); [ $i -le 60 ] || no "the service does not start again"; sleep 0.5
  done
fi
echo "$dir"
