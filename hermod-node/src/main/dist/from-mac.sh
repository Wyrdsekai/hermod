#!/bin/sh
# What a person at a Mac does with Hermod's helper (Hermod.app, beside this) in their own account: allow it what macOS guards,
# try a camera or a microphone by hand, and send their own screen, or what plays on the Mac. As themselves, never as root; and
# it needs no installed Hermod, only this file and Hermod.app in one folder.
#
#   sh from-mac.sh allowed                                 what macOS allows the helper now
#   sh from-mac.sh allow camera|microphone|screen          has macOS ask, and waits for the click
#   sh from-mac.sh devices                                 the cameras and microphones of this Mac
#   sh from-mac.sh try camera|microphone|screen|sound [seconds] [device]
#                                                          whether this Mac is ready: asks where it has to, counts what comes for
#                                                          5 seconds, throws it away, and ends
#   sh from-mac.sh try camera|microphone|screen|sound <address> <port> [seconds] [device]
#                                                          the same, and sends it there for 20 seconds, unprotected
#   sh from-mac.sh ready screen|sound                      for 'hermod show --this-screen' and 'hermod play --what-plays-here'
#   sh from-mac.sh send screen|sound [display]             the same two: what comes is written out
#
# macOS counts what it allows by who started a program. So launchd starts the helper, in this person's own session, and not this
# script: macOS would otherwise ask whether the terminal may use the camera.
# HERMOD_TOOLS is for a test: a folder whose programs come before the system's.
PATH=${HERMOD_TOOLS:+$HERMOD_TOOLS:}/usr/bin:/bin:/usr/sbin:/sbin
LC_ALL=C
export PATH LC_ALL
set -eu
umask 077
no() { echo "hermod: $*" >&2; exit 1; }
say() { echo "hermod: $*" >&2; }
patience=${HERMOD_PATIENCE:-180} # seconds, for a click

[ "$(uname -s)" = Darwin ] || no "this is for a Mac"
uid=$(id -u)
[ "$uid" != 0 ] || no "this is for whoever uses the Mac, as themselves: without sudo"
here=$(cd "$(dirname "$0")" && pwd -P)
app=$here/Hermod.app/Contents/MacOS/Hermod
[ -x "$app" ] || no "Hermod's helper for a Mac is not here: there is no Hermod.app in $here. INSTALL.md, 'The camera, the microphone and the screen of a Mac', says how it is built"
case "$app" in *[\&\<\>]*) no "the folder $here has a sign in its name that cannot be used here" ;; esac

at=
started=
label=org.wyrdsekai.hermod.own.$$
theirs() { launchctl print "gui/$uid" >/dev/null 2>&1 || no "there is no screen here that can be sent, and nobody who could allow it: say it in a window of the desktop that you mean"; }

# The helper has ended when this comes back, and what was made for it is gone.
finished() {
  if [ -n "$started" ]; then
    pid=$(launchctl print "gui/$uid/$label" 2>/dev/null | sed -n 's/^[[:space:]]*pid = \([0-9][0-9]*\)$/\1/p' | head -n 1) || pid=
    launchctl bootout "gui/$uid/$label" >/dev/null 2>&1 || true
    i=0
    while [ -n "$pid" ] && ps -p "$pid" -o command= 2>/dev/null | grep -qF "$app"; do
      i=$((i + 1))
      [ $i -ne 30 ] || kill -9 "$pid" 2>/dev/null || true
      [ $i -lt 60 ] || { say "the helper could not be ended, and may still be at work: process $pid"; break; }
      sleep 0.1
    done
    started=
  fi
  [ -z "$at" ] || rm -rf "$at"
  at=
}
carries=
trap '[ -z "$carries" ] || kill "$carries" 2>/dev/null || true; finished' EXIT
trap 'exit 130' HUP INT TERM

