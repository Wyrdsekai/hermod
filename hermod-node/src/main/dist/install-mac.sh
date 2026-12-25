#!/bin/sh
# install.sh for a Mac, which runs it: sh install.sh <the directory it was copied to>
#
# What it makes: /opt/hermod, /etc/hermod, /var/lib/hermod, /var/lib/hermod-run, the user and group _hermod, the service
# org.wyrdsekai.hermod, its log /var/log/hermod.log with a rule that keeps that small, and the command
# /usr/local/bin/hermod. Nothing else is changed. uninstall.sh takes all of it away.
#
# The rules at the top of install.sh hold here too, in the same words and by the same names. What the system does there
# as a service that runs once is done here by a process of its own, which no signal of a connection that ends reaches.
#
# What was put here to lend and borrow devices is not touched, neither by the exchange nor by the way back: what root wrote
# down in /etc/hermod-devices, the loans in /var/lib/hermod-seats, and launchd's job org.wyrdsekai.hermod.devices. That job
# names /opt/hermod/devices-mac.pl and is started anew for each request, so it runs the one of the hermod that is in place.
#
# What runs here is root. sudo on a Mac keeps the PATH of whoever typed it, and on it can be folders that are not root's: so
# only the system's own folders are looked in, and each program is named by its whole path in them.
PATH=/usr/bin:/bin:/usr/sbin:/sbin
export PATH
set -eu
# For a test, as in uninstall-mac.sh: a made-up tree, and only in a space of its own (unshare -r, on Linux), and there the
# programs of the system can be those of a folder.
{ read -r a b c < /proc/self/uid_map; } 2>/dev/null && [ "$a $b $c" != "0 0 4294967295" ] || unset HERMOD_TREE HERMOD_PATIENCE HERMOD_TOOLS
tree=${HERMOD_TREE:-}
x=${HERMOD_TOOLS:-}
# Everything that came is kept, as in install.sh, and 'sh install-mac.sh kept <from> <to>' does only this.
kept() { "$x"/bin/cp -R "$1/bin" "$1/lib" "$1"/*.sh "$1"/*.pl "$1"/*.ps1 "$1"/*.conf "$1/java-modules.txt" "$1/hermod.service" "$2/"; [ ! -f "$1/made-from" ] || "$x"/bin/cp "$1/made-from" "$2/"; }
if [ "$1" = kept ]; then kept "$2" "$3"; exit 0; fi
# The job that makes the machine's own daily copies, where an older Hermod set it up: it named the command in a folder that on an
# Intel Mac is Homebrew's, and launchd runs it as root. 'sh install-mac.sh again <its file>' does only this, for the test:
# 3 is that it was written anew.
again() {
  "$x"/usr/bin/grep -q '<string>/usr/local/bin/hermod</string>' "$1" 2>/dev/null || return 0
  "$x"/usr/bin/sed 's|<string>/usr/local/bin/hermod</string>|<string>/opt/hermod/bin/hermod</string>|' "$1" > "$1.new" \
    && "$x"/usr/sbin/chown 0:0 "$1.new" && "$x"/bin/chmod 644 "$1.new" && "$x"/bin/mv -f "$1.new" "$1" || { echo "hermod: $1 could not be written anew" >&2; return 1; }
  return 3
}
if [ "$1" = again ]; then again "$2"; exit $?; fi
name=org.wyrdsekai.hermod
plist=$tree/Library/LaunchDaemons/$name.plist
keep=$tree/Library/LaunchDaemons/$name.keep.plist
now=$tree/opt/hermod new=$tree/opt/hermod.new old=$tree/opt/hermod.old gone=$tree/opt/hermod.gone
run=$tree/var/run/hermod-install

say() { echo "hermod: $*"; }
no() { echo "hermod: $*" >&2; exit 1; }

# A command, and an end to it after so many seconds, whatever it does: within <seconds> <command> ...
# It is a group of its own, and the end is that of the whole group: sudo, ended by force, would leave what it had started.
asked=
within() {
  most=$1; shift
  "$x"/usr/bin/perl -e 'setpgrp; exec { $ARGV[0] } @ARGV; exit 127' "$@" & asked=$!
  # In small steps, so that nothing of the watcher is left when it is ended.
  ( steps=$((most * 5)); while [ $steps -gt 0 ]; do "$x"/bin/sleep 0.2; steps=$((steps - 1)); done; kill -9 "-$asked" || kill -9 $asked ) >/dev/null 2>&1 </dev/null & watch=$!
  ended=0; wait $asked || ended=$?
  asked=
  kill -9 $watch 2>/dev/null || true # what this is run by may ignore every other signal, and so would the watcher
  wait $watch 2>/dev/null || true
  return $ended
}
# Asks the hermod that is in place: asks <seconds> <words>. One from before the rule about the Java that root may run, and
# without a Java of its own, is asked as the service's account, with the Java that its service was given.
asks() {
  t=$1; shift
  if [ -d "$now/runtime" ] || [ -f "$now/java-mac.sh" ]; then within "$t" "$now/bin/hermod" "$@"; return; fi
  its=$("$x"/usr/bin/sed -n 's|.*<key>JAVA_HOME</key><string>\([^<]*\)</string>.*|\1|p' "$plist" 2>/dev/null) || its=
  within "$t" "$x"/usr/bin/sudo -n -u _hermod /usr/bin/env ${its:+"JAVA_HOME=$its"} "$now/bin/hermod" "$@"
}
# It said why not, unless its time was up.
has_none() { [ "$1" -lt 128 ] || no "what hermod is to run on did not answer in time, and nothing was changed"; exit 1; }
# Whether the service is there and answers, within a minute by the clock.
patience=${HERMOD_PATIENCE:-60}
answers() {
  until=$(($("$x"/bin/date +%s) + patience))
  while :; do
    left=$((until - $("$x"/bin/date +%s)))
    [ $left -gt 0 ] || return 1
    if [ -S "$tree/var/lib/hermod-run/hermod.sock" ] && asks $left status --end-after $left >/dev/null 2>&1; then return 0; fi
    "$x"/bin/sleep 0.5
  done
}
# One at a time: hold <lock or at-work> has it while the process whose number is in it runs. /var/run is emptied when a Mac starts.
hold() {
  held=${run:?}/${1:?}
  while ! "$x"/bin/mkdir "$held" 2>/dev/null; do
    who=$("$x"/bin/cat "$held/pid" 2>/dev/null) || who=
    # One that was made this moment has no number yet: it is somebody's.
    if [ -z "$who" ]; then [ -n "$("$x"/usr/bin/find "$held" -prune -mmin +1 2>/dev/null)" ] || return 1
    elif kill -0 "$who" 2>/dev/null && "$x"/bin/ps -p "$who" -o command= | "$x"/usr/bin/grep -q install; then return 1; fi
    left=${run:?}/left-by-another.$$
    "$x"/bin/mv "$held" "$left" 2>/dev/null || return 1 # whoever moves it first may have it
    "$x"/bin/rm -f "$left/pid"
    "$x"/bin/rmdir "$left"
  done
  echo $$ > "$held/pid"
}
let_go() { "$x"/bin/rm -f "${run:?}/${1:?}/pid"; "$x"/bin/rmdir "${run:?}/${1:?}" 2>/dev/null || true; }

# ── what runs to its end ──

# Something that is not wanted any more: out of the way in one step, and then deleted.
drop() {
  "$x"/bin/rm -rf "${gone:?}"
  [ ! -e "$1" ] || { "$x"/bin/mv "$1" "$gone" && "$x"/bin/rm -rf "${gone:?}"; }
}
# It has ended when this comes back: the older one writes no more, and launchd takes the newer one.
stop() { /bin/sh "$run/uninstall-mac.sh" stop; "$x"/bin/rm -f "$tree/var/lib/hermod-run/hermod.sock"; }
# launchd takes a job: one that was just stopped is not gone at once.
taken() { # taken <its file>
  i=0
  until within 20 "$x"/bin/launchctl bootstrap system "$1" 2>/dev/null; do
    i=$((i + 1))
    [ $i -le 20 ] || return 1
    "$x"/bin/sleep 0.5
  done
}
plist_kept() {
  "$x"/bin/rm -f "$now/plist.before"
  [ ! -f "$plist" ] || { "$x"/bin/cp -p "$plist" "$now/plist.part" && "$x"/bin/mv "$now/plist.part" "$now/plist.before"; }
}
plist_back() {
  [ ! -f "$now/plist.before" ] || "$x"/bin/cp -p "$now/plist.before" "$plist"
  "$x"/bin/rm -f "$now/plist.before"
}
# The older one in its place again, with its own plist, and started. The other is out of the way before, and deleted last.
back() { # back <why>
  stop
  "$x"/bin/rm -rf "${gone:?}"
  [ ! -e "$now" ] || "$x"/bin/mv "$now" "$gone"
  [ -e "$now" ] || "$x"/bin/mv "$old" "$now"
  if [ -d "$old" ] || [ ! -d "$now" ]; then
    echo "hermod: $1, and the one that was here before could not be put back in its place. It is whole, in /opt/hermod.old, and the same install once more puts it back"
    return
  fi
  plist_back
  if taken "$plist" && answers; then echo "hermod: $1. The one that was here before is back in its place, and runs again"
  else echo "hermod: $1. The one that was here before is back in its place, and does not answer either: /var/log/hermod.log"; fi
  "$x"/bin/rm -rf "${gone:?}"
}
# Said only of a hermod that stays, and while the older one is there to compare with. macOS knows the helper by all that is in it.
helper_changed() {
  [ -d "$old/Hermod.app" ] && [ -d "$now/Hermod.app" ] || return 0
  "$x"/usr/bin/diff -r "$old/Hermod.app" "$now/Hermod.app" >/dev/null 2>&1 \
    || echo "hermod: Hermod's helper is another one than before. Whoever had allowed it the camera, the microphone or the screen allows it once more: sh /opt/hermod/from-mac.sh allow camera, or microphone, or screen"
}
# What an install left that was cut off by the power, or by something as strong.
settle() {
  if [ -d "$old" ]; then
    if [ -d "$now" ] && "$x"/bin/launchctl print "system/$name" 2>/dev/null | "$x"/usr/bin/grep -q 'pid = ' && answers; then
      echo "hermod: an install before this one was cut off. The hermod that it put here answers, and stays"
      helper_changed
      drop "$old"
    else back "an install before this one was cut off before its hermod had answered"; fi
  else plist_back; fi
}
account() {
  "$x"/usr/bin/dscl . -read /Users/_hermod >/dev/null 2>&1 && return 0
  n=$( { "$x"/usr/bin/dscl . -list /Users UniqueID; "$x"/usr/bin/dscl . -list /Groups PrimaryGroupID; } | "$x"/usr/bin/awk '{ taken[$NF] = 1 } END { for (i = 450; i < 500; i++) if (!(i in taken)) { print i; exit } }')
  [ -n "$n" ] || { echo "hermod: there is no number free for a user"; return 1; }
  "$x"/usr/bin/dscl . -create /Groups/_hermod PrimaryGroupID "$n"
  "$x"/usr/bin/dscl . -create /Users/_hermod UniqueID "$n"
  "$x"/usr/bin/dscl . -create /Users/_hermod PrimaryGroupID "$n"
  "$x"/usr/bin/dscl . -create /Users/_hermod UserShell /usr/bin/false
  "$x"/usr/bin/dscl . -create /Users/_hermod NFSHomeDirectory /var/lib/hermod
  "$x"/usr/bin/dscl . -create /Users/_hermod RealName Hermod
  "$x"/usr/bin/dscl . -create /Users/_hermod IsHidden 1
}
# /opt/hermod is there first, so that whatever comes after it is known to be ours.
forward() {
  "$x"/bin/mv "$new" "$now" || return 1
  account || return 1
  "$x"/usr/bin/install -d -o _hermod -g _hermod -m 750 "$tree/etc/hermod" || return 1
  "$x"/usr/bin/install -d -o _hermod -g _hermod -m 700 "$tree/var/lib/hermod" || return 1
  "$x"/usr/bin/install -d -o _hermod -g _hermod -m 755 "$tree/var/lib/hermod-run" || return 1
  [ -e "$tree/var/log/hermod.log" ] || "$x"/usr/bin/install -o _hermod -g _hermod -m 640 /dev/null "$tree/var/log/hermod.log" || return 1
  echo "/var/log/hermod.log _hermod:_hermod 640 3 1000 * J" > "$tree/etc/newsyslog.d/hermod.conf" || return 1
  "$x"/bin/mkdir -p "$tree/usr/local/bin"
  "$x"/bin/ln -sfn /opt/hermod/bin/hermod "$tree/usr/local/bin/hermod" || return 1
  "$x"/bin/cp "$now/service.plist" "$plist" && "$x"/bin/rm -f "$now/service.plist" || return 1
  "$x"/usr/sbin/chown root:wheel "$plist"
  "$x"/bin/chmod 644 "$plist"
  taken "$plist" || { echo "hermod: launchd does not take the service: launchctl bootstrap system $plist"; return 1; }
  answers
}
exchange() {
  if [ -e "$old" ] || [ ! -d "$new" ]; then echo "hermod: something else was at work here, and nothing was changed"; return 1; fi
  if [ -d "$now" ]; then
    plist_kept || { "$x"/bin/rm -f "$now/plist.before"; echo "hermod: its plist could not be kept, and nothing was changed"; return 1; }
    stop
    "$x"/bin/mv "$now" "$old" || { plist_back; taken "$plist"; echo "hermod: the hermod that is here could not be moved aside, and was started again"; return 1; }
  fi
  if forward; then
    helper_changed
    drop "$old"
    again "$keep"
    if [ $? = 3 ]; then # launchd goes by what it read last. A copy that is being made just now ends, and is made at the next time
      "$x"/bin/launchctl bootout "system/$name.keep" 2>/dev/null
      taken "$keep" || echo "hermod: launchd does not take the job for this machine's daily copies again: launchctl bootstrap system $keep"
    fi
    not=$(asks $((patience / 4 + 5)) ready --end-after 15 2>/dev/null) || not=
    [ -z "$not" ] || echo "hermod: it answers, and this does not work yet: $not. Why: /var/log/hermod.log"
    echo "hermod: runs on $("$x"/bin/hostname -s)"
    return 0
  fi
  "$x"/usr/bin/tail -n 20 "$tree/var/log/hermod.log"
  [ -d "$old" ] || { echo "hermod: the service does not start"; return 1; }
  back "the new hermod does not start on this machine"
  return 1
}
case "$1" in
exchange|settle)
  set +e
  cd / || exit 1
  exec >"$run/said" 2>&1 </dev/null
  code=1
  if hold at-work; then "$1"; code=$?; let_go at-work; else echo "hermod: another install of this machine is going on"; fi
  echo $code > "$run/ended.part"
  "$x"/bin/mv "$run/ended.part" "$run/ended"
  exit 0
  ;;
esac

# ── what was started ──

from=$1
case "$from" in /*) ;; *) from=$PWD/$from ;; esac
# Over SSH this begins in the home of whoever logged in, which the service's account may not open.
cd /
[ "$("$x"/usr/bin/id -u)" = 0 ] || no "this needs root"
"$x"/bin/ls "$from"/lib/hermod-core-*.jar >/dev/null 2>&1 || no "there is no hermod in $from"

"$x"/bin/mkdir -p "$tree/var/run"
# shellcheck disable=SC3067 # every sh that this runs under has it
"$x"/bin/mkdir -m 700 "$run" 2>/dev/null || { [ -O "$run" ] && [ ! -L "$run" ]; } || no "there is a /var/run/hermod-install that is not root's"
hold lock || no "another install of this machine is going on. This one has touched nothing"
going='' ours=''
over() {
  code=$?
  trap '' HUP INT TERM PIPE
  trap - EXIT
  [ -z "$asked" ] || kill -9 "-$asked" 2>/dev/null || true
  if [ -n "$going" ]; then echo "hermod: this machine goes on with it by itself. The same install once more says what became of it" >&2 2>/dev/null || true
  elif [ -n "$ours" ]; then "$x"/bin/rm -rf "${new:?}"; fi
  let_go lock
  exit $code
}
trap over EXIT
trap 'exit 1' HUP INT TERM PIPE
hold at-work || no "an install of this machine is still being finished, though nobody waits for it any more. This one has touched nothing: try again in two minutes"
let_go at-work
ours=yes
if [ -f "$run/ended" ]; then
  # Kept until whoever began that install has said that they heard it, as in install.sh.
  say "the install before this one lost its connection, and this machine finished it by itself. It ended so: $("$x"/usr/bin/tail -n 1 "$run/said" | "$x"/usr/bin/sed 's/^hermod: //')"
  echo "$from" > "$run/of" # and now it is this one's to say so
fi

# Has a process of its own do something, waits until it is done, and says what it said: apart <exchange or settle>
apart() {
  "$x"/bin/rm -f "$run/said" "$run/ended" "$run/pid"
  echo "$from" > "$run/of"
  "$x"/bin/cp "$from/install-mac.sh" "$from/uninstall-mac.sh" "$run/" || no "it could not be copied to /var/run, and nothing was changed"
  going=yes
  # What is ignored here stays ignored in what is started from here; and its parent ends at once, so it is nobody's child.
  # shellcheck disable=SC2016
  ( trap '' HUP INT TERM PIPE; /bin/sh -c 'echo $$ > "$1/pid"; exec /bin/sh "$1/install-mac.sh" "$2"' sh "$run" "$1" </dev/null >/dev/null 2>&1 & )
  i=0
  while [ ! -f "$run/ended" ]; do
    i=$((i + 1))
    who=$("$x"/bin/cat "$run/pid" 2>/dev/null) || who=
    if { [ -n "$who" ] && ! kill -0 "$who" 2>/dev/null; } || { [ -z "$who" ] && [ $i -gt 50 ]; }; then
      "$x"/bin/sleep 1
      [ -f "$run/ended" ] || { going=; no "it was ended in the middle. The same install once more sets it right"; }
    fi
    "$x"/bin/sleep 0.2
  done
  going=
  code=$("$x"/bin/cat "$run/ended")
  if [ "$code" = 0 ]; then "$x"/bin/cat "$run/said"; else "$x"/bin/cat "$run/said" >&2; fi
  return "$code"
}

if [ -e "$old" ] || [ -f "$now/plist.before" ]; then apart settle || exit 1; fi

# The Java that lies beside hermod is found by the command itself. Only where none is, the service is told of the machine's.
environment='' java=''
if [ -e "$from/the-machines-java" ] || { [ ! -d "$from/runtime" ] && [ ! -d "$now/runtime" ]; }; then
  java=$(/bin/sh "$from/java-mac.sh") || exit 1 # it said why
  environment="<key>EnvironmentVariables</key><dict><key>JAVA_HOME</key><string>$java</string></dict>"
fi

# What is here already and is not ours is left alone, and then nothing is begun.
if [ ! -d "$now" ]; then
  for f in /etc/hermod /var/lib/hermod /var/lib/hermod-run "${plist#"$tree"}"; do
    [ ! -e "$tree$f" ] || no "there is a $f that this did not make"
  done
  ! "$x"/usr/bin/dscl . -read /Users/_hermod >/dev/null 2>&1 || no "there is a user '_hermod' that this did not make"
  ! "$x"/usr/bin/dscl . -read /Groups/_hermod >/dev/null 2>&1 || no "there is a group '_hermod' that this did not make"
fi
if [ -e "$tree/usr/local/bin/hermod" ] && [ "$("$x"/usr/bin/readlink "$tree/usr/local/bin/hermod")" != /opt/hermod/bin/hermod ]; then
  no "there is another /usr/local/bin/hermod"
fi

"$x"/bin/rm -rf "${new:?}" "${gone:?}"
"$x"/bin/mkdir -p "$tree/opt"
"$x"/bin/mkdir -m 755 "$new"
# What a Mac needs is asked for by its name, as in install.sh. A Mac that lends must not be left with a hermod that cannot.
for f in bin/hermod install-mac.sh uninstall-mac.sh uninstall.sh runtime.sh java-mac.sh java-modules.txt firewall.sh devices-mac.pl carry-mac.sh from-mac.sh show-keys.conf; do [ -f "$from/$f" ] || no "what came is not whole: $f is missing"; done
kept "$from" "$new"
within $((patience * 3)) /bin/sh "$from/runtime.sh" "$from" "$now" "$new" || has_none $?
if [ -f "$from/restic" ]; then "$x"/bin/cp "$from/restic" "$new/"
elif [ -f "$now/restic" ]; then "$x"/bin/cp "$now/restic" "$new/"; fi
# Hermod's own helper, which macOS is asked to allow the camera, the microphone and the screen: the one that came, else the one that is
# here. A Mac may have none: only a Mac with Apple's tools can build it, and everything else works without. It lies in the folder that is
# exchanged, so with an older hermod that comes back its helper comes back too, and is allowed still.
if [ -e "$from/Hermod.app" ]; then
  [ -f "$from/Hermod.app/Contents/MacOS/Hermod" ] && [ -f "$from/Hermod.app/Contents/Info.plist" ] && [ -f "$from/Hermod.app/Contents/_CodeSignature/CodeResources" ] || no "what came is not whole: a part of Hermod.app is missing"
  "$x"/bin/cp -R "$from/Hermod.app" "$new/"
elif [ -d "$now/Hermod.app" ]; then "$x"/bin/cp -R "$now/Hermod.app" "$new/"; fi
"$x"/bin/cat > "$new/service.plist" <<P
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
  <key>Label</key><string>$name</string>
  <key>ProgramArguments</key><array><string>/opt/hermod/bin/hermod</string><string>serve</string></array>
  $environment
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
"$x"/usr/sbin/chown -R root:wheel "$new"
"$x"/bin/chmod -R u=rwX,go=rX "$new"
[ ! -f "$new/restic" ] || "$x"/bin/chmod 755 "$new/restic"

# Whether it can read what is kept here, as the service's account and while the older one runs. It only reads.
if [ -d "$now" ] && [ -d "$tree/var/lib/hermod" ]; then
  within $((patience + 5)) "$x"/usr/bin/sudo -n -u _hermod /usr/bin/env ${java:+"JAVA_HOME=$java"} "$new/bin/hermod" can-read --end-after "$patience" >"$run/why" 2>&1 \
    || no "the new hermod cannot read what this machine keeps, so nothing was changed, and the one that is here goes on: $("$x"/usr/bin/tail -n 1 "$run/why" | "$x"/usr/bin/sed 's/^hermod: //')"
fi

apart exchange || exit 1
