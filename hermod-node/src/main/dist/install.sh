#!/bin/sh
# Puts hermod on this machine, or a newer one in the place of an older. 'hermod install' copies it here and runs it as
# root: sh install.sh <the directory it was copied to> [processors it may run on, such as 0-3]
#
# What it makes: /opt/hermod, /etc/hermod, /var/lib/hermod, the user hermod, the service hermod, and the command
# /usr/local/bin/hermod. Nothing else is changed. uninstall.sh takes all of it away.
#
# Two rules, which install-mac.sh and install.ps1 hold too:
#
#   At every moment there is one folder on the machine that is known to have answered, and no step deletes it or takes it
#   for the unproven one. While /opt/hermod.old is there, that is the one, and /opt/hermod is not proven, whoever left them
#   so. Otherwise it is /opt/hermod. The newer one is made beside it, in /opt/hermod.new, and what is to be deleted is first
#   moved to /opt/hermod.gone.
#
#   Once the older hermod is stopped, the exchange and the way back run to their end on this machine, whatever becomes of the
#   connection that began them. So they are not run by this script as it was started, but by the system, as a service that
#   runs once; this only waits for it, and says what it said. If nobody waits any more, what it said is kept for the next.
#
# Before that nothing is changed: the newer one is made whole, and tried on what this machine keeps, while the older one runs.
#
# And whatever is asked of a hermod, or of what it runs on, has an end by the clock, which is kept here and not by the one that is asked.
#
# On a Mac sudo keeps the PATH of whoever typed it, and on it can be folders that are not root's.
[ "$(/usr/bin/uname -s 2>/dev/null)" != Darwin ] || { PATH=/usr/bin:/bin:/usr/sbin:/sbin; export PATH; }
set -eu
# For a test, the machine's files can be a made-up tree and the service's account another, where this runs as a pretend
# root in a space of its own (unshare -r). As the machine's own root they cannot, whatever its environment says.
{ read -r a b c < /proc/self/uid_map; } 2>/dev/null && [ "$a $b $c" != "0 0 4294967295" ] || unset HERMOD_TREE HERMOD_ACCOUNT HERMOD_PATIENCE
tree=${HERMOD_TREE:-}
account=${HERMOD_ACCOUNT:-hermod}
say() { echo "hermod: $*"; }
no() { echo "hermod: $*" >&2; exit 1; }