# <what it does> [what is meant]: the helper, in this person's session, with a folder of its own. What is meant lies in there:
# every account of this Mac sees with what words a program was started
helper() {
  finished
  under=$here
  [ -w "$under" ] || under=$(getconf DARWIN_USER_TEMP_DIR)
  at=$(mktemp -d "${under%/}/own.XXXXXXXX")
  [ ${#at} -le 95 ] || no "the path of $under is too long: put the folder where its path is shorter"
  [ -z "${2:-}" ] || printf '%s\n' "$2" > "$at/what"
  cat > "$at/job.plist" <<P
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
  <key>Label</key><string>$label</string>
  <key>ProgramArguments</key><array><string>$app</string><string>$1</string><string>$at</string></array>
  <key>RunAtLoad</key><true/>
  <key>LimitLoadToSessionType</key><string>Aqua</string>
  <key>ProcessType</key><string>Interactive</string>
  <key>ExitTimeOut</key><integer>3</integer>
  <key>Umask</key><integer>63</integer>
  <key>StandardOutPath</key><string>/dev/null</string>
  <key>StandardErrorPath</key><string>/dev/null</string>
</dict></plist>
P
  started=yes
  launchctl bootstrap "gui/$uid" "$at/job.plist" >/dev/null 2>&1 || no "the helper could not be started in your session"
}

# <seconds>: until it has said something, or somebody can come to it. Sets $said
waited() {
  said=
  i=0
  while [ ! -f "$at/said" ] && [ ! -S "$at/in" ]; do
    i=$((i + 1))
    [ $i -le $(($1 * 5)) ] || return 1
    sleep 0.2
  done
  [ ! -f "$at/said" ] || said=$(head -n 1 "$at/said")
}

# <camera|microphone|screen>: yes, no, or unasked
allows() {
  helper allowed
  waited 15 || no "the helper did not answer"
  case " $said " in *" $1=yes "*) answer=yes ;; *" $1=unasked "*) answer=unasked ;; *) answer=no ;; esac
}

where() { case "$1" in camera) echo "Camera" ;; microphone) echo "Microphone" ;; *) echo "Screen & System Audio Recording (on an older macOS: Screen Recording)" ;; esac; }
by_hand() { echo "macOS does not allow Hermod $(the "$1") now. You allow it at this Mac, in System Settings, Privacy & Security, $(where "$1"): switch Hermod on there. If it is on already, the helper was built anew since: take Hermod off that list with the minus sign, and say this again"; }
the() { case "$1" in screen) echo "a recording of the screen" ;; sound) echo "a recording of what plays here" ;; *) echo "the $1" ;; esac; }

allow() {
  theirs
  allows "$1"
  [ "$answer" != yes ] || return 0
  if [ "$1" = screen ]; then
    say "macOS asks on this Mac's screen now whether Hermod may record the screen and what plays. Click 'Open System Settings', and switch Hermod on in the list. It may ask for your password. This waits for it, for $((patience / 60)) minutes; Ctrl-C ends that"
    helper ask screen
    waited 15 || true
    until=$(($(date +%s) + patience))
    while [ "$(date +%s)" -lt "$until" ]; do
      sleep 2
      allows screen
      [ "$answer" != yes ] || return 0
    done
  elif [ "$answer" = unasked ]; then
    say "macOS asks on this Mac's screen now: \"Hermod\" would like to access the $1. Click Allow. This waits for it, for $((patience / 60)) minutes; Ctrl-C ends that"
    helper ask "$1"
    waited "$patience" || true
    [ "$said" != yes ] || return 0
  fi
  no "$(by_hand "$1")"
}

why_not() {
  case "$said" in
    not-allowed) no "$(by_hand "$1")" ;;
    in-use) no "a program of this Mac is using the $1 now, and nobody else is let in to that" ;;
    not-known) no "macOS does not say now whether another program uses the $1, so it is not used" ;;
    absent) no "this Mac has no such $1 now" ;;
    two) no "two devices here are that one by what macOS says of them" ;;
    no-notice) no "the notice that it is on could not be shown on the screen, so it is not used" ;;
    elsewhere) no "you are not at the screen of this Mac now: nobody is, or another account" ;;
    "display 0 "*) said=${said#display 0 }; no "there is no such display here: they are numbered from 1 to ${said%% *}" ;;
    *) no "the helper could not use the $1" ;;
  esac
}

