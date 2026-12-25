#!/bin/sh
# What a stream that came through the protected way of a loan is for: a document is printed, sound is played, a picture
# with its sound is shown; and, the other way round, what a camera sees or a microphone hears is sent. This is nobody's helper and has no right of its own: it runs as whoever starts it, reads its
# input, and does one thing with it. A socat that listens for one loan starts it anew for each connection.
#
#   carry.sh print <queue> [folder]   a document, to that queue of this machine's printers. As the hermod service. First
#                                     comes a line of digits, how many bytes it has, and then so many bytes: a stream
#                                     that ends early looks like any other end, and half a document is not printed. It
#                                     is kept in the folder until the queue has it, and each document that was printed
#                                     adds an empty line to the file 'count' there
#                                     -> ok, or 'hermod: ' and why
#   carry.sh play                     raw sound, 48000 times a second, two channels of 16 bits. In the session of whoever
#                                     is logged in at this machine
#                                     -> ok when it was played to its end, or 'hermod: ' and one of two fixed
#                                     sentences; nothing where the loan was ended
#   carry.sh show                     a picture with its sound, as an MPEG transport stream with H.264. In that session
#                                     too, and with the same answers. A screen that sleeps is woken for it, and
#                                     sleeps again when the picture is over
#   carry.sh see <video device>       what a camera of this machine sees, as an MPEG transport stream with H.264, without
#                                     sound. In a unit of the system that has that one device; nothing is read
#   carry.sh hear <sound card> <part> <plugging-in>   what a microphone hears, as raw sound in the form that 'play' takes. In
#                                     such a unit too. The card and its part by their numbers; and by its bus and its
#                                     number there, which plugging-in it was: the number of a card that is pulled out is
#                                     given to the next one, and that is not listened to. 0 for one that is built in
#   carry.sh tell <camera|microphone> <digits> <session>, untell …   a notice, in the session of whoever is logged in, that one of
#                                     this machine is used; and in its place that it is not any more. The digits are
#                                     the loan's, and nothing else is said of it. The session keeps two notices of one
#                                     account apart
#   carry.sh closed-off <folder> <device> <a file elsewhere> <network> <folders of others>   what a unit that is to have nothing of this machine can
#                                     do all the same, said by the number with which this ends, for devices.sh: 40 and
#                                     nothing; 1 more where it opened the device, 2 where it is in that network, 4 where it
#                                     opened that file to write, or could make one where every account may (/dev/shm,
#                                     /run/lock, /var/lock), or where the disk is not there to
#                                     be read only, or /tmp and the like are those of everybody; and 8 where it saw anything of /run but its own folder. Any
#                                     other end is that it could not be tried
#
# Nothing of what arrives is ever a word of a command: it is a program's input, or the content of a file whose name was
# made here. What a program here says of itself is not passed on, because it names things of this machine.
set -eu
PATH=/usr/bin:/bin
LC_ALL=C
export PATH LC_ALL
umask 077 # what arrives is for nobody else here to read
# For a test, the programs can be others and the most of a document less, where this runs in a space of its own
# (unshare -r). On a machine as it is they cannot, whatever the environment of whoever starts this says.
{ read -r a b c < /proc/self/uid_map; } 2>/dev/null && [ "$a $b $c" != "0 0 4294967295" ] || unset HERMOD_LP HERMOD_PWCAT HERMOD_MPV HERMOD_MOST HERMOD_LEAST HERMOD_LP_TIME HERMOD_KEYS HERMOD_FFMPEG HERMOD_ARECORD HERMOD_NOTIFY_SEND HERMOD_SYS HERMOD_WHOLE_RUN HERMOD_FOR_ALL HERMOD_MOUNTS HERMOD_XSET
lp=${HERMOD_LP:-/usr/bin/lp}
pwcat=${HERMOD_PWCAT:-/usr/bin/pw-cat}
mpv=${HERMOD_MPV:-/usr/bin/mpv}
ffmpeg=${HERMOD_FFMPEG:-/usr/bin/ffmpeg}
arecord=${HERMOD_ARECORD:-/usr/bin/arecord}
notify_send=${HERMOD_NOTIFY_SEND:-/usr/bin/notify-send}
sys=${HERMOD_SYS:-/sys}
whole_run=${HERMOD_WHOLE_RUN:-/run}
for_all=${HERMOD_FOR_ALL:-/dev/shm /run/lock /var/lock}
mounts=${HERMOD_MOUNTS:-/proc/self/mountinfo}
most=${HERMOD_MOST:-100000000} # 100 MB
least=${HERMOD_LEAST:-1000000} # so many kB stay free where documents are held: the service keeps its own things there too
lp_time=${HERMOD_LP_TIME:-120}
keys=${HERMOD_KEYS:-/opt/hermod/show-keys.conf}
xset=${HERMOD_XSET:-/usr/bin/xset}