# Everything that came is kept, the parts for the other kinds of machine too: a machine that was installed installs
# another in its turn, of any kind. 'sh install.sh kept <from> <to>' does only this, for the test that holds it so.
# hermod as one native program comes without lib and without the parts for other kinds, and with its licenses.
# What a Linux machine needs is asked for by its name: a part that is missing ends this before anything is changed.
needs="bin/hermod install.sh uninstall.sh firewall.sh space.sh page-cert.sh rooms.sh upkeep.sh devices.sh carry.sh lent.pl show-keys.conf hermod.service"
kept() {
  for f in $needs; do [ -f "$1/$f" ] || no "what came is not whole: $f is missing"; done
  if [ -d "$1/lib" ]; then cp -R "$1/lib" "$1"/*.ps1 "$1"/*.txt "$2/"; else cp -R "$1/licenses" "$2/"; fi
  cp -R "$1/bin" "$1"/*.sh "$1"/*.pl "$1"/*.conf "$1/hermod.service" "$2/"
  [ ! -f "$1/made-from" ] || cp "$1/made-from" "$2/"
}
if [ "$1" = kept ]; then kept "$2" "$3"; exit 0; fi

now=$tree/opt/hermod new=$tree/opt/hermod.new old=$tree/opt/hermod.old gone=$tree/opt/hermod.gone
units=$tree/etc/systemd/system
run=$tree/run/hermod-install

# A command, and an end to it after so many seconds, whatever it does: within <seconds> <command> ...
# It is a group of its own, and the end is that of the whole group: what it had started would hold the connection open.
asked=
within() {
  most=$1; shift
  setsid "$@" 8>&- 9>&- & asked=$! # neither has the locks below: what outlives this must not hold them
  # In small steps, so that nothing of the watcher is left when it is ended: a service of the system is over only when all of it is.
  ( steps=$((most * 5)); while [ $steps -gt 0 ]; do sleep 0.2; steps=$((steps - 1)); done; kill -9 "-$asked" || kill -9 $asked ) >/dev/null 2>&1 </dev/null 8>&- 9>&- & watch=$!
  ended=0; wait $asked || ended=$?
  asked=
  kill -9 $watch 2>/dev/null || true # what this is run by may ignore every other signal, and so would the watcher
  wait $watch 2>/dev/null || true
  return $ended
}
# It said why not, unless its time was up.
has_none() { [ "$1" -lt 128 ] || no "what hermod is to run on did not answer in time, and nothing was changed"; exit 1; }
# Whether the service is there and answers, within a minute by the clock. That it answers says that it has read what this
# machine keeps and is in the house. What it says besides, 'hermod ready' is asked for.
patience=${HERMOD_PATIENCE:-60}
answers() {
  until=$(($(date +%s) + patience))
  while :; do
    left=$((until - $(date +%s)))
    [ $left -gt 0 ] || return 1
    if [ -S "$tree/run/hermod/hermod.sock" ] && within $left "$now/bin/hermod" status --end-after $left >/dev/null 2>&1; then return 0; fi
    sleep 0.5
  done
}

# ── what the system runs, and nothing else ends ──

# Something that is not wanted any more: out of the way in one step, and then deleted.
drop() {
  rm -rf "${gone:?}"
  [ ! -e "$1" ] || { mv "$1" "${gone:?}" && rm -rf "${gone:?}"; }
}
# The unit as it is now, kept with the hermod that it belongs to.
units_kept() {
  rm -f "$now/unit.before" "$now/cores.before"
  [ ! -f "$units/hermod.service" ] || { cp -p "$units/hermod.service" "$now/unit.part" && mv "$now/unit.part" "$now/unit.before"; } || return 1
  if [ -f "$units/hermod.service.d/cores.conf" ]; then cp -p "$units/hermod.service.d/cores.conf" "$now/cores.before"; else : > "$now/cores.before"; fi
}
units_back() {
  if [ -s "$now/cores.before" ]; then install -d -m 755 "$units/hermod.service.d"; cp -p "$now/cores.before" "$units/hermod.service.d/cores.conf"
  elif [ -f "$now/cores.before" ]; then rm -f "$units/hermod.service.d/cores.conf"; rmdir "$units/hermod.service.d" 2>/dev/null; fi
  [ ! -f "$now/unit.before" ] || cp -p "$now/unit.before" "$units/hermod.service"
  rm -f "$now/unit.before" "$now/cores.before"
  systemctl daemon-reload
}
# The older one in its place again, with its unit as it was, and started. The other is out of the way before, and deleted last.
back() { # back <why>
  systemctl stop hermod.service 2>/dev/null
  rm -rf "${gone:?}"
  [ ! -e "$now" ] || mv "$now" "${gone:?}"
  [ -e "$now" ] || mv "$old" "$now"
  if [ -d "$old" ] || [ ! -d "$now" ]; then
    echo "hermod: $1, and the one that was here before could not be put back in its place. It is whole, in /opt/hermod.old, and the same install once more puts it back"
    return
  fi
  units_back
  systemctl start hermod.service
  if answers; then echo "hermod: $1. The one that was here before is back in its place, and runs again"
  else echo "hermod: $1. The one that was here before is back in its place, and does not answer either: journalctl -u hermod.service"; fi
  rm -rf "${gone:?}"
}
# What an install left that was cut off by the power, or by something as strong.
settle() {
  if [ -d "$old" ]; then
    if [ -d "$now" ] && systemctl is-active --quiet hermod.service && answers; then
      echo "hermod: an install before this one was cut off. The hermod that it put here answers, and stays"
      drop "$old"
    else back "an install before this one was cut off before its hermod had answered"; fi
  elif [ -f "$now/unit.before" ]; then units_back; fi
}
# /opt/hermod is there first, so that whatever comes after it is known to be ours.
forward() {
  mv "$new" "$now" || return 1
  id "$account" >/dev/null 2>&1 || useradd --system --user-group --no-create-home --home-dir /var/lib/hermod --shell /usr/sbin/nologin hermod || return 1
  install -d -o "$account" -g "$account" -m 750 "$tree/etc/hermod" || return 1
  install -d -o "$account" -g "$account" -m 700 "$tree/var/lib/hermod" || return 1
  ln -sfn /opt/hermod/bin/hermod "$tree/usr/local/bin/hermod" || return 1
  install -m 644 "$now/hermod.service" "$units/hermod.service" || return 1
  if [ -n "$1" ]; then
    install -d -m 755 "$units/hermod.service.d" || return 1
    printf '[Service]\nCPUAffinity=%s\n' "$1" > "$units/hermod.service.d/cores.conf" || return 1
  fi
  systemctl daemon-reload
  systemctl enable --quiet hermod.service || return 1
  systemctl start hermod.service
  answers
}
exchange() { # exchange [processors]
  if [ -e "$old" ] || [ ! -d "$new" ]; then echo "hermod: something else was at work here, and nothing was changed"; return 1; fi
  if [ -d "$now" ]; then
    units_kept || { rm -f "$now/unit.before" "$now/cores.before"; echo "hermod: its unit could not be kept, and nothing was changed"; return 1; }
    systemctl stop hermod.service 2>/dev/null
    mv "$now" "$old" || { units_back; systemctl start hermod.service; echo "hermod: the hermod that is here could not be moved aside, and was started again"; return 1; }
  fi
  if forward "${1:-}"; then
    drop "$old"
    not=$(within $((patience / 4 + 5)) "$now/bin/hermod" ready --end-after 15 2>/dev/null) || not=
    [ -z "$not" ] || echo "hermod: it answers, and this does not work yet: $not. Why: journalctl -u hermod.service"
    echo "hermod: runs on $(hostname)"
    return 0
  fi
  journalctl -u hermod.service -n 20 --no-pager
  [ -d "$old" ] || { echo "hermod: the service does not start"; return 1; }
  back "the new hermod does not start on this machine"
  return 1
}
case "$1" in
exchange|settle)
  set +e
  trap '' HUP INT TERM PIPE
  cd / || exit 1
  exec >"$run/said" 2>&1 </dev/null
  exec 8>"$run/at-work"
  code=1
  if flock -n 8; then "$@"; code=$?; else echo "hermod: another install of this machine is going on"; fi
  echo $code > "$run/ended.part"
  exec 8>&-
  mv "$run/ended.part" "$run/ended"
  exit 0
  ;;
esac

# ── what was started ──

from=$1
case "$from" in /*) ;; *) from=$PWD/$from ;; esac
[ "$(uname -s)" != Darwin ] || exec /bin/sh "$from/install-mac.sh" "$from"
cores=${2:-}
cd /

[ "$(id -u)" = 0 ] || no "this needs root"
[ -d "$tree/run/systemd/system" ] || no "this machine has no systemd"
if [ -d "$from/lib" ]; then ls "$from"/lib/hermod-core-* >/dev/null 2>&1; else [ -f "$from/bin/hermod" ]; fi || no "there is no hermod in $from"

# One install at a time. What the system still runs of an earlier one counts, also when nobody waits for it any more.
# shellcheck disable=SC3067 # every sh that this runs under has it
mkdir -m 700 "$run" 2>/dev/null || [ -O "$run" ] || no "there is a /run/hermod-install that is not root's"
exec 9>"$run/lock"
flock -n 9 || no "another install of this machine is going on. This one has touched nothing"
exec 8>"$run/at-work"
flock -n 8 || no "an install of this machine is still being finished, though nobody waits for it any more. This one has touched nothing: try again in two minutes"
exec 8>&-
if [ -f "$run/ended" ]; then
  # It is kept until whoever began that install has said that they heard it ('hermod install' does). That it was written to a
  # connection says nothing: the other end may have been gone, and nobody notices for minutes.
  say "the install before this one lost its connection, and this machine finished it by itself. It ended so: $(tail -n 1 "$run/said" | sed 's/^hermod: //')"
  echo "$from" > "$run/of" # and now it is this one's to say so
fi

# Has the system do something, waits until it is done, and says what it said: apart <exchange or settle> [words]
going=
apart() {
  rm -f "$run/said" "$run/ended"
  echo "$from" > "$run/of"
  cp "$from/install.sh" "$run/install.sh" || no "it could not be copied to /run, and nothing was changed"
  systemctl reset-failed hermod-install.service 2>/dev/null || true
  going=yes
  # The system may be shut down meanwhile: it does not wait long for this, and the next install sets right what was left.
  # The one before may have ended this moment, and the system not have put it away yet.
  i=0
  until systemd-run --quiet --collect --unit=hermod-install --property=TimeoutStopSec=10 /bin/sh "$run/install.sh" "$@" 9>&- 2>"$run/why"; do
    i=$((i + 1))
    [ $i -lt 40 ] || { going=; no "the system does not do that for this, and nothing was changed: $(tail -n 1 "$run/why")"; }
    sleep 0.5
  done
  while [ ! -f "$run/ended" ]; do
    if ! systemctl is-active --quiet hermod-install.service; then
      sleep 1
      [ -f "$run/ended" ] || { going=; no "it was ended in the middle. The same install once more sets it right"; }
    fi
    sleep 0.2
  done
  going=
  code=$(cat "$run/ended")
  if [ "$code" = 0 ]; then cat "$run/said"; else cat "$run/said" >&2; fi
  return "$code"
}
over() {
  code=$?
  trap '' HUP INT TERM PIPE
  trap - EXIT
  [ -z "$asked" ] || kill -9 "-$asked" 2>/dev/null || true
  if [ -n "$going" ]; then echo "hermod: this machine goes on with it by itself. The same install once more says what became of it" >&2 2>/dev/null || true
  else rm -rf "${new:?}"; fi
  exit $code
}
trap over EXIT
trap 'exit 1' HUP INT TERM PIPE

if [ -e "$old" ] || [ -f "$now/unit.before" ]; then apart settle || exit 1; fi

# What is here already and is not ours is left alone, and then nothing is begun.
if [ ! -d "$now" ]; then
  for f in /etc/hermod /var/lib/hermod /etc/systemd/system/hermod.service; do
    [ ! -e "$tree$f" ] || no "there is a $f that this did not make"
  done
  ! id "$account" >/dev/null 2>&1 || [ -n "$tree" ] || no "there is a user 'hermod' that this did not make"
fi
if [ -e "$tree/usr/local/bin/hermod" ] && [ "$(readlink "$tree/usr/local/bin/hermod")" != /opt/hermod/bin/hermod ]; then
  no "there is another /usr/local/bin/hermod"
fi

rm -rf "${new:?}" "${gone:?}"
mkdir -m 755 "$new"
kept "$from" "$new"
if [ -d "$from/lib" ]; then
  within $((patience * 3)) sh "$from/runtime.sh" "$from" "$now" "$new" || has_none $?
else
  # Of the hermod that was here before nothing is carried over but the programs of others, below.
  chmod 755 "$new/bin/hermod"
  within 60 "$new/bin/hermod" help >/dev/null 2>&1 || no "the native program does not run on this machine. The same command with --java in the place of --native installs the other kind"
fi
for f in nats-server restic syncthing; do
  if [ -f "$from/$f" ]; then cp "$from/$f" "$new/"
  elif [ -f "$now/$f" ]; then cp "$now/$f" "$new/"; fi
done
chown -R root:root "$new"
chmod -R u=rwX,go=rX "$new"
for f in nats-server restic syncthing; do [ ! -f "$new/$f" ] || chmod 755 "$new/$f"; done
[ ! -f "$new/nats-server" ] || within 60 "$new/nats-server" --version >/dev/null || no "this nats-server does not run on this machine"

# Whether it can read what is kept here: the settings, the keys, the house. As the service's account, which it will be,
# while the older one runs. It only reads.
if [ -d "$now" ] && [ -d "$tree/var/lib/hermod" ]; then
  within $((patience + 5)) setpriv --reuid="$account" --regid="$account" --clear-groups --no-new-privs -- "$new/bin/hermod" can-read --end-after "$patience" >"$run/why" 2>&1 \
    || no "the new hermod cannot read what this machine keeps, so nothing was changed, and the one that is here goes on: $(tail -n 1 "$run/why" | sed 's/^hermod: //')"
fi

apart exchange "$cores" || exit 1

# A camera or a microphone that this machine lends is lent only where it was tried, with this Hermod, that what sends from it is
# closed off. That is tried now, so that the first loan does not wait for it; where it is not, that loan has it tried.
if [ -d "$tree/etc/hermod-devices" ]; then within $((patience * 3)) sh "$now/devices.sh" try 2>&1 | grep '^hermod: ' || true; fi
