#!/bin/sh
# What carry.sh does for the speakers and the screen of a Linux machine, on a Mac: a stream that came through the protected way
# of a loan is played, or shown. It runs as whoever is logged in at the screen, in their session (devices-mac.pl has
# launchd start it there), reads its input, and does one thing with it. It has no right of its own.
#
#   carry-mac.sh play <mpv>    raw sound, 48000 times a second, two channels of 16 bits
#   carry-mac.sh show <mpv>    a picture with its sound, as an MPEG transport stream with H.264, over the whole screen
#
# Both answer in one line: ok when it was played to its end, or 'hermod: ' and one of three fixed sentences; and nothing
# where the loan was ended, which is how whoever sent it knows that it was taken back.
#
# Nothing of what arrives is ever a word of a command. A third word, a folder whose programs come before the system's, is for
# a test: what launchd is told has none.
set -eu
PATH=${3:+$3:}/usr/bin:/bin:/usr/sbin:/sbin
LC_ALL=C
export PATH LC_ALL
umask 077
does=${1:-}
mpv=${2:-}
keys=/opt/hermod/show-keys.conf
[ -z "${3:-}" ] || keys=$3/show-keys.conf

# Why it ends before all of it came. What is still on its way is let in and thrown away until whoever sends has read this and
# stops, for twenty seconds at most: a connection that is closed on something unread breaks, and what was said in it is lost.
said() { echo "$1"; /usr/bin/perl -e 'alarm 20; 1 while sysread STDIN, my $some, 65536' || true; }

# What the player said of it names things of this machine, and is not passed on.
failed() { said "hermod: it could not be played or shown there"; exit 1; }

# The player, with what is the same for both: no settings, no scripts, no keys but those that end it, not those of the
# keyboard for music either, and nothing that would have it open anything but its input. The last that it says is how it
# ended, and that is all that is kept of it. Sets $ended to that number and $how to those words.
play_it() {
  said=$( { r=0; "$mpv" --no-config --no-input-terminal --input-media-keys=no --no-osc --no-input-default-bindings "--input-conf=$keys" --ytdl=no \
    --load-scripts=no --autoload-files=no --sid=no --msg-level=all=no,cplayer=info "$@" - 2>/dev/null || r=$?; echo; echo "ended=$r"; } | grep -a -e '^Exiting\.\.\. (' -e '^ended=' | tail -n 2)
  ended=${said##*ended=}
  how=${said%%ended=*}
  # Quit from the menu of the Mac (or Command and Q) ends the player as the end of a film does, with 0: only its words tell the two apart.
  case "$how" in *"(Quit)"*) [ "$ended" -ne 0 ] || ended=9 ;; esac
  # 4, and anything above 128, is a signal: the loan was ended.
  [ "$ended" -ne 4 ] && [ "$ended" -le 128 ] || exit 0
}

# Whether the screen sleeps, as the system says it; where it does not say, it is taken to be awake. And whether it is not
# locked: only where the system shows the session in front, and nothing of a lock in it.
sleeps() { [ "$(osascript -l JavaScript -e 'ObjC.import("CoreGraphics"); $.CGDisplayIsAsleep($.CGMainDisplayID()) ? 1 : 0' 2>/dev/null </dev/null)" = 1 ]; }
is_open() {
  front=$(ioreg -w 0 -n Root -d 1 2>/dev/null </dev/null | grep '"IOConsoleUsers"' | sed 's/},{/}\
{/g' | grep '"kCGSSessionOnConsoleKey"=Yes') || return 1
  case "$front" in *'"CGSSessionScreenIsLocked"=Yes'*) return 1 ;; esac
}

case "$mpv" in /*) [ -x "$mpv" ] || failed ;; *) failed ;; esac
case "$does" in
  play)
    play_it --no-video --audio-display=no --demuxer=rawaudio --demuxer-rawaudio-format=s16le --demuxer-rawaudio-rate=48000 --demuxer-rawaudio-channels=2
    [ "$ended" -ne 9 ] || { said "hermod: somebody at that machine ended it"; exit 0; }
    [ "$ended" -eq 0 ] || failed
    echo ok ;;
  # The same container, the same kind of picture and the same three of sound as on Linux. It goes over the whole screen without
  # a space of its own, which would take a second to slide in, and lies above the other windows, because a program that is
  # started like this may be left behind them. It holds off the screen saver while it shows, and with it the lock.
  show)
    slept=
    if sleeps; then
      slept=yes
      caffeinate -u -t 5 >/dev/null 2>&1 </dev/null &
      i=0
      while sleeps && [ $i -lt 15 ]; do i=$((i + 1)); sleep 0.2; done
    fi
    # A Mac that asks for no password after its display slept says "locked" all the same while it sleeps, and for a moment after:
    # measured on one, it said so until a fifth of a second after the display was awake. So it is asked again for ten times as
    # long, two seconds, and only a lock that stays is one. That is also how much later a real one is refused.
    i=0
    while ! is_open && [ $i -lt 10 ]; do i=$((i + 1)); sleep 0.2; done
    # Over a locked screen the Mac shows nothing but its lock: the film would play for nobody, and whoever sent it be told that it was shown.
    if ! is_open; then
      [ -z "$slept" ] || pmset displaysleepnow >/dev/null 2>&1 </dev/null || true
      said "hermod: the screen of that machine is locked, and nothing can be shown on it until somebody there unlocks it"
      exit 1
    fi
    here=
    trap 'here=yes' HUP INT TERM
    play_it --fs --native-fs=no --ontop --demuxer=lavf --demuxer-lavf-format=mpegts --vd=h264,- --ad=aac,mp3,opus,- --profile=low-latency
    [ -z "$here" ] || exit 0
    [ "$ended" -ne 9 ] || { said "hermod: somebody at that machine ended it"; exit 0; }
    [ -z "$slept" ] || pmset displaysleepnow >/dev/null 2>&1 </dev/null || true
    [ "$ended" -eq 0 ] || failed
    echo ok ;;
  *) echo "hermod: carry-mac.sh play <mpv>, or show <mpv>"; exit 1 ;;
esac