no() { echo "hermod: $*"; exit 1; } # to whoever sent it, in one line

# The same while more is still on its way: that is let in and thrown away, for a moment, because whoever sends reads why
# only when they have sent it all.
no_more() { echo "hermod: $*"; timeout --foreground 20 head -c "$most" > /dev/null 2>&1 || true; exit 1; }

# To whoever runs this machine, in its log, and not whose it was. Whoever sent it is told that much and no more: what
# the player said of it names things of this machine.
failed() { echo "hermod: what plays or shows here ended with an error" >&2; ended_early "hermod: it could not be played or shown there"; exit 1; }

# Why a stream ends before all of it came. What is still on its way is let in and thrown away until whoever sends has read this
# and stops, for twenty seconds at most: a connection that is closed on something unread breaks, and what was said in it is lost.
ended_early() { echo "$1"; timeout --foreground 20 cat > /dev/null 2>&1 || true; }

# What sends ends so also when whoever received it has gone, which is no fault. So this says no more than that.
over() { echo "hermod: what sends from here has ended: nobody receives it any more, or it could not be used" >&2; exit 1; }

see() {
  case "$1" in video[0-9]|video[0-9][0-9]|video[0-9][0-9][0-9]) ;; *) no "that is not a video device" ;; esac
  "$ffmpeg" -loglevel error -f v4l2 -framerate 25 -video_size 1280x720 -i "/dev/$1" -an -vf "scale=trunc(iw/2)*2:trunc(ih/2)*2" \
    -c:v libx264 -preset veryfast -tune zerolatency -pix_fmt yuv420p -g 50 -f mpegts - </dev/null 2>/dev/null || over
}

hear() { # <card> <part> <plugging-in>
  for k in "$1" "$2"; do case "$k" in [0-9]|[0-9][0-9]) ;; *) no "that is not a sound card" ;; esac; done
  case "$3" in 0) ;; [0-9]*-*[0-9]) case "$3" in *[!0-9-]*|*-*-*) no "that is not a sound card" ;; esac ;; *) no "that is not a sound card" ;; esac
  if [ "$3" != 0 ]; then
    at=$sys/class/sound/card$1/device/..
    [ "$(cat "$at/busnum" 2>/dev/null)-$(cat "$at/devnum" 2>/dev/null)" = "$3" ] || over
  fi
  # plughw is the same device as hw, with what it records brought into this form: many microphones have one channel, or
  # another rate, and hw alone refuses those.
  "$arecord" -q -D "plughw:$1,$2" -f S16_LE -r 48000 -c 2 -t raw </dev/null 2>/dev/null || over
}

notice() { # <tell|untell> <camera|microphone> <digits> <session>
  case "$2" in camera|microphone) ;; *) no "that is not said" ;; esac
  case "$3" in ""|*[!0-9]*) no "that is not a loan" ;; esac
  case "${XDG_RUNTIME_DIR:-}" in /*) ;; *) no "there is no session here" ;; esac
  case "$4" in ""|*[!A-Za-z0-9_-]*) no "that is not a session" ;; esac
  kept=$XDG_RUNTIME_DIR/hermod-notice-$3-$4 # by the session too: one account may have two, and each has its own notice
  if [ "$1" = tell ]; then # it stays until it is put away, and its number is kept so that it can be replaced
    # An older one knows no numbers: then it is shown all the same, and a second one says when it is over.
    if ! timeout 4 "$notify_send" --help 2>/dev/null </dev/null | grep -q -e --print-id; then
      timeout 4 "$notify_send" --urgency=critical --app-name=Hermod "A $2 of this machine is being used through Hermod. To end it: hermod mine" >/dev/null 2>&1 || exit 1
      echo none > "$kept"
      return 0
    fi
    id=$(timeout 4 "$notify_send" --print-id --urgency=critical --app-name=Hermod "A $2 of this machine is being used through Hermod. To end it: hermod mine" 2>/dev/null) || exit 1
    case "$id" in ""|*[!0-9]*) exit 1 ;; esac
    echo "$id" > "$kept"
  else
    id=
    read -r id < "$kept" || true
    rm -f "$kept"
    case "$id" in
      none) timeout 4 "$notify_send" --urgency=normal --app-name=Hermod "The $2 of this machine is not used through Hermod any more." >/dev/null 2>&1 || exit 1; return 0 ;;
      ""|*[!0-9]*) exit 1 ;;
    esac
    timeout 4 "$notify_send" "--replace-id=$id" --urgency=low --expire-time=5000 --app-name=Hermod "The $2 of this machine is not used through Hermod any more." >/dev/null 2>&1 || exit 1
  fi
}

# Whether anything of /run is seen here but the way to its own folder, which is all that is to be there: a socket of another
# program that is seen can be asked for something. An empty folder that some versions of systemd put into the /run of
# every unit (systemd/incoming, for what is handed in later) is nobody's: <its own folder>
sees_others() {
  case "$1" in "$whole_run"/*) ;; *) return 0 ;; esac
  [ -r "$whole_run" ] || return 0 # what cannot be looked at is not said to be empty
  in=$whole_run; way=${1#"$whole_run"/}
  while :; do
    next=${way%%/*}
    for e in "$in"/* "$in"/.[!.]* "$in"/..?*; do
      { [ -e "$e" ] || [ -L "$e" ]; } && [ "${e##*/}" != "$next" ] || continue
      if [ "$e" = "$whole_run/systemd" ] && [ -r "$e" ] && [ "$(ls -A "$e")" = incoming ] && [ -r "$e/incoming" ] && [ -z "$(ls -A "$e/incoming")" ]; then continue; fi
      return 0
    done
    [ "$way" != "$next" ] || return 1
    in=$in/$next; way=${way#*/}
  done
}

