#!/bin/sh
# install.sh for a Mac, which runs it: sh install.sh <the directory it was copied to>
#
# What it makes: /opt/hermod, /etc/hermod, /var/lib/hermod, /var/lib/hermod-run, the user and group _hermod, the service
# org.wyrdsekai.hermod, its log /var/log/hermod.log with a rule that keeps that small, and the command
# /usr/local/bin/hermod. Nothing else is changed. uninstall.sh takes all of it away.
set -eu
# Everything that came is kept, as in install.sh, and 'sh install-mac.sh kept <from> <to>' does only this.
kept() { cp -R "$1/bin" "$1/lib" "$1"/*.sh "$1"/*.ps1 "$1"/*.conf "$1/hermod.service" "$2/"; }
if [ "$1" = kept ]; then kept "$2" "$3"; exit 0; fi
from=$1
name=org.wyrdsekai.hermod
plist=/Library/LaunchDaemons/$name.plist

say() { echo "hermod: $*"; }
no() { echo "hermod: $*" >&2; exit 1; }

[ "$(id -u)" = 0 ] || no "this needs root"
ls "$from"/lib/hermod-core-*.jar >/dev/null 2>&1 || no "there is no hermod in $from"
java=$(/usr/libexec/java_home -v 21+ 2>/dev/null) || no "it needs Java 21 or later"
case "$java" in /Users/*) no "the Java in $java is one person's, and the service could not read it" ;; esac

# What is here already and is not ours is left alone, and then nothing is begun.
if [ ! -d /opt/hermod ]; then
  for f in /etc/hermod /var/lib/hermod /var/lib/hermod-run "$plist"; do
    [ ! -e "$f" ] || no "there is a $f that this did not make"
  done
  ! dscl . -read /Users/_hermod >/dev/null 2>&1 || no "there is a user '_hermod' that this did not make"
  ! dscl . -read /Groups/_hermod >/dev/null 2>&1 || no "there is a group '_hermod' that this did not make"
fi
if [ -e /usr/local/bin/hermod ] && [ "$(readlink /usr/local/bin/hermod)" != /opt/hermod/bin/hermod ]; then
  no "there is another /usr/local/bin/hermod"
fi

rm -rf /opt/hermod.new
mkdir -p /opt
mkdir -m 755 /opt/hermod.new
kept "$from" /opt/hermod.new
if [ -f "$from/restic" ]; then cp "$from/restic" /opt/hermod.new/
elif [ -f /opt/hermod/restic ]; then cp /opt/hermod/restic /opt/hermod.new/; fi
chown -R root:wheel /opt/hermod.new
chmod -R u=rwX,go=rX /opt/hermod.new
[ ! -f /opt/hermod.new/restic ] || chmod 755 /opt/hermod.new/restic

if ! dscl . -read /Users/_hermod >/dev/null 2>&1; then
  n=$( { dscl . -list /Users UniqueID; dscl . -list /Groups PrimaryGroupID; } | awk '{ taken[$NF] = 1 } END { for (i = 450; i < 500; i++) if (!(i in taken)) { print i; exit } }')
  [ -n "$n" ] || no "there is no number free for a user"
  dscl . -create /Groups/_hermod PrimaryGroupID "$n"
  dscl . -create /Users/_hermod UniqueID "$n"
  dscl . -create /Users/_hermod PrimaryGroupID "$n"
  dscl . -create /Users/_hermod UserShell /usr/bin/false
  dscl . -create /Users/_hermod NFSHomeDirectory /var/lib/hermod
  dscl . -create /Users/_hermod RealName Hermod
  dscl . -create /Users/_hermod IsHidden 1
fi
install -d -o _hermod -g _hermod -m 750 /etc/hermod
install -d -o _hermod -g _hermod -m 700 /var/lib/hermod
install -d -o _hermod -g _hermod -m 755 /var/lib/hermod-run
[ -e /var/log/hermod.log ] || install -o _hermod -g _hermod -m 640 /dev/null /var/log/hermod.log
echo "/var/log/hermod.log _hermod:_hermod 640 3 1000 * J" > /etc/newsyslog.d/hermod.conf

launchctl bootout system/$name 2>/dev/null || true
rm -f /var/lib/hermod-run/hermod.sock
rm -rf /opt/hermod.old
[ ! -d /opt/hermod ] || mv /opt/hermod /opt/hermod.old
mv /opt/hermod.new /opt/hermod
rm -rf /opt/hermod.old
mkdir -p /usr/local/bin
ln -sfn /opt/hermod/bin/hermod /usr/local/bin/hermod
cat > "$plist" <<P
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
  <key>Label</key><string>$name</string>
  <key>ProgramArguments</key><array><string>/opt/hermod/bin/hermod</string><string>serve</string></array>
  <key>EnvironmentVariables</key><dict><key>JAVA_HOME</key><string>$java</string></dict>
  <key>UserName</key><string>_hermod</string>
  <key>GroupName</key><string>_hermod</string>
  <key>RunAtLoad</key><true/>
  <key>KeepAlive</key><true/>
  <key>ThrottleInterval</key><integer>10</integer>
  <key>ProcessType</key><string>Background</string>
  <key>LowPriorityIO</key><true/>
  <key>Nice</key><integer>10</integer>
  <key>Umask</key><integer>63</integer>
  <key>StandardOutPath</key><string>/var/log/hermod.log</string>
  <key>StandardErrorPath</key><string>/var/log/hermod.log</string>
</dict></plist>
P
chown root:wheel "$plist"
chmod 644 "$plist"
# A service that was just stopped is not gone at once.
i=0
until launchctl bootstrap system "$plist" 2>/dev/null; do
  i=$((i + 1))
  [ $i -le 20 ] || no "launchd does not take the service: launchctl bootstrap system $plist"
  sleep 0.5
done

i=0
while [ ! -S /var/lib/hermod-run/hermod.sock ] || ! /usr/local/bin/hermod status >/dev/null 2>&1; do
  i=$((i + 1))
  [ $i -le 60 ] || { tail -n 20 /var/log/hermod.log >&2 || true; no "the service does not start"; }
  sleep 0.5
done
say "runs on $(hostname -s)"