# Why it ended in the middle, where it did: the helper says so.
middle() {
  why=
  [ ! -f "$at/ended" ] || why=$(head -n 1 "$at/ended")
  case "$why" in
    "") ;;
    clicked) no "it was ended by a click on its notice" ;;
    stopped) say "it was ended in the menu of macOS that shows what is recorded"; exit 3 ;;
    elsewhere) say "it was ended, because this is not the account at the screen any more"; exit 4 ;;
    *) said=$why; why_not "$what" ;;
  esac
}

# <address; or - to write it out; or + to count it and throw it away> <port> <seconds, or 0>: what comes from the helper goes there. What is at the other end is reached
# first, so that nothing is on before. What was carried is said in bytes.
carry() {
  # shellcheck disable=SC2016
  perl -MSocket -MIO::Socket::INET -MTime::HiRes=clock_gettime,CLOCK_MONOTONIC -e '
    my ($in, $host, $port, $seconds) = @ARGV;
    $SIG{PIPE} = "IGNORE";
    my $counts = $host eq "+";
    my $to = $host eq "-" || $counts ? \*STDOUT : IO::Socket::INET->new(PeerAddr => $host, PeerPort => $port, Proto => "tcp", Timeout => 10) || exit 4;
    binmode $to;
    socket(my $s, PF_UNIX, SOCK_STREAM, 0) or exit 3;
    connect($s, sockaddr_un($in)) or exit 3;
    sub now { return clock_gettime(CLOCK_MONOTONIC) }
    my ($end, $n, $pictures, $rest) = (now() + $seconds, 0, 0, "");
    my $began;
    ALL: while (1) {
      my $left = $seconds ? $end - now() : 60;
      last if $left <= 0;
      my $bits = ""; vec($bits, fileno $s, 1) = 1;
      next if select($bits, undef, undef, $left) <= 0;
      sysread($s, my $some, 65536) or last;
      $began //= now();
      if ($counts) { # in packets of 188 bytes; one that begins a picture is marked so, and of the sound the bytes say how long it is
        $n += length $some;
        $rest .= $some;
        while (length $rest >= 188) { my $p = substr $rest, 0, 188, ""; $pictures++ if substr($p, 0, 3) eq "\x47\x41\x01" }
        next;
      }
      for (my $o = 0; $o < length $some; ) { my $w = syswrite $to, $some, length($some) - $o, $o; last ALL unless $w; $o += $w; $n += $w }
    }
    if ($counts) { print STDERR "hermod: ready: ", $pictures ? "$pictures pictures" : sprintf("%.1f seconds of sound", $n / 192000), sprintf(", %d bytes, in %.0f seconds\n", $n, now() - ($began // now())) if $n }
    elsif ($host ne "-") { print STDERR "hermod: $n bytes were sent\n" }
    exit($n ? 0 : 5);
  ' "$at/in" "$1" "$2" "$3" &
  carries=$!
  r=0
  wait "$carries" || r=$?
  carries=
}

comes() { # <what is meant>: the helper is there and waits; which display, where there are more
  waited 20 || no "the helper did not start as it should"
  i=0
  while [ -n "$said" ] && [ ! -S "$at/in" ]; do
    case "$said" in "display 0 "*) why_not "$1" ;; display\ *) ;; *) why_not "$1" ;; esac
    i=$((i + 1))
    [ $i -le 50 ] || no "the helper did not start as it should"
    sleep 0.1
  done
  [ -n "$said" ] || [ ! -f "$at/said" ] || said=$(head -n 1 "$at/said")
  case "$1:$said" in screen:display*)
    # shellcheck disable=SC2086
    set -- $said
    [ "$3" = 1 ] || say "this Mac has $3 displays. This is number $2$([ "$2" != 1 ] || echo ", the one with the menu bar"); another with --display and its number" ;;
  esac
}

is_number() { case "$1" in ""|*[!0-9]*|??????*) return 1 ;; esac; }