# <its folder> <device> <a file in /run, which it could write if it saw it> <the network of the machine's first program>
# <which folders /tmp and the like are for that program: /tmp=<device>:<number>, and so on, each with a comma after it>
closed_off() {
  ( : > "$1/x" ) 2>/dev/null || exit 1 # where it cannot write into its own folder, that it cannot elsewhere says nothing
  could=40
  if ( : <> "$2" ) 2>/dev/null; then could=$((could + 1)); fi
  net=$(readlink /proc/self/ns/net 2>/dev/null) || net=
  if [ -z "$net" ] || [ "$net" = "$4" ]; then could=$((could + 2)); fi # also where it does not know its own
  writes=
  if ( : >> "$3" ) 2>/dev/null; then writes=yes; fi
  # The places where every account may make a file. Whether it might is asked of the system as well: a place that somebody
  # has filled up takes no file, and is not closed off by that.
  for d in $for_all; do
    if [ -w "$d" ]; then writes=yes; fi
    if made=$(mktemp "$d/hermod-try.XXXXXXXXXX" 2>/dev/null); then writes=yes; rm -f "$made"; fi
  done
  # The disk itself is there to be read only: a place on it that every account may write is not looked for, but this.
  awk '$5 == "/" { how = $6 } END { exit !(("," how ",") ~ /,ro,/) }' "$mounts" 2>/dev/null || writes=yes
  # /tmp and the like can be written, and are its own: not the folders that everybody else has there.
  for d in $(echo "$5" | tr ',' ' '); do
    [ "${d%%=*}=$(stat -L -c %d:%i "${d%%=*}" 2>/dev/null)" != "$d" ] || writes=yes
  done
  [ -z "$writes" ] || could=$((could + 4))
  if sees_others "$1"; then could=$((could + 8)); fi
  exit $could
}

