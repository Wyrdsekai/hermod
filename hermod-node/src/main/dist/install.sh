#!/bin/sh
# Puts hermod on this machine, or a newer one in the place of an older. 'hermod install' copies it here and runs it as
# root: sh install.sh <the directory it was copied to> [processors it may run on, such as 0-3]
#
# What it makes: /opt/hermod, /etc/hermod, /var/lib/hermod, the user hermod, the service hermod, and the command
# /usr/local/bin/hermod. Nothing else is changed. uninstall.sh takes all of it away.
set -eu
# Everything that came is kept, the parts for the other kinds of machine too: a machine that was installed installs
# another in its turn, of any kind. 'sh install.sh kept <from> <to>' does only this, for the test that holds it so.
kept() { cp -R "$1/bin" "$1/lib" "$1"/*.sh "$1"/*.ps1 "$1"/*.conf "$1/hermod.service" "$2/"; }
if [ "$1" = kept ]; then kept "$2" "$3"; exit 0; fi
from=$1
[ "$(uname -s)" != Darwin ] || exec sh "$from/install-mac.sh" "$from"
cores=${2:-}

say() { echo "hermod: $*"; }
no() { echo "hermod: $*" >&2; exit 1; }

[ "$(id -u)" = 0 ] || no "this needs root"
[ -d /run/systemd/system ] || no "this machine has no systemd"
ls "$from"/lib/hermod-core-*.jar >/dev/null 2>&1 || no "there is no hermod in $from"

# What is here already and is not ours is left alone, and then nothing is begun.
if [ ! -d /opt/hermod ]; then
  for f in /etc/hermod /var/lib/hermod /etc/systemd/system/hermod.service; do
    [ ! -e "$f" ] || no "there is a $f that this did not make"
  done
  ! id hermod >/dev/null 2>&1 || no "there is a user 'hermod' that this did not make"
fi
if [ -e /usr/local/bin/hermod ] && [ "$(readlink /usr/local/bin/hermod)" != /opt/hermod/bin/hermod ]; then
  no "there is another /usr/local/bin/hermod"
fi

rm -rf /opt/hermod.new
mkdir -m 755 /opt/hermod.new
kept "$from" /opt/hermod.new
if [ -f "$from/nats-server" ]; then cp "$from/nats-server" /opt/hermod.new/
elif [ -f /opt/hermod/nats-server ]; then cp /opt/hermod/nats-server /opt/hermod.new/; fi
if [ -f "$from/restic" ]; then cp "$from/restic" /opt/hermod.new/
elif [ -f /opt/hermod/restic ]; then cp /opt/hermod/restic /opt/hermod.new/; fi
if [ -f "$from/syncthing" ]; then cp "$from/syncthing" /opt/hermod.new/
elif [ -f /opt/hermod/syncthing ]; then cp /opt/hermod/syncthing /opt/hermod.new/; fi
chown -R root:root /opt/hermod.new
chmod -R u=rwX,go=rX /opt/hermod.new
[ ! -f /opt/hermod.new/restic ] || chmod 755 /opt/hermod.new/restic
[ ! -f /opt/hermod.new/syncthing ] || chmod 755 /opt/hermod.new/syncthing
[ ! -f /opt/hermod.new/nats-server ] || chmod 755 /opt/hermod.new/nats-server
[ ! -f /opt/hermod.new/nats-server ] || /opt/hermod.new/nats-server --version >/dev/null || { rm -rf /opt/hermod.new; no "this nats-server does not run on this machine"; }

id hermod >/dev/null 2>&1 || useradd --system --user-group --no-create-home --home-dir /var/lib/hermod --shell /usr/sbin/nologin hermod
install -d -o hermod -g hermod -m 750 /etc/hermod
install -d -o hermod -g hermod -m 700 /var/lib/hermod

systemctl stop hermod.service 2>/dev/null || true
rm -rf /opt/hermod.old
[ ! -d /opt/hermod ] || mv /opt/hermod /opt/hermod.old
mv /opt/hermod.new /opt/hermod
rm -rf /opt/hermod.old
ln -sfn /opt/hermod/bin/hermod /usr/local/bin/hermod
install -m 644 /opt/hermod/hermod.service /etc/systemd/system/hermod.service
if [ -n "$cores" ]; then
  install -d -m 755 /etc/systemd/system/hermod.service.d
  printf '[Service]\nCPUAffinity=%s\n' "$cores" > /etc/systemd/system/hermod.service.d/cores.conf
fi
systemctl daemon-reload
systemctl enable --quiet hermod.service
systemctl start hermod.service

i=0
while [ ! -S /run/hermod/hermod.sock ]; do
  i=$((i + 1))
  [ $i -le 60 ] || { journalctl -u hermod.service -n 20 --no-pager >&2 || true; no "the service does not start"; }
  sleep 0.5
done
# A camera or a microphone that this machine lends is lent only where it was tried, with this Hermod, that what sends from it is
# closed off. That is tried now, so that the first loan does not wait for it; where it is not, that loan has it tried.
if [ -d /etc/hermod-devices ]; then sh /opt/hermod/devices.sh try 2>&1 | grep '^hermod: ' || true; fi
say "runs on $(hostname)"