case "${1:-}:$#" in
  devices:1) "$app" devices | sed 's|^\([a-z]*\)=\([^ ]*\) [^ ]* |\1  \2  |' ;;
  allowed:1)
    theirs
    helper allowed
    waited 15 || no "the helper did not answer"
    for w in $said; do case "$w" in *=yes) echo "${w%=*}: allowed" ;; *=unasked) echo "${w%=*}: not asked yet" ;; *) echo "${w%=*}: not allowed" ;; esac; done ;;
  allow:2)
    case "$2" in camera|microphone|screen) ;; *) no "sh from-mac.sh allow camera, or microphone, or screen" ;; esac
    allow "$2"
    echo "macOS allows Hermod $(the "$2")" ;;
  ready:2)
    case "$2" in screen|sound) ;; *) no "sh from-mac.sh ready screen, or sound" ;; esac
    allow screen ;;
  send:2|send:3)
    case "$2" in screen|sound) ;; *) no "sh from-mac.sh send screen, or sound" ;; esac
    is_number "${3:-1}" || no "displays are numbered from 1"
    theirs
    what=$2
    helper send "$what ${3:-1}"
    comes "$what"
    carry - 0 0
    middle
    case "$r" in 0) ;; 5) no "nothing came of it" ;; *) no "it could not go on to the end" ;; esac ;;
  try:[2-6])
    case "$2" in camera|microphone|screen|sound) ;; *) no "sh from-mac.sh try camera, microphone, screen or sound" ;; esac
    what=$2; shift 2
    to=; port=0; seconds=5
    case "${1:-}" in
      ""|[0-9]|[0-9][0-9]|[0-9][0-9][0-9]) ;; # no address: it is counted here, and goes nowhere
      -*|*[!A-Za-z0-9.-]*) no "that is not an address" ;;
      *) to=$1; port=${2:-}; is_number "$port" || no "after an address comes a port, which is a number"; shift 2; seconds=20 ;;
    esac
    [ $# -le 2 ] || no "sh from-mac.sh try $what [<address> <port>] [seconds] [device]"
    seconds=${1:-$seconds}
    is_number "$seconds" && [ "$seconds" -ge 1 ] && [ "$seconds" -le 300 ] || no "it is tried for 300 seconds at most"
    case "$what" in screen|sound) guarded=screen ;; *) guarded=$what ;; esac
    device=${2:--}
    case "$guarded" in screen) device=${2:-1}; is_number "$device" || no "displays are numbered from 1" ;; *)
      if [ "$device" != - ]; then # by its name, or by its kind where there is one of it
        typed=$(printf %s "$device" | tr -cd 'a-z0-9-')
        device=$("$app" devices | sed -n "s|^$what=$typed\(-[0-9a-f]\{6\}\)\{0,1\} \([^ ]*\) .*|\2|p")
        case "$device" in "") no "this Mac has no such $what now: sh from-mac.sh devices" ;; *"
"*) no "this Mac has more than one of that kind; say which by its longer name: sh from-mac.sh devices" ;; esac
      fi ;;
    esac
    allow "$guarded"
    case "$guarded" in screen) helper send "$what $device" ;; *) helper once "$what $device $seconds" ;; esac
    comes "$what"
    if [ -n "$to" ]; then say "the $what goes to $to, port $port, for $seconds seconds, and unprotected: anybody on the way can see it. Ctrl-C ends it"
    else say "trying the $what for $seconds seconds. Nothing of it is kept or sent anywhere"; fi
    carry "${to:-+}" "$port" "$seconds"
    middle
    case "$r" in 0) ;; 4) no "nobody listens at $to, port $port. There, before this is said here: nc -l $port > it" ;; 5) no "nothing came of it" ;; *) no "it could not be sent" ;; esac
    finished
    say "it has ended, and nothing of Hermod holds it any more" ;;
  *) no "sh from-mac.sh allowed, allow camera|microphone|screen, devices, or try camera|microphone|screen|sound [<address> <port>] [seconds] [device]" ;;
esac
