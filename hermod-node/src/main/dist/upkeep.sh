#!/bin/sh
# What a machine does for itself when the house asks: ask its archives for news, bring packages up to date that are
# installed on it already, and start again. Nothing else, whatever it is asked.
#
# The hermod service has no right to do any of that, and gets none by this. This stands beside it. The system starts it
# as root for one request, behind a socket that only the service's group reaches, and only where somebody who runs the
# machine has said so:
#
#   upkeep.sh setup     the way in is opened: a socket, and this behind it. As root.
#   upkeep.sh remove    closed again, and nothing of it left. As root.
#   upkeep.sh serve     one request, which comes as one line. Started by the system, as root.
#
# A request is one of three lines:
#
#   news                         ask the archives what is new
#   upgrade <name> <name> ...    bring those packages up to date: each is a name and nothing else, and is installed
#   restart                      start the machine again
#
# It answers with one line: "ok", or "no: " and why. Nothing of a request is ever run, and nothing is handed on but
# names that were looked at one by one. Which packages, who may ask and when not are decided by the service, which
# asks; what this can do at most is what stands here:
#
#   - Only a package that is installed can be named. What its newer version needs that is not there yet comes with
#     it, from the archives that the machine uses already, as with any upgrade. Nothing is taken away, ever: an
#     upgrade that would need that is not made.
#   - One thing at a time. While packages are being changed nothing else is begun, and the machine is not started
#     again in the middle of it, whoever asks and however many ask.
#   - Of what is sent, one line is read, no longer than a request can be and for no longer than a moment. Nothing
#     that runs here ever reads what else was sent.
set -eu
PATH=/usr/sbin:/usr/bin:/sbin:/bin
LC_ALL=C
export PATH LC_ALL
no() { echo "hermod: $*" >&2; exit 1; }
[ "$(id -u)" = 0 ] || no "this needs root"
units=/etc/systemd/system

case "${1:-}" in
setup)
  [ -d /run/systemd/system ] || no "this machine has no systemd"
  command -v apt-get >/dev/null 2>&1 || no "this machine has no apt-get, and this knows no other way to bring one up to date"
  for needs in flock timeout head dpkg-query; do command -v $needs >/dev/null 2>&1 || no "this machine has no $needs, which this needs"; done
  getent group hermod >/dev/null 2>&1 || no "hermod is not installed here"
  cat > $units/hermod-upkeep.socket <<'UNIT'
[Unit]
Description=Hermod: the way by which the house asks this machine to bring itself up to date, or to start again

[Socket]
ListenStream=/run/hermod-upkeep.sock
SocketUser=root
SocketGroup=hermod
SocketMode=0660
Accept=yes
MaxConnections=2

[Install]
WantedBy=sockets.target
UNIT
  cat > $units/hermod-upkeep@.service <<'UNIT'
[Unit]
Description=Hermod: one thing that this machine does for itself when the house asks

[Service]
ExecStart=/bin/sh /opt/hermod/upkeep.sh serve
StandardInput=socket
StandardOutput=socket
StandardError=journal
UNIT
  chmod 644 $units/hermod-upkeep.socket $units/hermod-upkeep@.service
  systemctl daemon-reload
  systemctl enable --quiet --now hermod-upkeep.socket
  echo on
  ;;

remove)
  systemctl disable --quiet --now hermod-upkeep.socket 2>/dev/null || true
  rm -f $units/hermod-upkeep.socket $units/hermod-upkeep@.service /run/hermod-upkeep.sock /run/hermod-upkeep.lock
  systemctl daemon-reload 2>/dev/null || true
  echo off
  ;;

serve)
  # One line, and no more of it than a request can be, and not for longer than a moment. What else was sent is read by
  # nothing: from here on, whatever runs has nothing of the asker's to read.
  line=$(timeout 5 head -c 60001 | head -n 1) || line=
  exec </dev/null
  [ "${#line}" -le 60000 ] || { echo "no: that is too long"; exit 0; }
  set -f          # nothing in the line becomes the name of a file
  # shellcheck disable=SC2086
  set -- $line    # words, at spaces: no word is ever run
  what=${1:-}
  [ $# -eq 0 ] || shift
  case "$what" in
    news|upgrade|restart) ;;
    *) echo "no: this does three things, and that is none of them"; exit 0 ;;
  esac
  # One thing at a time, whoever asks: a machine is not started again while its packages are being changed. What is
  # started from here does not hold this, so that nothing a package leaves running keeps the machine from the next request.
  exec 9>/run/hermod-upkeep.lock
  flock -n 9 || { echo "no: it is busy with what it was asked before"; exit 0; }
  case "$what" in
  news)
    [ $# -eq 0 ] || { echo "no: nothing goes with that"; exit 0; }
    if apt-get -q update >/dev/null 2>&1 9>&-; then echo ok; else echo "no: the archives could not be asked"; fi
    ;;
  upgrade)
    [ $# -ge 1 ] && [ $# -le 500 ] || { echo "no: say which packages, 500 at most"; exit 0; }
    for name in "$@"; do
      # A name of a package: small letters, digits, and . + - after the first. Nothing that apt-get would read as anything
      # else; and not a minus at its end, which apt-get reads as "take this one away".
      case "$name" in
        [a-z0-9]*) ;;
        *) echo "no: that is not the name of a package"; exit 0 ;;
      esac
      case "$name" in
        *[!a-z0-9.+-]*|*-) echo "no: that is not the name of a package"; exit 0 ;;
      esac
      [ "${#name}" -ge 2 ] && [ "${#name}" -le 120 ] || { echo "no: that is not the name of a package"; exit 0; }
      # Installed already, and not held as it is: nothing is put on a machine by naming it.
      state=$(dpkg-query -W -f='${db:Status-Abbrev}' "$name" 2>/dev/null 9>&- | cut -c1-2) || state=
      [ "$state" = ii ] || { echo "no: $name is not installed here, and only what is installed can be named"; exit 0; }
    done
    if DEBIAN_FRONTEND=noninteractive NEEDRESTART_MODE=l apt-get -y -q --no-remove -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold install --only-upgrade "$@" >/dev/null 2>&1 9>&-
    then echo ok
    else echo "no: they could not be brought up to date; what the machine says of it is in its own log"
    fi
    ;;
  restart)
    [ $# -eq 0 ] || { echo "no: nothing goes with that"; exit 0; }
    echo ok
    systemctl --no-block reboot 9>&-
    ;;
  esac
  ;;

*)
  no "setup, remove or serve"
  ;;
esac