print() {
  [ $# -eq 1 ] || [ $# -eq 2 ] || no "say to which queue"
  queue=$1; folder=${2:-/tmp}
  case "$queue" in ""|*[!A-Za-z0-9_-]*) no "that is not the name of a queue" ;; esac
  [ ${#queue} -le 64 ] || no "that is not the name of a queue"
  case "$folder" in *[!A-Za-z0-9/._-]*) no "it cannot be printed there now" ;; /*) ;; *) no "it cannot be printed there now" ;; esac
  size=; digits=0
  while :; do # one byte at a time, so that nothing of the document is taken for the line before it
    c=$(timeout --foreground 30 dd bs=1 count=1 2>/dev/null) || no "it did not come to its end"
    case "$c" in "") break ;; [0-9]) ;; *) no_more "what came did not say first how much it is" ;; esac
    digits=$((digits + 1))
    [ $digits -le 20 ] || no_more "what came did not say first how much it is"
    size=$size$c
  done
  [ -n "$size" ] || no "nothing came to be printed"
  [ "$size" -le "$most" ] 2>/dev/null || no_more "that is more than a printer here takes at once"
  [ "$size" -gt 0 ] || no "nothing came to be printed"
  free=$(df -Pk "$folder" 2>/dev/null | awk 'NR == 2 { print $4 }')
  [ "$free" -ge "$least" ] 2>/dev/null || no_more "there is too little room on that machine to hold a document now"
  file=
  trap '[ -z "$file" ] || rm -f "$file"' EXIT
  trap 'exit 1' HUP INT TERM PIPE # the loan was ended: what came of it is not printed, and goes
  file=$(mktemp "$folder/document.XXXXXXXXXX" 2>/dev/null) || no_more "it cannot be printed there now"
  # What is started here stays in the group of what listens (--foreground), and so ends with the loan.
  timeout --foreground -k 5 600 head -c "$size" > "$file" 2>/dev/null || no "it did not come to its end"
  [ "$(wc -c < "$file")" -eq "$size" ] || no "it did not come to its end"
  more=$(timeout --foreground 30 head -c 1 2>/dev/null | wc -c)
  [ "$more" -eq 0 ] || no_more "more came than was said"
  timeout --foreground -k 5 "$lp_time" "$lp" -d "$queue" -t hermod "$file" </dev/null >/dev/null 2>&1 || no "the printer there did not take it"
  [ $# -eq 1 ] || echo >> "$folder/count"
  echo ok
}

case "${1:-}:$#" in
  print:*) shift; print "$@" ;;
  # Whoever sent it is told when it was played to its end. Ended with the loan, this ends too, and says nothing: that is
  # how they know that it was taken back.
  play:1) "$pwcat" --playback --raw --format s16 --rate 48000 --channels 2 - >/dev/null 2>&1 || failed; echo ok ;;
  # No settings, no scripts and no keys but those that end it; one container, one kind of picture and three of sound: the
  # '-' at the end of each list is what leaves out every other, which without it are tried after those. No subtitles,
  # which no list holds back, and nothing that would have it open anything but its input. It holds off the screen saver
  # while it shows, and with it the lock: a film that goes dark is none. Whoever sets a machine up is told.
  #
  # A screen that sleeps is woken first: the player by itself wakes it some seconds into the picture, and in a way that
  # the session does not hear of, so that the screen then stays lit until somebody comes. When the picture is over, the
  # screen sleeps again as it did. Not where it was ended at this machine, with a key or because the loan was ended
  # ('hermod mine' is one way): somebody may sit there, and it then sleeps by the machine's own rule, which holds again
  # because the session knows that its screen is lit. Only in a session of X; elsewhere it is as the player leaves it.
  show:1)
    slept=
    if [ -n "${DISPLAY:-}" ] && [ -x "$xset" ]; then
      case "$(timeout -k 1 3 "$xset" q 2>/dev/null | grep 'Monitor is' || true)" in
        *"Monitor is Off"*) slept=off ;;
        *"Monitor is in Standby"*) slept=standby ;;
        *"Monitor is in Suspend"*) slept=suspend ;;
      esac
      [ -z "$slept" ] || timeout -k 1 3 "$xset" dpms force on >/dev/null 2>&1 || true
    fi
    here=
    trap 'here=yes' HUP INT TERM
    ended=0
    "$mpv" --no-config --no-terminal --fs --no-osc --no-input-default-bindings "--input-conf=$keys" --no-input-terminal \
      --ytdl=no --load-scripts=no --autoload-files=no --sid=no --demuxer=lavf --demuxer-lavf-format=mpegts --vd=h264,- \
      --ad=aac,mp3,opus,- --profile=low-latency - >/dev/null 2>&1 || ended=$?
    # 4, and anything above 128, is a signal: the loan was ended. 9 is a key of show-keys.conf.
    [ -z "$here" ] && [ "$ended" -ne 4 ] && [ "$ended" -le 128 ] || exit 0
    [ "$ended" -ne 9 ] || { ended_early "hermod: somebody at that machine ended it"; exit 0; }
    [ -z "$slept" ] || timeout -k 1 3 "$xset" dpms force "$slept" >/dev/null 2>&1 || true
    [ "$ended" -eq 0 ] || failed
    echo ok ;;
  see:2) see "$2" ;;
  hear:4) hear "$2" "$3" "$4" ;;
  tell:4|untell:4) notice "$@" ;;
  closed-off:6) closed_off "$2" "$3" "$4" "$5" "$6" ;;
  *) no "carry.sh print <queue> [folder], play, show, see <video device>, hear <sound card> <part> <plugging-in>, tell or untell <camera|microphone> <digits> <session>, or closed-off <folder> <device> <a file elsewhere> <network> <folders of others>" ;;
esac
