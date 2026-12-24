#!/bin/sh
# Lending a device that is plugged into this machine to another machine of the house, and borrowing one: the few
# things of it that need root. The hermod service has no right to any of them, and gets none by this. This stands beside
# it: the system starts it as root for one request, behind a socket that only the service's group reaches, on a machine
# where whoever runs it said that it lends or borrows devices.
#
# Whoever runs the machine, as root ('hermod lend' and 'hermod borrows' run these over SSH):
#   devices.sh setup lend [usb|printer|speakers|screen|camera|microphone]
#                                              that this machine lends devices, and what such a device
#                                              needs: a USB device unless something else was said. For a printer
#                                              nothing is done as root when it is lent, so what it needs is brought, and
#                                              no way in is made
#   devices.sh setup borrow [any]              or that it borrows them, of the kinds that are taken without more, or with
#                                              'any' of any kind but those that are never taken. Each is written down
#                                              where root alone writes, and the way in does only what was said there. Both
#                                              bring socat, openssl and usbip from the machine's own archive where they are
#                                              missing; for what is no USB device, in the place of usbip, cups-client,
#                                              pipewire-bin or mpv; for a camera ffmpeg, for a microphone alsa-utils, and
#                                              for both libnotify-bin. It loads no part of the kernel and starts nothing yet.
#   devices.sh add <name> usb <maker:product> [any]   that this device may be lent, under that name; with 'any' also
#                                              when it is of a kind that is lent only when whoever runs the machine says so
#   devices.sh add <name> speakers, or screen  that this machine's sound, or its screen with its sound, may be lent
#   devices.sh add <name> camera <video device>          that somebody's camera may be lent: which it is now, as the system
#                                              names it, such as video0
#   devices.sh add <name> microphone <sound card>        and a microphone, as ALSA names it for recording, by the card's id:
#                                              hw:Webcam,0. What is written down is not that name, which another may have
#                                              after the next start, but the place where it is plugged in (a port for USB 2
#                                              is another than the one for USB 3 with its number), its maker and
#                                              product, and its serial number if it says one; only what fits in all of
#                                              that is it -> ok, and what was written.
#                                              Whose either is, is not here: the service knows it
#   devices.sh undo <name>                     as it was before the last add of a camera or a microphone under that name
#   devices.sh try                             whether what sends from a camera or a microphone that this machine lends can still
#                                              be closed off, tried now where Hermod, the kernel or systemd is another than
#                                              when it was tried last; else that is done at the next loan -> ok
#   devices.sh drop <name>                     no more
#   devices.sh remove                          everything that this made, and exactly the packages that came with it
#   devices.sh came-with <before> <after> <plan>   which packages came with it: for the test of that
#
# What the service asks, through /run/hermod-devices.sock (devices.sh serve, started by the system for one request):
#   usb-lend <name>                            the device of that name is taken from this machine for a loan
#                                              -> its bus id, and the socket at which it is handed over here
#   usb-back <name>                            and given back to this machine -> ok
#   usb-take <way> <bus id> <any|known>        at the borrowing machine: what comes through the way of a loan is made a
#                                              device here, if it is what may come -> its bus id here
#   usb-give <way>                             and let go again -> ok
#   seat-lend <name>                           the speakers or the screen of that name: what plays or shows is started in the
#                                              session of whoever is logged in at this machine, and waits at a socket
#                                              -> that socket, which root and the service reach
#   seat-back <name>                           and ended again -> ok
#   sense-lend <name> <what it is>             the camera or the microphone of that name: what sends from it is started as a
#                                              unit of the system that has this one device and nothing else, and waits at a
#                                              socket; whoever is logged in at the machine is told, and where they
#                                              cannot be, it is not lent
#                                              -> that socket, which root and the service reach
#   sense-back <name>                          and ended again -> ok
# What lends only where this machine was set up to lend, what takes only where it was set up to borrow; and 'any' only
# where that was said there too. A refusal is one line: "hermod: " and why.
#
# Speakers and a screen belong to whoever is logged in at the machine, and what plays or shows runs as them, in their
# session, with no more rights than they have. Who that is, the system says (loginctl), and nobody who asks. What runs
# there is one fixed command (carry.sh), which reads a stream and does one thing with it.
#
# A camera and a microphone are lent also where nobody is logged in, so what sends from them is in nobody's session: it
# is a unit of the system under an account that exists only while it runs, with the one device that root wrote down.
# Whoever has the service's account has these cameras and microphones: this cannot know whether somebody was given one,
# and lends it whenever the service asks. What it does see to by itself, and does not leave to the service: that whoever is
# logged in at the machine is told, or it is not lent; that whoever comes later is told, by a unit of root's that looks
# every minute; and a line in the system's log at the beginning and at the end.
#
# Names and numbers only. Nothing of a request is run, and nothing that a request says reaches a command but what
# matched a strict pattern first. Which device a name is, root alone writes down. One request at a time, and none for
# longer than a little while; of what is sent one line is read, no longer than a request can be and for no longer than
# a moment, and nothing that runs here reads what else was sent.
#
# What is never lent and never taken, whatever anybody says: anything with a keyboard, a mouse or the like in it (an
# interface of class 03); a hub (09); a part for wireless such as Bluetooth (e0), through which the machine's own
# keyboard may go; a reader for smart cards (0b), in which somebody's card may be; and, as the USB device that it is, a
# camera or a microphone (video, 0e or 10, and sound that records): they are a person's, and lent under rules of their own
# ('add <name> camera', 'add <name> microphone'). Not lent either: a disk that is in use here, nor what this machine's network goes out through. Lent and taken without more: storage, printers,
# pictures and sound that only plays. Anything else is lent only where whoever runs the lending machine said so for that
# device, and taken only where whoever runs the borrowing machine said so when it was set up, and the person who borrows
# it says so too. At a machine that borrows, the kernel listens to nothing that arrives until what it says that it is was
# read; and then to each part of it only if every driver here that would take that part is one for what is taken without
# more, or, where any kind is taken, is none for keyboards, mice and the like. A device is judged by those drivers, and
# not by the class that it claims: the kernel gives a part to a driver by its maker and product as well.
#
# Every program that this runs and every place that it reads can be put elsewhere for a test, by the variables below;
# the system starts it with none of them set, and as the machine's own root it drops them.
set -eu
PATH=/usr/sbin:/usr/bin:/sbin:/bin
LC_ALL=C
export PATH LC_ALL
umask 022

serving=
no() { # why not, in words, on one line; to whoever asked
  if [ -n "$serving" ]; then echo "hermod: $*"; exit 0; fi
  echo "hermod: $*" >&2
  exit 1
}

# Which packages came with this: those that are there now and were not before, and that apt itself said it would bring
# new. Only these are ever taken away again (as rooms.sh does, for the same reasons).
came_with() { # <names before> <names after> <names that apt said it would bring new>
  b=$(mktemp); a=$(mktemp); p=$(mktemp)
  sort -u "$1" > "$b"; sort -u "$2" > "$a"; sort -u "$3" > "$p"
  comm -13 "$b" "$a" | comm -12 - "$p"
  rm -f "$b" "$a" "$p"
}
[ "${1:-}" != came-with ] || { came_with "$2" "$3" "$4"; exit 0; }

# As the machine's own root it takes none of the words by which a test puts something else in the place of its programs and
# places, whatever its environment says; only where it runs as a pretend root in a space of its own (unshare -r).
{ read -r a b c < /proc/self/uid_map; } 2>/dev/null && [ "$a $b $c" != "0 0 4294967295" ] || for v in $(env | sed -n 's/^\(HERMOD_[A-Z_]*\)=.*/\1/p'); do unset "$v"; done

sys=${HERMOD_SYS:-/sys}
proc=${HERMOD_PROC:-/proc}
# Which device each name is, what this machine was set up for, and what came with this: written by root alone. Not under
# /etc/hermod, which is the service's own: there it could put another directory in the place of this one, and root's
# writing would go there.
list=${HERMOD_LIST:-/etc/hermod-devices}
lib=${HERMOD_LIB:-/var/lib/hermod}
run=${HERMOD_RUN:-/run/hermod-devices}
units=${HERMOD_UNITS:-/etc/systemd/system}
rules=${HERMOD_RULES:-/etc/udev/rules.d}
socket=${HERMOD_SOCKET:-/run/hermod-devices.sock}
# Where the sockets are at which speakers and a screen wait for what they play and show. Not in $run: whoever is logged
# in has to come as far as the folder of the loan, and $run is not theirs to enter.
seats=${HERMOD_SEATS:-/run/hermod-seats}
carry=${HERMOD_CARRY:-/opt/hermod/carry.sh}
systemd=${HERMOD_SYSTEMD:-/run/systemd/system}
# Where usbip writes down, at the borrowing machine, what it attached: the only place that what carries a borrowed
# device writes to, besides the kernel's own files.
vhci_state=${HERMOD_VHCI_STATE:-/run/vhci_hcd}
account=${HERMOD_ACCOUNT:-hermod}
kernel=${HERMOD_KERNEL:-$(uname -r)}
# The kernel's own lists of its drivers: which would take what, and where each lies.
modules=${HERMOD_MODULES:-/lib/modules/$kernel}
# For so long, in seconds, a request may be at work, waiting for the one before it included; the service waits a little
# longer than this and what is let go after it.
patience=${HERMOD_PATIENCE:-20}
tool() { for p in "/usr/bin/$1" "/usr/sbin/$1"; do [ ! -x "$p" ] || { echo "$p"; return 0; }; done; echo "/usr/bin/$1"; }
usbip=${HERMOD_USBIP:-$(tool usbip)}
usbipd=${HERMOD_USBIPD:-$(tool usbipd)}
modprobe=${HERMOD_MODPROBE:-/usr/sbin/modprobe}
systemctl=${HERMOD_SYSTEMCTL:-/usr/bin/systemctl}
systemd_run=${HERMOD_SYSTEMD_RUN:-/usr/bin/systemd-run}
unshare=${HERMOD_UNSHARE:-/usr/bin/unshare}
setpriv=${HERMOD_SETPRIV:-/usr/bin/setpriv}
ip=${HERMOD_IP:-/usr/sbin/ip}
socat=${HERMOD_SOCAT:-/usr/bin/socat}
openssl=${HERMOD_OPENSSL:-/usr/bin/openssl}
blkid=${HERMOD_BLKID:-$(tool blkid)}
udevadm=${HERMOD_UDEVADM:-$(tool udevadm)}
loginctl=${HERMOD_LOGINCTL:-/usr/bin/loginctl}
chown=${HERMOD_CHOWN:-/usr/bin/chown}
stat=${HERMOD_STAT:-/usr/bin/stat}
lp=${HERMOD_LP:-/usr/bin/lp}
pwcat=${HERMOD_PWCAT:-/usr/bin/pw-cat}
mpv=${HERMOD_MPV:-/usr/bin/mpv}
ffmpeg=${HERMOD_FFMPEG:-/usr/bin/ffmpeg}
arecord=${HERMOD_ARECORD:-/usr/bin/arecord}
notify_send=${HERMOD_NOTIFY_SEND:-/usr/bin/notify-send}
perl=${HERMOD_PERL:-/usr/bin/perl}
dev=${HERMOD_DEV:-/dev}
self=${HERMOD_SELF:-/opt/hermod/devices.sh}
scripts=${HERMOD_SCRIPTS:-/opt/hermod} # where the two scripts lie that a trial was made with
looks_every=${HERMOD_LOOKS_EVERY:-10}
who_every=${HERMOD_WHO_EVERY:-60}
woke_after=${HERMOD_WOKE_AFTER:-60}
waits_for_turn=${HERMOD_WAITS_FOR_TURN:-10}
setfacl=${HERMOD_SETFACL:-/usr/bin/setfacl}
apt=${HERMOD_APT:-/usr/bin/apt-get}
dpkg_query=${HERMOD_DPKG_QUERY:-/usr/bin/dpkg-query}
drivers=$sys/bus/usb/drivers/usbip-host
# Where what hands over USB devices has its socket: a folder of its own. It is root in a sandbox, and another machine speaks to
# it; beside its socket it can write nothing of what root keeps in $run.
handing=$run/handing
ends=$(( $(date +%s) + patience ))

[ "$(id -u)" = 0 ] || no "this needs root"

# ── words, each looked at before anything is done with it ──

is_name() { # a device's name: small letters, digits and dashes, from 2 to 31, beginning with a letter; and no word that says something else after a machine
  case "$1" in [a-z]*) ;; *) return 1 ;; esac
  case "$1" in *[!a-z0-9-]*) return 1 ;; esac
  [ ${#1} -ge 2 ] && [ ${#1} -le 31 ] || return 1
  case "$1" in models|cards|storage|rooms|hand|upkeep|services) return 1 ;; esac
}

is_id() { # a maker and a product, as lsusb shows them: 1d6b:0002
  case "$1" in [0-9a-f][0-9a-f][0-9a-f][0-9a-f]:[0-9a-f][0-9a-f][0-9a-f][0-9a-f]) return 0 ;; esac
  return 1
}

is_bus() { # a bus id, as the kernel names a USB device: the bus, a dash, and the ports on the way to it (3-3.5)
  case "$1" in ""|*[!0-9.-]*|-*|.*|*-|*.|*..*|*.-*|*-.*|*-*-*) return 1 ;; *-*) ;; *) return 1 ;; esac
  case "${1%%-*}" in *.*) return 1 ;; esac
  [ ${#1} -le 31 ]
}

is_way() { # the way of a loan at this machine: <the service's place>/borrowing/loan<digits>/way, and nothing else; sets $loan
  case "$1" in "$lib"/borrowing/loan*/way) ;; *) return 1 ;; esac
  l=${1#"$lib"/borrowing/}
  l=${l%/way}
  case "$l" in loan|*/*) return 1 ;; esac
  case "${l#loan}" in *[!0-9]*) return 1 ;; esac
  [ ${#l} -le 30 ] || return 1
  loan=$l
}

is_video() { # a video device, as the system names it: video0. Nothing else under /dev is one
  case "$1" in video[0-9]|video[0-9][0-9]|video[0-9][0-9][0-9]) return 0 ;; esac
  return 1
}

is_sound() { # a sound card for recording, as ALSA names it, by the card's id and the number of its part: hw:Webcam,0; sets $card and $part
  case "$1" in hw:*,*) ;; *) return 1 ;; esac
  card=${1#hw:}
  part=${card#*,}
  card=${card%%,*}
  case "$card" in [A-Za-z]*) ;; *) return 1 ;; esac # an id begins with a letter; a card's number is another card's after the next start
  case "$card" in *[!A-Za-z0-9_-]*) return 1 ;; esac
  [ ${#card} -le 15 ] || return 1
  case "$part" in [0-9]|[0-9][0-9]) return 0 ;; esac
  return 1
}

records() { # whether the sound card of that id is here and that part of it records: sets $c to the number that the card has now
  c=$(readlink "$proc/asound/$1" 2>/dev/null) || return 1
  case "$c" in card[0-9]|card[0-9][0-9]) c=${c#card} ;; *) return 1 ;; esac
  [ -d "$proc/asound/card$c/pcm${2}c" ]
}

is_account() { # the name of an account, as it may be a word of a command here
  case "$1" in [A-Za-z_]*) ;; *) return 1 ;; esac
  case "$1" in *[!A-Za-z0-9_.-]*|*.) return 1 ;; esac
  [ ${#1} -le 32 ]
}

root_alone() { # whether a file or a directory is root's alone: root's, no link, and nobody else may write it
  [ -e "$1" ] && [ ! -L "$1" ] || return 1
  o=$(stat -c %u "$1") && m=$(stat -c %a "$1") || return 1
  [ "$o" = 0 ] || return 1
  # The last two digits are what its group and everybody else may: none of them may write.
  g=${m%?}; g=${g#"${g%?}"}; e=${m#"${m%?}"}
  case "$g$e" in *[2367]*) return 1 ;; esac
}

set_up_to() { # refuses unless whoever runs this machine said, where root alone writes, that it lends, or that it borrows; sets $said to how
  said=
  if root_alone "$list" && [ -f "$list/.$1" ] && root_alone "$list/.$1"; then read -r said < "$list/.$1" || true; fi
  case "$1:$said" in
    lend:yes|borrow:known|borrow:any) ;;
    lend:*) no "this machine was not set up to lend devices" ;;
    *) no "this machine was not set up to borrow devices" ;;
  esac
}

in_time() { [ "$(date +%s)" -lt "$ends" ]; }

# A value written to a file of the kernel by a child, and waited for no longer than the time that is left: the kernel
# does what such a write sets off inside it, and a device that answers slowly could hold this, and with it every other
# request, for minutes. Whether it was written; 124 where the time ran out, and the child goes on until the kernel lets
# it, which it does at once when what it waits for is let go.
within() { # <file> <what>
  ( echo "$2" > "$1" ) </dev/null >/dev/null 2>&1 9>&- &
  child=$!
  while kill -0 "$child" 2>/dev/null; do
    in_time || return 124
    sleep 0.1
  done
  wait "$child"
}

# ── what a device says that it is ──

# Never lent and never taken, in the order in which they are said; and what is lent and taken without more. A part for
# sound that records is never either: it is a microphone, or has one.
never=" 03 09 e0 0b 0e 10 "
known=" 01 06 07 08 "
later="cameras and microphones are not lent as USB devices; they are a person's, and lent as that: hermod lend <machine> camera, or microphone"
lent_only_when_said="which is lent only when whoever runs this machine says so"
taken_only_when_said="which is taken only when whoever borrows it says so"
only_where_set_up="is taken here only where this machine was set up for it"

# What a device says that it is, from its descriptors, which the kernel reads before it listens to the device: its
# class, the class of each interface of each of its configurations, and whether a part of it for sound records. One word,
# and the class that decided: ok; never <class>, or never rec, where it is never lent or taken; more <class>, where it is
# lent or taken only when that was said; unread; or empty.
#   <known|any> <its descriptors>
judged() {
  head -c 65536 "$2" 2>/dev/null | od -An -v -tu1 | awk -v how="$1" -v never="$never" -v known="$known" '
    function hex(c) { return sprintf("%02x", c) }
    { for (i = 1; i <= NF; i++) b[n++] = $i + 0 }
    END {
      if (n < 18 || b[0] != 18 || b[1] != 1) { print "unread"; exit }
      i = 18; m = 0; ic = -1; isc = -1; rec = 0
      while (i < n) {
        l = b[i]
        if (l < 2 || i + l > n) { print "unread"; exit }
        t = b[i + 1]
        if (t == 4) { if (l < 9) { print "unread"; exit } ic = b[i + 5]; isc = b[i + 6]; f[m++] = ic }
        # What a part that controls sound says of its terminals: sound that comes in from outside (a microphone, a line
        # in: any input that is not the stream from the machine), or that goes out as a stream to the machine, records.
        else if (t == 36 && ic == 1 && isc == 1 && l >= 6 && (b[i + 2] == 2 || b[i + 2] == 3)) {
          tt = b[i + 4] + 256 * b[i + 5]
          if (b[i + 2] == 2 && (tt < 256 || tt >= 512)) rec = 1
          if (b[i + 2] == 3 && tt >= 256 && tt < 512) rec = 1
        }
        # A part that streams sound towards the machine records, unless what goes that way is only how fast a stream that
        # plays may go: marked so (its usage), or, as the older devices do, by a rate at which it is refreshed.
        else if (t == 5 && ic == 1 && isc == 2 && l >= 7 && b[i + 2] >= 128 && int(b[i + 3] / 16) % 4 != 1 && !(l >= 9 && b[i + 7] != 0)) rec = 1
        i += l
      }
      k = split(never, nv, " ")
      for (x = 1; x <= k; x++) if (hex(b[4]) == nv[x]) { print "never " nv[x]; exit }
      if (m == 0) { print "empty"; exit }
      for (x = 1; x <= k; x++) for (j = 0; j < m; j++) if (hex(f[j]) == nv[x]) { print "never " nv[x]; exit }
      if (rec) { print "never rec"; exit }
      if (how != "any") for (j = 0; j < m; j++) if (!index(known, " " hex(f[j]) " ")) { print "more " hex(f[j]); exit }
      print "ok"
    }'
}

kind() { # a class of USB, in words
  case "$1" in
    01) echo "sound" ;;
    02) echo "a modem or a network card" ;;
    03) echo "a keyboard, a mouse or the like" ;;
    05) echo "a device for force feedback" ;;
    06) echo "a camera or a scanner" ;;
    07) echo "a printer" ;;
    08) echo "storage" ;;
    09) echo "a hub" ;;
    0a) echo "the data of a modem or a network card" ;;
    0b) echo "a reader for smart cards" ;;
    0d) echo "a device for security" ;;
    0e) echo "video, such as a camera" ;;
    0f) echo "a device for health" ;;
    10) echo "sound and video, such as a camera" ;;
    dc) echo "a device for finding faults" ;;
    e0) echo "wireless, such as Bluetooth" ;;
    ef) echo "a device of more than one kind" ;;
    fe) echo "a device for its own firmware and the like" ;;
    ff) echo "of a kind that only its maker knows" ;;
    *) echo "of a kind that this does not know" ;;
  esac
}

named() { # a class, or rec, in words with its number: storage (class 08)
  case "$1" in rec) echo "sound that records, as a microphone does (class 01)" ;; *) echo "$(kind "$1") (class $1)" ;; esac
}

# ── at the machine that lends ──

listed() { # which device a name is, as root wrote it down: sets $id, and $how: any where root said it is lent whatever its kind, else known
  root_alone "$list" || no "what this machine lends is not written where root alone writes: devices.sh setup, as root"
  [ -f "$list/$1" ] || no "it is not lent from this machine"
  root_alone "$list/$1" || no "what this machine lends is not written where root alone writes: devices.sh setup, as root"
  s=; id=; how=
  read -r s id how < "$list/$1" || true
  [ "$s" = usb ] && is_id "$id" && { [ -z "$how" ] || [ "$how" = any ]; } || no "what is written here of that device is not understood"
  how=${how:-known}
}

all_of() { # the bus ids of every device here with that maker and product
  for d in "$sys"/bus/usb/devices/*; do
    b=${d##*/}
    case "$b" in usb*|*:*) continue ;; esac
    is_bus "$b" || continue
    [ "$(cat "$d/idVendor" 2>/dev/null):$(cat "$d/idProduct" 2>/dev/null)" = "$1" ] && echo "$b"
  done
  return 0
}

one_of() { # the one device here with that maker and product: sets $bus
  bus=; n=0
  for b in $(all_of "$1"); do bus=$b; n=$((n + 1)); done
  [ $n -ge 1 ] || no "it is not plugged in now"
  [ $n -eq 1 ] || no "two devices here have that maker and product, and this does not guess which of them is meant"
}

disk_in_use() { # whether a disk in a device (by its whole path) is in use here: sets $why, in words
  names=
  for b in "$sys"/class/block/*; do
    [ -e "$b" ] || continue
    r=$(readlink -f "$b") || continue
    case "$r/" in "$1"/*) names="$names ${b##*/}" ;; esac
  done
  [ -n "$names" ] || return 1
  why="a disk in it is in use here: something on it is mounted or swapped to, or something is built on it. Unmount it first"
  numbers=
  for n in $names; do
    # Something built on it: a volume of LVM, an encrypted disk that is open, RAID. Whatever it is, it is in use.
    for h in "$sys/class/block/$n/holders"/*; do [ ! -e "$h" ] || return 0; done
    [ ! -r "$sys/class/block/$n/dev" ] || numbers="$numbers $(cat "$sys/class/block/$n/dev")"
  done
  # Mounted: by its numbers, or by the name of what was mounted, because btrfs shows numbers of its own.
  awk -v names=" $names " -v numbers=" $numbers " '
    { for (i = 7; i <= NF; i++) if ($i == "-") { s = $(i + 2); sub(/.*\//, "", s); if (index(numbers, " " $3 " ") || index(names, " " s " ")) found = 1; break } }
    END { exit !found }' "$proc/self/mountinfo" 2>/dev/null && return 0
  awk -v names=" $names " 'NR > 1 { s = $1; sub(/.*\//, "", s); if (index(names, " " s " ")) found = 1 } END { exit !found }' "$proc/swaps" 2>/dev/null && return 0
  # What the kernel holds without showing it in either: a pool of ZFS, which names the pool where it is mounted and not
  # the disk; a disk of RAID or of LVM, an encrypted disk, swap, whether or not they are at work now; and btrfs, which may
  # be one of several disks of a file system of which only one is named where it is mounted.
  why="a disk in it holds what this machine may use without mounting it there (a pool, an array or a volume of disks, an encrypted disk, or swap), and that is not lent"
  for n in $names; do
    probed=$("$blkid" -p -o export "/dev/$n" 2>/dev/null 9>&-) || probed=
    t=$(echo "$probed" | sed -n 's/^TYPE=//p' | head -n 1)
    case "$t" in zfs_member|linux_raid_member|LVM2_member|crypto_LUKS|swap) return 0 ;; esac
    if [ "$t" = btrfs ]; then
      u=$(echo "$probed" | sed -n 's/^UUID=//p' | head -n 1)
      case "$u" in ""|*[!0-9a-f-]*) return 0 ;; esac
      [ ! -e "$sys/fs/btrfs/$u" ] || return 0 # the file system that it is a disk of is mounted, wherever
    fi
  done
  why="a disk in it is read through a loop device here. Take that away first"
  for f in "$sys"/class/block/loop*/loop/backing_file; do
    [ -r "$f" ] || continue
    l=$(cat "$f" 2>/dev/null) || continue
    for n in $names; do [ "$l" != "/dev/$n" ] || return 0; done
  done
  # Open in a program now, such as a virtual machine that has it for a disk of its own: as fuser would say it, by what
  # each program has open.
  why="a disk in it is open in a program here, such as a virtual machine. Close it first"
  set -f
  set --
  for n in $names; do set -- "$@" -o -lname "/dev/$n"; done
  set +f
  shift
  [ -z "$(find "$proc"/[0-9]*/fd -mindepth 1 -maxdepth 1 \( "$@" \) -print 2>/dev/null 9>&- | head -n 1)" ] || return 0
  return 1
}

network_through() { # whether this machine's network goes out through a device (by its whole path): its default route, and what that is made of
  ifs=$( { awk 'NR > 1 && $2 == "00000000" { print $1 }' "$proc/net/route"; awk '$1 ~ /^0+$/ && $2 == "00" && $NF != "lo" { print $NF }' "$proc/net/ipv6_route"; } 2>/dev/null | sort -u)
  depth=0
  while [ -n "$ifs" ] && [ $depth -lt 5 ]; do
    next=
    for i in $ifs; do
      case "$i" in */*|.|..) continue ;; esac
      d=$(readlink -f "$sys/class/net/$i/device" 2>/dev/null) || d=
      [ -z "$d" ] || case "$d/" in "$1"/*) return 0 ;; esac
      for l in "$sys/class/net/$i"/lower_*; do [ ! -e "$l" ] || next="$next ${l##*/lower_}"; done
    done
    ifs=$next
    depth=$((depth + 1))
  done
  return 1
}

# Whether a network of this machine is at work on a device (by its whole path): one of its interfaces is up, and has an
# address. The default route is not all: a tunnel that goes out through it, or a route of another table, has none.
network_up() {
  for n in "$sys"/class/net/*; do
    [ -e "$n" ] || continue
    d=$(readlink -f "$n/device" 2>/dev/null) || continue
    case "$d/" in "$1"/*) ;; *) continue ;; esac
    i=${n##*/}
    # A name that ip would read as something else is taken to be at work: it is not handed to ip.
    case "$i" in -*|*[!A-Za-z0-9_.@-]*) return 0 ;; esac
    f=$(cat "$n/flags" 2>/dev/null) || f=
    case "$f" in 0x*[13579bdfBDF]) ;; *) continue ;; esac # the lowest of its flags says that it is up
    [ -z "$("$ip" -o addr show dev "$i" 2>/dev/null 9>&-)" ] || return 0
  done
  return 1
}

lendable() { # refuses what is never lent, by what it is and by what this machine does with it: <its bus> <known|any>
  d=$sys/bus/usb/devices/$1
  real=$(readlink -f "$d") || no "it is not plugged in now"
  w=$(judged "$2" "$d/descriptors")
  case "$w" in
    ok) ;;
    "never 0e"|"never 10"|"never rec") no "it is $(named "${w#never }"): $later" ;;
    never*) no "it is $(named "${w#never }"), and that is never lent" ;;
    more*) no "it is $(named "${w#more }"), $lent_only_when_said" ;;
    *) no "what it says of itself cannot be read, and so it is not lent" ;;
  esac
  ! disk_in_use "$real" || no "$why"
  ! network_through "$real" || no "this machine's network goes out through it"
  [ "$2" = any ] || ! network_up "$real" || no "a network of this machine is at work on it, $lent_only_when_said"
}

load() { # a part of the kernel, where it is not loaded; written down if this loaded it, so that it is taken out again
  [ ! -d "$sys/module/$(echo "$1" | tr - _)" ] || return 0
  "$modprobe" "$1" >/dev/null 2>&1 9>&- || no "the part of the kernel for this, $1, cannot be loaded here"
  : > "$run/loaded/$1"
}

bound() { # whether anything is bound to what hands devices over
  for b in "$drivers"/*; do [ -e "$b" ] && is_bus "${b##*/}" && return 0; done
  return 1
}

quiet() { # what hands devices over is stopped when nothing is lent, and the part of the kernel for it goes where this loaded it
  ! bound || return 0
  "$systemctl" stop hermod-usbipd.service >/dev/null 2>&1 9>&- || true
  rm -f "$handing/usbipd.sock"
  [ ! -e "$run/loaded/usbip-host" ] || ! "$modprobe" -r usbip-host >/dev/null 2>&1 9>&- || rm -f "$run/loaded/usbip-host"
}

given_back() { # a device that is bound to what hands it over comes back to this machine and its own drivers
  [ -e "$drivers/$1" ] || { rm -f "$run/bound/$1"; return 0; }
  "$usbip" unbind -b "$1" >/dev/null 2>&1 9>&- || no "it could not be given back to this machine"
  rm -f "$run/bound/$1"
}

# usbipd hands any device that is bound to whoever reaches it, and asks nobody who they are. So it runs in a network of
# its own, where no port of this machine leads, and is reached at a socket beside it that only root and the service can
# open. It is a unit of the system's, so that it outlives the request that started it; and it reaches no more of the
# machine than it needs. usbipd and the socat by which it is reached each end the other when they end, and so the unit:
# a unit that runs is one that hands over, and one that does not is started anew.
handing_over() {
  start=yes
  if "$systemctl" is-active --quiet hermod-usbipd.service 9>&-; then
    if [ -e "$handing/usbipd.sock" ]; then start=; else "$systemctl" stop hermod-usbipd.service >/dev/null 2>&1 9>&- || true; fi
  fi
  if [ -n "$start" ]; then
    [ -d "$handing" ] && root_alone "$handing" || { rm -rf "$handing"; install -d -m 750 -o 0 -g "$account" "$handing"; } || no "the place for what hands the device over could not be made"
    rm -f "$handing/usbipd.sock" "$run/usbipd.sock" # and where an earlier version had it
    "$systemd_run" --quiet --collect --unit=hermod-usbipd --description="Hermod: what hands over the USB devices that this machine lends" \
      -p NoNewPrivileges=yes -p ProtectSystem=strict -p "ReadWritePaths=$handing" -p ProtectHome=yes -p PrivateTmp=yes \
      -p ProtectKernelModules=yes -p ProtectControlGroups=yes -p RestrictSUIDSGID=yes -p "RestrictAddressFamilies=AF_UNIX AF_INET AF_INET6 AF_NETLINK" \
      "$unshare" -n /bin/sh -c '"$1" link set lo up || exit 1
"$2" -t 3240 &
d=$!
"$3" "UNIX-LISTEN:$4,fork,unlink-early,user=root,group=$5,mode=660" TCP:127.0.0.1:3240 &
s=$!
while kill -0 "$d" 2>/dev/null && kill -0 "$s" 2>/dev/null; do sleep 1; done
kill "$d" "$s" 2>/dev/null
wait
exit 1' \
      sh "$ip" "$usbipd" "$socat" "$handing/usbipd.sock" "$account" >/dev/null 2>&1 9>&- || no "what hands the device over cannot be started"
  fi
  i=0
  while [ ! -e "$handing/usbipd.sock" ]; do
    i=$((i + 1))
    [ $i -le 50 ] && in_time || no "what hands the device over did not start"
    sleep 0.1
  done
}

usb_lend() {
  [ $# -eq 1 ] && is_name "$1" || no "that is not the name of a device"
  listed "$1"
  set_up_to lend
  one_of "$id"
  given_back "$bus" # what is left of a loan before this one is ended first: its connection, if it has one, goes with it
  # What hands devices over hands any that is bound to whoever asks for it by its bus: so one at a time, here, whatever
  # the service believes, and also when it failed to give one back.
  ! bound || no "another USB device of this machine is lent now"
  lendable "$bus" "$how"
  load usbip-host
  handing_over
  if ! "$usbip" bind -b "$bus" >/dev/null 2>&1 9>&-; then
    quiet
    no "it could not be taken from this machine"
  fi
  echo "$1" > "$run/bound/$bus"
  echo "$bus $handing/usbipd.sock"
}

usb_back() {
  [ $# -eq 1 ] && is_name "$1" || no "that is not the name of a device"
  set_up_to lend
  back "$1"
  quiet
  echo ok
}

back() { # every device that this bound for a name comes back: as it wrote down when it bound it, and as the name says now
  for f in "$run"/bound/*; do
    [ -f "$f" ] || continue
    b=${f##*/}; n=
    read -r n < "$f" || true
    [ "$n" = "$1" ] && is_bus "$b" && given_back "$b"
  done
  if [ -f "$list/$1" ] && root_alone "$list" && root_alone "$list/$1"; then
    s=; id=; rest=
    read -r s id rest < "$list/$1" || true
    if is_id "$id"; then for b in $(all_of "$id"); do given_back "$b"; done; fi
  fi
  return 0
}

# ── speakers and a screen, at the machine that lends ──

# How long a step may take: its own time, or what is left of the time for the whole request if that is less; so that the
# service, which waits a little longer than that, never takes for failed what is still being started here. What was begun
# is undone in the few seconds after. Sets $t, and says no where nothing is left.
late=0
spare() { # <its own seconds>
  t=$((ends + late - $(date +%s)))
  [ $t -le "$1" ] || t=$1
  [ $t -ge 1 ]
}

says_state() { # what the system answers when it is asked whether a unit runs: sets $state to that word, or to nothing where it did not say
  state=
  spare 2 || return 0
  state=$(timeout -k 1 "$t" "$systemctl" "$@" 2>/dev/null 9>&-) || true
}

nobody_there="nobody is logged in at this machine, and its screen and its sound are theirs"

at_the_machine() { # whoever is logged in at the machine itself, and has a desktop there: sets $who and $number
  who=; number=; n=0
  for i in $(spare 3 && timeout -k 1 "$t" "$loginctl" list-sessions --no-legend 2>/dev/null 9>&- | awk '{ print $1 }'); do
    case "$i" in ""|-*|*[!A-Za-z0-9_-]*) continue ;; esac
    said_of=$(spare 3 && timeout -k 1 "$t" "$loginctl" show-session "$i" -p Name -p User -p Seat -p Class -p State -p Type 2>/dev/null 9>&-) || continue
    # A session at the machine, and not one that came over SSH; a person's, and not the screen that asks for a password;
    # the one that is in front, where more than one is logged in.
    for want in Seat=seat0 Class=user State=active; do printf '%s\n' "$said_of" | grep -qx "$want" || continue 2; done
    printf '%s\n' "$said_of" | grep -qxE 'Type=(x11|wayland)' || continue
    u=$(printf '%s\n' "$said_of" | sed -n 's/^User=//p')
    case "$u" in ""|*[!0-9]*) continue ;; esac
    [ ${#u} -le 10 ] && [ "$u" -ge 1000 ] || continue
    who=$(printf '%s\n' "$said_of" | sed -n 's/^Name=//p'); number=$u; n=$((n + 1))
  done
  [ $n -ge 1 ] || no "$nobody_there"
  [ $n -eq 1 ] || no "more than one person is logged in at the front of this machine, and this does not guess whose it is"
  is_account "$who" || no "the name of the account that is logged in at this machine is one that this cannot use"
}

# What plays or shows for that name is ended, in the session in which it was started, and its place goes. Whether it has
# ended, by a clear answer of the system: where none came, it may still run, and is asked for again. Where that person's
# own manager of units runs no more, they have logged out and took it with them; that is asked first, because asking
# their manager for anything would log them in again. In its place there is one socket, and no more is taken away.
seat_ended() {
  w=; nr=; u=; d=
  if [ -f "$run/seated/$1" ]; then read -r w nr u d < "$run/seated/$1" || true; fi
  case "$u" in "hermod-play-$1"|"hermod-show-$1") ;; *) u= ;; esac
  case "$nr" in ""|*[!0-9]*) u= ;; esac
  case "$d" in "$seats/$1".*) case "${d#"$seats/"}" in *[!A-Za-z0-9.-]*) d= ;; esac ;; *) d= ;; esac
  if [ -n "$u" ] && is_account "$w"; then
    says_state is-active "user@$nr.service"
    case "$state" in
      active|activating|reloading)
        ! spare 5 || timeout -k 1 "$t" "$systemctl" --user "--machine=$w@.host" stop "$u.service" >/dev/null 2>&1 9>&- || true
        says_state --user "--machine=$w@.host" is-active "$u.service"
        case "$state" in inactive|failed|unknown) ;; *) return 1 ;; esac ;;
      inactive|failed|unknown) ;;
      *) return 1 ;;
    esac
  fi
  if [ -n "$d" ] && [ -d "$d" ]; then
    rm -f "$d/in"
    rmdir "$d" 2>/dev/null || true # something else was put in it: it stays until the machine starts again, and is in nobody's way
  fi
  rm -f "$run/seated/$1"
}

seat_refused() { # what was begun for a name is undone, and why it did not begin: <name> <why>
  late=6
  seat_ended "$1" || true
  no "$2"
}

seat_lend() {
  [ $# -eq 1 ] && is_name "$1" || no "that is not the name of a device"
  root_alone "$list" || no "what this machine lends is not written where root alone writes: devices.sh setup, as root"
  [ -f "$list/$1" ] || no "it is not lent from this machine"
  root_alone "$list/$1" || no "what this machine lends is not written where root alone writes: devices.sh setup, as root"
  s=; more=
  read -r s more < "$list/$1" || true
  case "$s:$more" in
    speakers:) does=play; memory=64M; tasks=16 ;;
    # A player that decodes a film and draws it needs a good deal more than one that passes sound on.
    screen:) does=show; memory=1G; tasks=256 ;;
    *) no "what is written here of that device is not understood" ;;
  esac
  set_up_to lend
  seat_ended "$1" || no "what played or showed here before could not be ended" # what is left of a loan before this one
  at_the_machine
  if [ "$does" = show ]; then
    { spare 5 && timeout -k 1 "$t" "$systemctl" --user "--machine=$who@.host" show-environment; } 2>/dev/null 9>&- | grep -qE '^(DISPLAY|WAYLAND_DISPLAY)=.' \
      || no "the session of whoever is logged in at this machine shows no screen that a program of its own reaches"
  fi
  in_time || no "it took too long to find who is logged in at this machine"
  [ -e "$seats" ] || mkdir -m 711 "$seats"
  root_alone "$seats" && [ -d "$seats" ] || no "$seats is not root's alone"
  unit=hermod-$does-$1
  # Theirs, so that what runs as them can make its socket there; and of the service's group, which the socket gets from
  # the folder, so that the service reaches it. Nobody else does.
  # A new one for each loan: whatever they leave in it is not in the way of the next.
  at=$(mktemp -d "$seats/$1.XXXXXXXXXX" 2>/dev/null) || no "the place for it could not be made"
  echo "$who $number $unit $at" > "$run/seated/$1"
  { "$chown" "$number:$account" "$at" && chmod 2750 "$at"; } 2>/dev/null || seat_refused "$1" "the place for it could not be made"
  # Ended by the loan is how it always ends (143), and no failure in that person's log. Its socket it leaves where it
  # is, in a folder that is root's by then and that root takes away.
  # It waits for minutes after one side has said all it has: what was sent is still being played then, and without this
  # socat ends everything half a second after the last of it arrived.
  # It ends by itself a little after the longest loan, should nobody be there any more who ends it.
  spare 8 || seat_refused "$1" "it took too long to find who is logged in at this machine"
  timeout -k 1 "$t" "$systemd_run" --quiet --user "--machine=$who@.host" --collect "--unit=$unit" --description="Hermod: what another machine of the house plays or shows here" \
    -p "MemoryMax=$memory" -p "TasksMax=$tasks" -p NoNewPrivileges=yes -p TimeoutStopSec=3 -p RuntimeMaxSec=12h10min -p SuccessExitStatus=143 \
    "$socat" -t 600 "UNIX-LISTEN:$at/in,mode=660,unlink-early,unlink-close=0,fork,max-children=1" "EXEC:/bin/sh $carry $does" >/dev/null 2>&1 9>&- \
    || seat_refused "$1" "what plays or shows could not be started in the session of whoever is logged in"
  i=0
  while [ ! -S "$at/in" ] || [ "$(stat -c %a "$at/in" 2>/dev/null)" != 660 ]; do # the mode is the last that socat does to it
    i=$((i + 1))
    [ $i -le 50 ] && in_time || seat_refused "$1" "what plays or shows did not start in the session of whoever is logged in"
    sleep 0.1 9>&-
  done
  # From here on the folder is root's: whoever is logged in could otherwise put a link in the place of the socket, and
  # the service would carry what arrives to wherever that leads. What is there now is looked at only after that.
  "$chown" "0:$account" "$at" 2>/dev/null && chmod 750 "$at" || seat_refused "$1" "the place for it could not be closed"
  [ -S "$at/in" ] && [ ! -L "$at/in" ] && [ "$("$stat" -c %u "$at/in" 2>/dev/null)" = "$number" ] || seat_refused "$1" "what plays or shows did not start as it should"
  echo "$at/in"
}

seat_back() {
  [ $# -eq 1 ] && is_name "$1" || no "that is not the name of a device"
  set_up_to lend
  seat_ended "$1" || no "what plays or shows here could not be ended"
  echo ok
}

# ── a camera and a microphone, at the machine that lends ──

is_known() { # what root wrote down that a camera or a microphone is: <where it is plugged in>/<maker:product>/<its serial number, or ->/<its part>; sets $part
  place=${1%%/*}; rest=${1#*/}
  ids=${rest%%/*}; rest=${rest#*/}
  serial=${rest%%/*}; part=${rest#*/}
  [ "$place/$ids/$serial/$part" = "$1" ] || return 1
  [ "$ids" = - ] || is_id "$ids" || return 1
  for k in "$place" "$serial"; do
    case "$k" in ""|*[!A-Za-z0-9:._+-]*) return 1 ;; esac
    [ ${#k} -le 100 ] || return 1
  done
  case "$part" in [0-9]|[0-9][0-9]) return 0 ;; esac
  return 1
}

# One of the properties that known_as read last. Never through echo: a device chooses some of them itself, and echo here
# would make a new line, and so a property, of two characters in the name that it gives itself.
property() { printf '%s\n' "$properties" | sed -n "s/^$1=//p" | head -n 1; }

# What a device is, as the system knows it, whatever number it has now: <its folder in /sys> <its part>. The place where it
# is plugged in, which is the one thing that no device says of itself; its maker and product; and its serial number, where
# it says one: many bear the same as every other of their make. Sets $known. Fails with 1 where it has no place that can be
# written down, and with 2 where the system did not answer: then nobody knows what it is.
known_as() {
  known=
  spare 3 || return 2
  properties=$(timeout -k 1 "$t" "$udevadm" info -q property "$1" 2>/dev/null 9>&-) && [ -n "$properties" ] || return 2
  v=$(property ID_VENDOR_ID); m=$(property ID_MODEL_ID)
  ids=${v#0x}:${m#0x}
  is_id "$ids" || ids=-
  k=$(property ID_SERIAL_SHORT)
  case "$k" in
    "") k=- ;;
    -|*[!A-Za-z0-9:._+-]*) k=sum-$(printf '%s' "$k" | cksum | cut -d ' ' -f 1) ;; # in letters that cannot be written down as they are
  esac
  [ ${#k} -le 100 ] || k=sum-$(printf '%s' "$k" | cksum | cut -d ' ' -f 1)
  p=$(property ID_PATH)
  # Port 3 for USB 2 and port 3 for USB 3 of one controller are two places, and that name is the same for both. So the bus
  # is asked which it is. Newer systems have a name of their own that says it, and it looks like this one; it is not taken
  # from there, or every place would have another name once such a system comes.
  bus_of=$(cat "$1/device/../busnum" 2>/dev/null) || bus_of=
  if [ -n "$bus_of" ]; then
    usb=$(cat "$sys/bus/usb/devices/usb$bus_of/version" 2>/dev/null | tr -d ' ') || usb=
    usb=${usb%%.*}
    case "$usb" in [1-9]) ;; *) return 2 ;; esac
    case "$p" in *usb-0:*) p=${p%%usb-0:*}usbv$usb-0:${p#*usb-0:} ;; esac
  fi
  known=$p/$ids/$k/$2
  ( is_known "$known" ) || return 1
}

# The devices here now that are what was written down: <camera|microphone> <what it is>. The system numbers them in the
# order in which it finds them, so after a restart the same number may be another person's camera: it is found anew each
# time. Sets $fits to how many there are, and $now to the last of them: a video device, or the number of a sound card.
# Fails where the system did not answer for one that could be it, or be another that fits.
find_now() {
  fits=0; now=
  is_known "$2" || return 0
  its=$part
  if [ "$1" = camera ]; then
    for f in "$sys"/class/video4linux/video*; do
      [ -e "$f" ] && is_video "${f##*/}" && [ "$(cat "$f/index" 2>/dev/null)" = "$its" ] || continue
      if known_as "$f" "$its"; then
        [ "$known" != "$2" ] || { now=${f##*/}; fits=$((fits + 1)); }
      elif [ $? -eq 2 ] && [ -e "$f" ]; then return 1
      fi
    done
  else
    for f in "$sys"/class/sound/card*; do
      c=${f##*/card}
      case "$c" in [0-9]|[0-9][0-9]) ;; *) continue ;; esac
      [ -d "$proc/asound/card$c/pcm${its}c" ] || continue # that part of it records
      if known_as "$f" "$its"; then
        [ "$known" != "$2" ] || { now=$c; fits=$((fits + 1)); }
      elif [ $? -eq 2 ] && [ -e "$f" ]; then return 1
      fi
    done
  fi
}

# Which plugging-in of a sound card this is: its bus and its number on it, which are new each time that something is
# plugged in; 0 for a card that is built in, and cannot be pulled out: <the card's number>
plugged_as() {
  at_usb=$sys/class/sound/card$1/device/..
  mark=$(cat "$at_usb/busnum" 2>/dev/null)-$(cat "$at_usb/devnum" 2>/dev/null)
  case "$mark" in -) mark=0 ;; *[!0-9-]*|-*|*-|*-*-*) return 1 ;; esac
}

sense_of() { # which device a name is, as root wrote it down: sets $s to camera or microphone, and $which to what it is
  root_alone "$list" || no "what this machine lends is not written where root alone writes: devices.sh setup, as root"
  [ -f "$list/$1" ] || no "it is not lent from this machine"
  root_alone "$list/$1" || no "what this machine lends is not written where root alone writes: devices.sh setup, as root"
  s=; which=; more=
  read -r s which more < "$list/$1" || true
  case "$s:$more" in camera:|microphone:) is_known "$which" ;; *) false ;; esac || no "what is written here of that device is not understood"
}

# Whether a program here has this device open now: then it is theirs, and whoever is at the machine comes first. It is
# asked by what each program has open, as for a disk. Also where that cannot be told in time.
held_here() {
  spare 5 || return 0
  found=$(timeout -k 1 "$t" find "$proc"/[0-9]*/fd -mindepth 1 -maxdepth 1 -lname "$1" -print -quit 2>/dev/null 9>&-) || [ $? -lt 124 ] || return 0 # a program that ended meanwhile is no fault; that the time ran out is
  [ -n "$found" ]
}

# What a trial of the closing off was made with: the kernel, the system's manager of units, and the two scripts. With another
# of them it may come out otherwise, and is made again. Sets $with; fails where it cannot be told. This is asked once at the very
# start, too, before anything is waited for ($began_with): this shell goes on with the script that it began with, also
# where a new one was put in its place since, and what it tries says nothing of that one.
made_with() {
  v=$(timeout -k 1 5 "$systemctl" show -p Version --value 2>/dev/null </dev/null 9>&-) || return 1 # of the one that runs, and not of the program on the disk
  [ -n "$v" ] && [ -r "$scripts/devices.sh" ] && [ -r "$scripts/carry.sh" ] || return 1
  with="$kernel, $v, $(cat "$scripts/devices.sh" "$scripts/carry.sh" | cksum)"
}

# What a trial found on this machine as it is now, which $with says: <camera|microphone>. Sets $seen to yes or no, or to
# nothing where none was made. It is written down in the folder of the lock, where root alone enters, and is gone with the
# next start of the machine, which may be with other options for the kernel: then it is tried again, which takes a moment. That
# one failed when somebody set the machine up is written in root's list besides, and stays. One that failed counts more
# than one that passed.
seen_of() {
  seen=
  for found_in in "$list/.closed-off-$1" "$run/own/closed-off-$1"; do
    [ -f "$found_in" ] && root_alone "$found_in" || continue
    case "$found_in:$(cat "$found_in")" in *":failed $with") seen=no; return 0 ;; "$run/own/"*":$with") seen=yes ;; esac
  done
}

# Write down what a trial found: <camera|microphone> <the line>. Fails where that cannot be.
keep_found() { { printf '%s\n' "$2" > "$run/own/.new" && chmod 600 "$run/own/.new" && mv -f "$run/own/.new" "$run/own/closed-off-$1"; } 2>/dev/null; }

# Whether what sends from one of these is closed off on this machine: <camera|microphone>. Whoever runs the machine said once
# that it lends one, and a new kernel does not take that back; so where none was made on the machine as it is now, the
# trial is made here. That is all that a request can bring about by this: this one trial, with fixed words, in the turn
# that the request has; and what is kept of it is what the system answered. One that failed is not made again because
# somebody asks again: that takes another machine, a new start of it, or whoever runs it. One that could not be made is
# kept as nothing. Fails, with $why. Only for who has the turn.
closed_here() {
  why="with what this machine closes a camera or a microphone off cannot be told now, so none is lent"
  made_with || return 1
  exchanged="this machine was given another Hermod or another system just now; ask again"
  [ "$with" = "$began_with" ] || { why=$exchanged; return 1; }
  seen_of "$1"
  case "$seen" in
    yes) return 0 ;;
    no) why="what sends from a camera or a microphone cannot be closed off on this machine, so none is lent; to have it tried again there, as root: devices.sh setup lend $1"; return 1 ;;
  esac
  why="it took too long to try whether a camera or a microphone can be closed off here"
  spare 8 || return 1
  came_out=0
  closed_off "$1" || came_out=$?
  [ $came_out -le 1 ] || return 1
  # Where one of them was exchanged since this began, what was tried is not what is here now.
  if ! made_with || [ "$with" != "$began_with" ]; then why=$exchanged; return 1; fi
  if [ $came_out -eq 0 ]; then found=$with; else found="failed $with"; fi
  keep_found "$1" "$found" || { why="what was found of the closing off could not be written down"; return 1; }
  [ $came_out -eq 0 ]
}

digits() { od -An -N8 -tu4 /dev/urandom | tr -d ' \n'; } # a number that nobody guesses: every account sees the names of units and what programs were started with, and they are to say nothing

is_digits() { case "$1" in ""|*[!0-9]*) return 1 ;; esac; [ ${#1} -le 20 ]; }

noted() { echo "hermod: $*" >&2; } # into the system's log: the sort of a device and what became of it; no name, and nobody

# A unit that has nothing of this machine but what it is started for: an account of its own that is gone when it ends, no
# network, no right, nothing that it can write but its folder, no home to look into, of the system's own ways in not the one
# that all programs share, no program of another to be seen, and of all devices those that are named. Of /run it sees its
# own folder and nothing else, and the memory that all accounts share (/dev/shm) not at all: tried on a real machine, a unit
# with 'ProtectSystem=strict' alone still had /run as it is, could write where all may write there (/run/lock, a file that
# all may write) and in /dev/shm, and could reach every socket there that all accounts may open. Its name, group,
# folder and bounds are in $unit, $group, $at, $memory, $tasks and $lasts; what follows are its devices and what else is
# its own, as words for systemd-run, and its command. With $waits set to --wait it is waited for, and it ends as the unit did.
# To be stopped (143) and a trial that could do nothing (40) are ordinary ends, or the system's log would call each a failure.
apart() {
  # shellcheck disable=SC2086
  timeout -k 1 "$t" "$systemd_run" --quiet $waits --collect "--unit=$unit" --description="Hermod: what another machine of the house sees or hears of this one" \
    -p DynamicUser=yes -p "SupplementaryGroups=$group" -p DevicePolicy=closed -p PrivateNetwork=yes \
    -p ProtectSystem=strict -p TemporaryFileSystem=/run:ro -p "BindPaths=$at" -p "ReadWritePaths=$at" -p InaccessiblePaths=-/dev/shm \
    -p ProtectHome=yes -p PrivateTmp=yes -p NoNewPrivileges=yes -p CapabilityBoundingSet= \
    -p ProtectProc=invisible -p ProtectKernelTunables=yes -p ProtectKernelModules=yes -p ProtectControlGroups=yes -p PrivateIPC=yes \
    -p RestrictNamespaces=yes -p LockPersonality=yes -p RestrictAddressFamilies=AF_UNIX -p InaccessiblePaths=-/run/dbus \
    -p "MemoryMax=$memory" -p "TasksMax=$tasks" -p TimeoutStopSec=3 -p "RuntimeMaxSec=$lasts" -p "SuccessExitStatus=143 40" "$@" >/dev/null 2>&1 9>&-
}

# Whether such a unit is closed off on this machine: systemd leaves out what the kernel or a container does not give, and
# says nothing of it. So one is started with the same words, for a device that is not there, and tries what it must not be
# able to do. What it could, it says by the number with which it ends: 40, and 1, 2, 4 and 8 more for each. Any other end is
# that it was not tried, and never that it could do nothing. Where it can, or where that cannot be told, no camera and no
# microphone is lent here: <camera|microphone>, and $t is for how long it is waited for. Fails with 1 where it could, and with
# 2 where it could not be tried, both with $why.
closed_off() {
  other=
  for o in fuse net/tun; do # two that every account may open, where they are: whether it opens for root is tried first
    [ -e "$dev/$o" ] && case "$(stat -c %a "$dev/$o" 2>/dev/null)" in *[67]) true ;; *) false ;; esac && ( : <> "$dev/$o" ) 2>/dev/null || continue
    other=$dev/$o
    break
  done
  why="whether a camera or a microphone can be closed off here cannot be tried, so none is lent: neither $dev/fuse nor $dev/net/tun is there for every account"
  [ -n "$other" ] || return 2
  mine=$(readlink "$proc/1/ns/net" 2>/dev/null) || mine= # that of the first program: a unit that is not closed off has it, wherever this was started
  why="whether a camera or a microphone can be closed off here cannot be tried, so none is lent: this machine does not say which network it is in"
  case "$mine" in "net:["*"]") ;; *) return 2 ;; esac
  # Which folders everybody's /tmp and the like are, as the first program sees them: a unit that has its own sees others.
  theirs=
  for p in /tmp /var/tmp /dev/mqueue; do
    [ -e "$proc/1/root$p" ] || continue
    one=$(stat -L -c %d:%i "$proc/1/root$p" 2>/dev/null) || return 2
    theirs="$theirs$p=$one,"
  done
  [ -n "$theirs" ] || return 2
  why="the place to try whether a camera or a microphone can be closed off could not be made"
  [ -e "$seats" ] || mkdir -m 711 "$seats" 2>/dev/null || return 2
  root_alone "$seats" && [ -d "$seats" ] || return 2
  if [ "$1" = camera ]; then group=video; else group=audio; fi
  n=$(digits); unit=hermod-try-$n; memory=64M; tasks=16; lasts=20; waits=--wait
  at=$(mktemp -d "$seats/$n.XXXXXXXXXX" 2>/dev/null) || return 2
  beside=$(mktemp -d "$seats/$n.XXXXXXXXXX" 2>/dev/null) || { rmdir "$at"; return 2; }
  # What it must not be able to write lies beside its folder in /run: with the words of apart it does not even see it, and
  # where the machine does not do what they say, it does. It is there already, and its group may write it, which the unit has:
  # so nobody can put anything in its place that would keep the unit from it, and have it look closed off; and nobody else can
  # fill /run by it.
  { : > "$beside/x" && "$chown" "0:$group" "$beside/x" && chmod 660 "$beside/x" && chmod 755 "$beside" && "$chown" "0:$group" "$at" && chmod 2770 "$at"; } 2>/dev/null || { rm -rf "$at" "$beside"; return 2; }
  ended=0
  apart -p "DeviceAllow=$dev/hermod-none rw" /bin/sh "$carry" closed-off "$at" "$other" "$beside/x" "$mine" "$theirs" || ended=$?
  timeout -k 1 5 "$systemctl" stop "$unit.service" >/dev/null 2>&1 || true # also where it was waited for no longer
  "$chown" 0:0 "$at" "$beside" 2>/dev/null || true
  rm -rf "$at" "$beside"
  why="whether a camera or a microphone can be closed off here could not be tried, so none is lent"
  # Of an end that counts as a good one, systemd-run says 0. The trial itself never ends with that, so it is the 40.
  [ "$ended" -ne 0 ] || ended=40
  case "$ended" in 4[0-9]|5[0-5]) ;; *) return 2 ;; esac
  could=$((ended - 40)); it_could=
  [ $((could & 1)) -eq 0 ] || it_could="$it_could, open another device"
  [ $((could & 2)) -eq 0 ] || it_could="$it_could, reach the network"
  [ $((could & 4)) -eq 0 ] || it_could="$it_could, write outside its own folder"
  [ $((could & 8)) -eq 0 ] || it_could="$it_could, see what others have in /run"
  why="what sends from a camera or a microphone cannot be closed off on this machine, so none is lent. It could${it_could#,}"
  [ $could -eq 0 ]
}

# ── who is at the machine, and that they are told ──

sessions() { # sets $all to the sessions that the system has, a line each
  spare 3 && all=$(timeout -k 1 "$t" "$loginctl" list-sessions --no-legend 2>/dev/null 9>&-) || return 1
  all=$(printf '%s\n' "$all" | awk '{ print $1 }')
}

# Whether a text console shows its text, or a program draws a picture on it: sets $drawn to nothing or yes. The kernel knows
# (KDGETMODE), and perl, which every system with apt has, can ask it. Fails where it cannot be told: <terminal>
drawn_on() {
  spare 3 || return 1
  # shellcheck disable=SC2016
  drawn=$(timeout -k 1 "$t" "$perl" -e 'use Fcntl; my $m = pack("i", -1); sysopen(my $f, $ARGV[0], O_RDONLY | O_NOCTTY) or exit 1; ioctl($f, 0x4B3B, $m) or exit 1; print unpack("i", $m)' "$dev/$1" 2>/dev/null </dev/null 9>&-) || return 1
  case "$drawn" in 0) drawn= ;; 1) drawn=yes ;; *) return 1 ;; esac
}

# Whoever is logged in at the machine itself, as one word each: <session>/<number>/<account> for a desktop, also one that is
# locked or behind another; <session>/tty/<terminal> for a text console; and both where somebody at a text console has a
# desktop too, because they may sit at either. Sets $there; fails, with $why, where that cannot be told, because then
# somebody may be there who would not be.
whoever() {
  there=; pictures=; at_it=; shown=
  why="who is logged in at this machine cannot be told now"
  sessions || return 1
  for i in $all; do
    case "$i" in ""|-*|*[!A-Za-z0-9_-]*) continue ;; esac
    why="who is logged in at this machine cannot be told now"
    spare 3 || return 1
    said_of=$(timeout -k 1 "$t" "$loginctl" show-session "$i" -p Name -p User -p Seat -p Class -p State -p Type -p TTY -p VTNr 2>/dev/null 9>&-) || said_of=
    said_so() { printf '%s\n' "$said_of" | grep -qE "^$1\$"; }
    value_of() { printf '%s\n' "$said_of" | sed -n "s/^$1=//p" | head -n 1; }
    if ! said_so "Class=.*"; then # one that ended just now is in the list no more; of any other it is not known whose it is
      sessions || return 1
      ! printf '%s\n' "$all" | grep -qxF -e "$i" || return 1
      continue
    fi
    ! said_so "State=closing" || continue
    type=$(value_of Type); w=$(value_of Name); u=$(value_of User); term=$(value_of TTY)
    # All desktops of an account share one place for notices, wherever they are looked at from: one from afar counts too.
    case "$type" in x11|wayland) is_digits "$u" || return 1; pictures="$pictures $u" ;; esac
    said_so "Seat=seat0" || continue
    shown="$shown tty$(value_of VTNr) " # also the screen that asks for a password
    said_so "Class=user.*" || continue
    case "$type" in x11|wayland|tty) ;; *) why="somebody is logged in at this machine in a way that this does not know, and could not be told"; return 1 ;; esac
    why="the name of the account that is logged in at this machine is one that this cannot use"
    is_account "$w" && is_digits "$u" || return 1
    if [ "$type" != tty ]; then there="$there $i/$u/$w"; at_it="$at_it $u"; continue; fi
    why="the terminal of whoever is logged in at this machine is one that this cannot use"
    case "$term" in tty[0-9]|tty[0-9][0-9]) ;; *) return 1 ;; esac
    # Somebody who began a desktop from here sees that, and not this terminal: their own manager of programs may know of it.
    why="whether whoever is logged in at a text console of this machine sees it, or a desktop, cannot be told"
    drawn_on "$term" && spare 5 || return 1
    shows=$(timeout -k 1 "$t" "$systemctl" --user "--machine=$w@.host" show-environment 2>/dev/null 9>&-) || return 1
    there="$there $i/tty/$term"
    if printf '%s\n' "$shows" | grep -qE '^(DISPLAY|WAYLAND_DISPLAY)=.'; then there="$there $i/$u/$w"
    elif [ -n "$drawn" ]; then why="something is drawn on the text console of whoever is logged in at this machine, and no notice can be shown there"; return 1; fi
    [ -z "$drawn" ] || { pictures="$pictures $u"; at_it="$at_it $u"; }
  done
  # Where an account that has a desktop here has another one, here or from afar, nobody can say on which of the two a notice
  # is shown.
  for u in $at_it; do
    n=0
    for w in $pictures; do [ "$w" != "$u" ] || n=$((n + 1)); done
    [ $n -le 1 ] || { why="whoever is logged in at this machine has more than one desktop, here or from afar, and it cannot be told on which of them a notice is seen"; return 1; }
  done
  # A desktop may show on another terminal than the one from which it was begun. So the one in front is asked about too: where
  # a picture is on it that is no session's here, it is not known who looks at it. A machine without such terminals has none.
  if [ -e "$sys/class/tty/tty0/active" ]; then
    why="what the screen of this machine shows now cannot be told"
    front=$(cat "$sys/class/tty/tty0/active" 2>/dev/null) || return 1
    case "$front" in tty[0-9]|tty[0-9][0-9]) ;; *) return 1 ;; esac
    drawn_on "$front" || return 1
    if [ -n "$drawn" ]; then
      why="something is drawn on the screen of this machine that belongs to nobody who is logged in, so it cannot be told who sits there"
      case "$shown" in *" $front "*) ;; *) return 1 ;; esac
    fi
  fi
  why=
}

# One of them is told that a camera or a microphone is used, or is not any more; in fixed words, that name neither the
# device nor anybody. Whether it was shown, and not only begun: <one of whoever> <tell|untell> <camera|microphone> <digits>
# One account may have two sessions here: each has a notice of its own, and each is replaced.
told_to() {
  r=${1#*/}
  case "$r" in
    tty/*)
      if [ "$2" = tell ]; then words="A $3 of this machine is being used through Hermod. To end it: hermod mine"; else words="The $3 of this machine is not used through Hermod any more."; fi
      spare 2 || return 1
      # shellcheck disable=SC2016
      timeout -k 1 "$t" /bin/sh -c 'printf "\r\n%s\r\n" "$1" > "$2"' sh "$words" "$dev/${r#tty/}" 2>/dev/null </dev/null 9>&- ;;
    *)
      if [ "$2" = untell ]; then # their manager runs no more where they have logged out, and to ask it for something would log them in
        says_state is-active "user@${r%%/*}.service"
        [ "$state" = active ] || return 0
      fi
      [ -x "$notify_send" ] && spare 7 || return 1
      timeout -k 1 "$t" "$systemd_run" --quiet --wait --user "--machine=${r#*/}@.host" --collect "--unit=hermod-$2-$4" --description="Hermod: tells whoever is here what of this machine is in use" \
        -p RuntimeMaxSec=5 /bin/sh "$carry" "$2" "$3" "$4" "${1%%/*}" >/dev/null 2>&1 9>&- ;;
  esac
}

# Everybody who is there and was not told yet of this loan is told; fails, with $why, where one of them could not be, and
# they are not written down as told: <name> <camera|microphone> <digits>
tell_whoever() {
  whoever || return 1
  for w in $there; do
    ! grep -qxF "$w" "$run/sensed/$1.told" 2>/dev/null || continue
    told_to "$w" tell "$2" "$3" || { why="whoever is logged in at this machine cannot be told that a $2 of it is used"; return 1; }
    { echo "$w" >> "$run/sensed/$1.told"; } 2>/dev/null || { why="that whoever is at this machine was told could not be written down"; return 1; }
  done
}

refusing= # whether what is ended never began to be lent, and so is not written into the log as something that was
# What sends for that name is ended, and its place goes. Whether it has ended, by a clear answer of the system: where none
# came, somebody could still see or hear, and it is asked for again. Then whoever was told is told that it is over.
sense_ended() {
  u=; d=; rest=
  if [ -f "$run/sensed/$1" ]; then read -r u d rest < "$run/sensed/$1" || true; fi
  case "$u" in hermod-see-*) of=camera ;; hermod-hear-*) of=microphone ;; *) u= ;; esac
  n=${u##*-}
  is_digits "$n" || u=
  case "$d" in "$seats/$n".*) case "${d#"$seats/"}" in *[!A-Za-z0-9.]*) d= ;; esac ;; *) d= ;; esac
  if [ -n "$u" ]; then
    ! spare 5 || timeout -k 1 "$t" "$systemctl" stop "$u.service" >/dev/null 2>&1 9>&- || true
    says_state is-active "$u.service"
    case "$state" in inactive|failed|unknown) ;; *) return 1 ;; esac
  fi
  if [ -n "$d" ] && [ -d "$d" ]; then
    rm -f "$d/in"
    rmdir "$d" 2>/dev/null || true
  fi
  were=$(cat "$run/sensed/$1.told" 2>/dev/null) || were=
  rm -f "$run/sensed/$1" "$run/sensed/$1.told"
  [ -n "$u" ] || return 0
  for w in $were; do told_to "$w" untell "$of" "$n" || true; done
  [ -n "$refusing" ] || noted "a $of of this machine is lent no more"
}

sense_refused() { # what was begun for a name is undone, and why it did not begin: <name> <why>
  late=6; refusing=yes
  sense_ended "$1" || true
  no "$2"
}

sense_lend() {
  [ $# -eq 2 ] && is_name "$1" && ( is_known "$2" ) || no "that is not the name of a device, and what it is"
  name=$1
  sense_of "$name"
  # The service says what it believes this name to be. While one is set up anew the two can differ, and what was given of the
  # one would open the other.
  [ "$2" = "$which" ] || no "what the service takes that name for is not what root wrote down: set it up again"
  set_up_to lend
  closed_here "$s" || { noted "a $s of this machine was not lent: $why"; no "$why"; }
  sense_ended "$name" || no "what was sent from it before could not be ended" # what is left of a loan before this one
  find_now "$s" "$which" || no "what is plugged in here cannot be told now"
  [ $fits -ge 1 ] || no "it is not plugged in now, or not where it was when it was set up"
  [ $fits -eq 1 ] || no "two devices here are that one by what they say of themselves, and this does not guess which of them is meant"
  is=$now; was=
  # The one device, by its files under /dev, as this found them now; the group that may open them; and what a command that
  # encodes a picture needs, or one that passes sound on.
  n=$(digits); lasts=12h10min; waits=
  if [ "$s" = camera ]; then
    unit=hermod-see-$n; does="see $is"; group=video; memory=1G; tasks=256; holds=/dev/$is
    ! held_here "/dev/$is" || no "a program of this machine is using it now"
    set -- -p "DeviceAllow=/dev/$is rw"
  else
    plugged_as "$is" || no "what is plugged in here cannot be told now"
    was=$mark
    unit=hermod-hear-$n; does="hear $is $its $was"; group=audio; memory=64M; tasks=16; holds=/dev/null
    ! held_here "/dev/snd/pcmC${is}D${its}c" || no "a program of this machine is using it now"
    set -- -p "DeviceAllow=/dev/snd/controlC$is rw" -p "DeviceAllow=/dev/snd/pcmC${is}D${its}c rw" # what the card is, and what it records; not what it plays
  fi
  in_time || no "it took too long to look at it"
  [ -e "$seats" ] || mkdir -m 711 "$seats"
  root_alone "$seats" && [ -d "$seats" ] || no "$seats is not root's alone"
  # A new folder for each loan. Until the socket is in it, the unit can write there, by the one group that it has; nobody
  # knows its account before it runs.
  at=$(mktemp -d "$seats/$n.XXXXXXXXXX" 2>/dev/null) || no "the place for it could not be made"
  echo "$unit $at $is ${was:-0}" > "$run/sensed/$name" # with what was found: its number now, and of a card which plugging-in
  { "$chown" "0:$group" "$at" && chmod 2770 "$at"; } 2>/dev/null || sense_refused "$name" "the place for it could not be made"
  # First what looks after it: a unit of root's that tells whoever comes, and that is not the service's to leave out. What
  # sends is bound to it, and ends when it ends, for whatever reason that is. It waits for its turn until this has answered.
  spare 3 || sense_refused "$name" "it took too long to look at it"
  timeout -k 1 "$t" "$systemd_run" --quiet --collect "--unit=hermod-watch-$n" --description="Hermod: tells whoever comes to this machine what of it is in use" \
    -p NoNewPrivileges=yes -p ProtectSystem=strict -p "ReadWritePaths=${run%/*}" -p ProtectHome=yes -p PrivateTmp=yes -p RuntimeMaxSec=12h20min \
    /bin/sh "$self" watch "$name" "$n" >/dev/null 2>&1 9>&- || sense_refused "$name" "what tells whoever comes could not be started"
  # Nothing that arrives is read (-U): it only sends. It ends by itself a little after the longest loan, should nobody be
  # there any more who ends it. It keeps the video device open for as long as it lives, and takes no picture by that: the
  # kernel gives the number of one that was pulled out to no other while somebody has it open, and so what opens it anew each
  # time that somebody looks never finds another camera there. Of a sound card the number is given on at once, whoever has
  # what of it open; so there 'hear' itself looks, each time, whether it is still the same plugging-in.
  spare 8 || sense_refused "$name" "it took too long to look at it"
  # shellcheck disable=SC2016
  apart -p "BindsTo=hermod-watch-$n.service" -p "After=hermod-watch-$n.service" "$@" \
    /bin/sh -c 'exec 3< "$1" || exit 1; shift; exec "$@"' sh "$holds" "$socat" -U "UNIX-LISTEN:$at/in,mode=660,unlink-early,fork,max-children=1" "EXEC:/bin/sh $carry $does" \
    || sense_refused "$name" "what sends from it could not be started"
  i=0
  while [ ! -S "$at/in" ] || [ "$(stat -c %a "$at/in" 2>/dev/null)" != 660 ]; do # the mode is the last that socat does to it
    i=$((i + 1))
    [ $i -le 50 ] && in_time || sense_refused "$name" "what sends from it did not start"
    sleep 0.1 9>&-
  done
  # From here on the folder is root's alone, and nobody of that group reaches it. What is there now is looked at only after
  # that: a socket of the unit's own account, and nothing that another put in its place.
  "$chown" 0:0 "$at" 2>/dev/null && chmod 700 "$at" || sense_refused "$name" "the place for it could not be closed"
  by=
  ! spare 2 || by=$(timeout -k 1 "$t" "$systemctl" show -p UID --value "$unit.service" 2>/dev/null 9>&-) || by=
  case "$by" in ""|0|*[!0-9]*) sense_refused "$name" "what sends from it did not start as it should" ;; esac
  [ -S "$at/in" ] && [ ! -L "$at/in" ] && [ "$("$stat" -c %u "$at/in" 2>/dev/null)" = "$by" ] || sense_refused "$name" "what sends from it did not start as it should"
  # It is held now. Whether it is still the one that was found: it could have been pulled out in between.
  still_it "$s" "$which" "$is" "${was:-0}" || sense_refused "$name" "it is not plugged in now, or not where it was when it was set up"
  # Whoever is here is told, or it is not lent; and only after that can the service reach it, as the last thing of all: it
  # could find where it is by itself, because every account sees with what a program was started.
  tell_whoever "$name" "$s" "$n" || { noted "a $s of this machine was not lent: $why"; sense_refused "$name" "$why"; }
  { "$chown" -h ":$account" "$at/in" && "$chown" "0:$account" "$at" && chmod 750 "$at"; } 2>/dev/null || sense_refused "$name" "the place for it could not be opened"
  noted "a $s of this machine begins to be lent"
  echo "$at/in"
}

# Whether a device is still the one that was found: <camera|microphone> <what it is> <its number then> <of a sound card, which plugging-in>
# Fails with 1 where it is not, and with 2 where the system did not answer: then nobody knows.
still_it() {
  find_now "$1" "$2" || return 2
  [ $fits -eq 1 ] && [ "$now" = "$3" ] || return 1
  [ "$1" = camera ] || { plugged_as "$3" && [ "$mark" = "$4" ]; }
}

seconds() { read -r up _ < /proc/uptime; up=${up%%.*}; } # sets $up: seconds since the start, which nobody sets forward or back as they do a clock

# What root looks at by itself while one is lent, every ten seconds, each time in its turn: whether it is lent still, and is
# still the device that root wrote down; and every minute whether somebody has come who was not told. That look is due by
# the time that has gone by since the last that went well, and stays due until one does: whoever is in the way just when it
# is due puts it off by ten seconds, and not by a minute. A desktop that has just begun shows nothing yet, so they are told
# again ten seconds later, and once more. The loan ends where somebody cannot be told three times running; where the system
# does not say three times running what is plugged in; where this does not get its turn three times running; and, whatever
# the reason was, where the last look at who is there that went well is more than two minutes old; after the machine has
# slept, that is two minutes from when it woke, because a desktop needs a while too. With that look it is seen as well whether
# what sends counts as closed off still: it ends where a trial failed since, and where Hermod or systemd is another than when
# this began. No trial is made here: this would go on with the words of the earlier script. Then what sends is
# stopped, in its turn or not, and this goes on until it has its turn and has put away what was made for it: <name> <digits>
watch() {
  [ $# -eq 2 ] && is_name "$1" && is_digits "$2" || no "that is not a loan"
  failed=0; shut_out=0; vain=0; untried=0; ending=; of=
  seconds; looked=$((up - who_every)); since=$looked; round=$up # the first is due at once
  while [ -d "$run" ]; do
    seconds
    [ $((up - round)) -le "$woke_after" ] || since=$up # no round takes so long by itself: the machine slept
    round=$up
    root_place
    exec 9>"$run/own/lock"
    before=$ending; turn=
    if flock -w "$waits_for_turn" 9; then
      turn=yes; shut_out=0
      ends=$(( $(date +%s) + patience )) # from now, and not from when it began to wait
      u=; d=; is=; was=
      if [ -f "$run/sensed/$1" ]; then read -r u d is was < "$run/sensed/$1" || true; fi
      case "$u" in "hermod-see-$2") of=camera ;; "hermod-hear-$2") of=microphone ;; *) return 0 ;; esac # that loan is over, and whoever was told of it knows
      says_state is-active "$u.service"
      case "$state" in inactive|failed|unknown) ! sense_ended "$1" || return 0 ;; esac
      [ -n "$ending" ] || looks_after "$1" "$2"
    else
      shut_out=$((shut_out + 1))
      [ $shut_out -lt 3 ] || ending="root's own look at it was kept from its turn"
    fi
    seconds
    [ -n "$ending" ] || [ $((up - since)) -le $((2 * who_every)) ] || ending="who is at this machine was not seen for too long"
    if [ -n "$ending" ]; then
      [ -n "$before" ] || noted "a ${of:-camera or a microphone} of this machine is taken back: $ending"
      if [ -n "$turn" ]; then ! sense_ended "$1" || return 0
      else for u in "hermod-see-$2" "hermod-hear-$2"; do timeout -k 1 10 "$systemctl" stop "$u.service" >/dev/null 2>&1 9>&- || true; done; fi
    fi
    exec 9>&-
    sleep "$looks_every"
  done
}

looks_after() { # one such look, by watch, which has its turn: sets $ending to why the loan ends, where it does
  s=; which=; same=0
  if [ -f "$list/$1" ]; then read -r s which < "$list/$1" || true; fi
  if [ "$s" = "$of" ]; then still_it "$of" "$which" "$is" "$was" || same=$?; else same=1; fi
  case $same in
    0) vain=0 ;;
    2) vain=$((vain + 1)); [ $vain -lt 3 ] || { ending="the system did not say, three times running, what is plugged in here"; return 0; } ;;
    *) ending="it is not plugged in any more, or another is in its place"; return 0 ;;
  esac
  seconds
  [ $((up - looked)) -ge "$who_every" ] || return 0
  seen=
  if made_with; then
    [ -n "$began_with" ] || began_with=$with
    [ "$with" = "$began_with" ] || { ending="Hermod or the system of this machine is another now than when it began"; return 0; }
    seen_of "$of"
  fi
  case "$seen" in
    yes) untried=0 ;;
    no) ending="it was seen that what sends cannot be closed off on this machine"; return 0 ;;
    *) untried=$((untried + 1)); [ $untried -lt 3 ] || { ending="it is not known any more whether what sends can be closed off on this machine"; return 0; } ;; # while it is set up anew nothing is written
  esac
  if tell_whoever "$1" "$of" "$2"; then
    seconds; failed=0; since=$up
    [ $untried -gt 0 ] || looked=$up # else it stays due
  else
    failed=$((failed + 1))
    [ $failed -lt 3 ] || ending=${why:-whoever is at this machine could not be told}
  fi
}

sense_back() {
  [ $# -eq 1 ] && is_name "$1" || no "that is not the name of a device"
  set_up_to lend
  sense_ended "$1" || no "what is sent from it could not be ended"
  echo ok
}

# ── at the machine that borrows ──

# The drivers that take what is taken without more: storage, printers, sound. Pictures (06) have none in the kernel: a
# program of the machine reads a camera or a scanner. ums_onetouch is left out: it makes a key of a disk's button.
known_drivers=" usb_storage uas ums_alauda ums_cypress ums_datafab ums_eneub6250 ums_freecom ums_isd200 ums_jumpshot ums_karma ums_realtek ums_sddr09 ums_sddr55 ums_usbat usblp snd_usb_audio "
# Drivers that lie elsewhere than the kernel's places for keyboards, mice and the like, and make keys all the same.
keys_too=" ums_onetouch snd_usb_caiaq "

lookups() { # the drivers of this kernel can be looked up; where they cannot, every part would seem to have none, and so nothing is borrowed
  [ -r "$modules/modules.dep" ] && { [ -r "$modules/modules.alias.bin" ] || [ -r "$modules/modules.alias" ]; } \
    || no "the drivers of this machine's kernel cannot be looked up, so nothing is borrowed"
}

# The drivers of this kernel that would take a part with that modalias, by the kernel's own lists: one name a line.
# modprobe says those of its modules, but no more once it found some: those built into the kernel are looked up too.
drivers_of() {
  {
    "$modprobe" -R "$1" 2>/dev/null 9>&- || true
    if [ -r "$modules/modules.builtin.modinfo" ]; then
      tr '\000' '\n' < "$modules/modules.builtin.modinfo" | sed -n 's/^\([A-Za-z0-9_-]*\)\.alias=\(usb:[^ ]*\)$/\2 \1/p' | while read -r p n; do
        # shellcheck disable=SC2254
        case "$1" in $p) echo "$n" ;; esac
      done
    fi
  } | tr - _ | grep -x '[a-z0-9_][a-z0-9_]*' | sort -u || true
}

types() { # whether a driver makes keys or moves a pointer: it lies with the kernel's drivers for keyboards, mice and the like (input, hid) or for remote controls (media/rc), or it is one of the few elsewhere that make keys
  case "$keys_too" in *" $1 "*) return 0 ;; esac
  awk -v n="$1" '
    { p = $1; sub(/:$/, "", p); f = p; sub(/.*\//, "", f); sub(/\.ko.*$/, "", f); gsub(/-/, "_", f)
      if (f == n) { found = (("/" p) ~ /\/drivers\/(input|hid|media\/rc)\//); exit } }
    END { exit !found }' "$modules/modules.dep" "$modules/modules.builtin" 2>/dev/null
}

x2='[0-9A-F][0-9A-F]'
x4="$x2$x2"
# Whether a part of a device that arrived is let in, by the drivers of this machine that would take it, whatever class it
# claims: the kernel gives a part to a driver by the maker and product of its device as well. One word, and the class or
# the driver that decided: ok; never <class>; hub <driver>; keys <driver>; other <driver>, where it is let in only when
# a device of any kind is taken; or unread.
#   <known|any> <its modalias>
part() {
  # shellcheck disable=SC2254
  case "$2" in usb:v${x4}p${x4}d${x4}dc${x2}dsc${x2}dp${x2}ic${x2}isc${x2}ip${x2}in${x2}) ;; *) echo unread; return 0 ;; esac
  c=${2#*ic}; c=$(echo "${c%%isc*}" | tr A-F a-f)
  case "$never" in *" $c "*) echo "never $c"; return 0 ;; esac
  set -f
  for n in $(drivers_of "$2"); do
    case "$n" in usbcore) echo "hub $n"; set +f; return 0 ;; esac # the kernel's driver for hubs, which takes some by their maker
    if types "$n"; then echo "keys $n"; set +f; return 0; fi
    [ "$1" = any ] || case "$known_drivers" in *" $n "*) ;; *) echo "other $n"; set +f; return 0 ;; esac
  done
  set +f
  echo ok
}

arrived() { # what is plugged into the controller for borrowed devices
  for d in "$sys"/devices/platform/vhci_hcd.*/usb[0-9]*/[0-9]*-[0-9]*; do
    [ -d "$d" ] || continue
    b=${d##*/}
    case "$b" in *:*) continue ;; esac
    is_bus "$b" && echo "$b"
  done
  return 0
}

# The kernel is told to listen to nothing new that comes on this hub of the controller, nor to any part of what comes,
# until it was looked at. What was there before is written down, where this did not load the controller: then it was
# somebody else's to say, and it is put back for them.
hold() {
  for a in authorized_default interface_authorized_default; do
    case "$a" in authorized_default) k=held ;; *) k=held-parts ;; esac
    was=$(cat "$1/$a" 2>/dev/null) || was=
    if [ "$was" != 0 ]; then
      [ -e "$run/loaded/vhci-hcd" ] || [ -e "$run/$k/${1##*/}" ] || [ -z "$was" ] || echo "$was" > "$run/$k/${1##*/}"
      echo 0 > "$1/$a" 2>/dev/null || true
    fi
    [ "$(cat "$1/$a" 2>/dev/null)" = 0 ] || return 1
  done
}

put_back() { # the hubs listen as they did before this held them: only when nothing is on them, so that nothing comes unread meanwhile
  [ -z "$(arrived)" ] || return 1
  for f in "$run"/held/usb* "$run"/held-parts/usb*; do
    [ -f "$f" ] || continue
    h=${f##*/}
    case "$h" in *[!a-z0-9]*) continue ;; esac
    case "$f" in */held-parts/*) a=interface_authorized_default ;; *) a=authorized_default ;; esac
    w=$(cat "$f")
    case "$w" in 0|1|2) for d in "$sys"/devices/platform/vhci_hcd.*/"$h"; do [ ! -f "$d/$a" ] || echo "$w" > "$d/$a" 2>/dev/null || true; done ;; esac
    rm -f "$f"
  done
}

settled() { # once nothing is borrowed here any more, the controller for it is as it was, or gone where this loaded it
  [ -z "$(arrived)" ] || return 0
  put_back || true
  [ ! -e "$run/loaded/vhci-hcd" ] || ! "$modprobe" -r vhci-hcd >/dev/null 2>&1 9>&- || rm -f "$run/loaded/vhci-hcd"
}

port_of() { # the port of the controller that a device here is attached at, as usbip says it; nothing if it is not attached
  "$usbip" port 2>/dev/null 9>&- | awk -v b="$1" '/^Port [0-9]+:/ { p = $2; sub(/:$/, "", p) } $1 == b && $2 == "->" { print p + 0; exit }' || true
}

let_go() { # a device that came for a loan is let go, and what carried it stopped: <its bus id here, or nothing>
  if [ -n "$1" ]; then
    p=$(port_of "$1")
    [ -z "$p" ] || "$usbip" detach -p "$p" >/dev/null 2>&1 9>&- || true
  fi
  timeout 5 "$systemctl" stop "$unit.service" >/dev/null 2>&1 9>&- || true
  rm -f "$run/taken/$loan"
}

# A device that was let go is not gone at once: the kernel takes it off its controller a moment later. Seen on a real
# machine, where the controller stayed loaded after every giving back, because what had just been let go still stood
# there when this looked. It is waited for, three seconds at most; nothing is waited for that was never there.
gone() {
  [ -n "$1" ] || return 0
  g=0
  while [ $g -lt 30 ]; do
    case " $(arrived | tr '\n' ' ') " in *" $1 "*) ;; *) return 0 ;; esac
    sleep 0.1 9>&-
    g=$((g + 1))
  done
}

given_up() { let_go "$1"; gone "$1"; settled; } # and the controller as it was, when that was the last

# What arrived is let go, and the person is told why: <its bus id here, or nothing> <why>. Why is said as it was when
# this was called, whatever letting go does to the words of this script meanwhile.
refused() { r_why=$2; given_up "$1"; no "$r_why"; }

shut() { # a device that arrived is not listened to any more: none of its parts, and not itself
  within "$1/authorized" 0 || true
}

usb_take() {
  [ $# -eq 3 ] || no "say the way of the loan, the bus id of the device and what is taken"
  # Only the shape of the way is looked at: it names the unit and the files of the loan here. What lies at that path is
  # not, because nothing as root opens it: the socat that does runs as the service's account, in a sandbox no wider than
  # the service's own, and so reaches nothing that the service could not reach by itself, whatever is put there.
  is_way "$1" || no "that is not the way of a loan"
  is_bus "$2" || no "that is not a bus id"
  case "$3" in any|known) taken=$3 ;; *) no "say what is taken: any or known" ;; esac
  set_up_to borrow
  borrows=$said
  # A machine that takes a device of any kind trusts the machines that lend to it, and its own service, as if they had
  # plugged it in by hand: whoever runs it says so, and the service alone cannot.
  [ "$taken" = known ] || [ "$borrows" = any ] || no "a device of any kind $only_where_set_up"
  lookups
  unit=hermod-usb-take-$loan
  ! "$systemctl" is-active --quiet "$unit.service" 9>&- || no "that loan has its device already"
  load vhci-hcd
  hubs=0; i=0
  while :; do # the controller has its hubs a moment after it was loaded
    for h in "$sys"/devices/platform/vhci_hcd.*/usb[0-9]*; do [ ! -f "$h/authorized_default" ] || hubs=$((hubs + 1)); done
    [ $hubs -eq 0 ] && [ $i -lt 20 ] && in_time || break
    sleep 0.1; i=$((i + 1))
  done
  [ $hubs -gt 0 ] || { settled; no "the part of the kernel for borrowed USB devices is not there"; }
  for h in "$sys"/devices/platform/vhci_hcd.*/usb[0-9]*; do
    [ ! -f "$h/authorized_default" ] || hold "$h" || refused "" "the kernel here cannot be told to hold back what is borrowed, so nothing is borrowed"
  done
  before=" $(arrived | tr '\n' ' ') "
  mkdir -p -m 700 "$vhci_state"
  # In a network of its own: what the device speaks goes to the way of the loan, and no port of this machine leads
  # there. All of it reaches no more of the machine than the service does, but for what usbip writes down of what it
  # attached; and the socat in it, which opens the way, is the service's account and has no right at all.
  "$systemd_run" --quiet --collect --unit="$unit" --description="Hermod: a USB device that this machine borrows" \
    -p NoNewPrivileges=yes -p ProtectSystem=strict -p "ReadWritePaths=$vhci_state" -p ProtectHome=yes -p PrivateTmp=yes \
    -p ProtectKernelModules=yes -p ProtectControlGroups=yes -p RestrictSUIDSGID=yes -p "RestrictAddressFamilies=AF_UNIX AF_INET AF_INET6 AF_NETLINK" \
    -p UMask=0077 -p MemoryMax=64M -p TasksMax=16 \
    "$unshare" -n /bin/sh -c '"$1" link set lo up || exit 1
"$2" --reuid="$3" --regid="$3" --clear-groups --no-new-privs "$4" TCP-LISTEN:3240,bind=127.0.0.1,reuseaddr "UNIX-CONNECT:$5" &
i=0
while [ $i -lt 50 ] && ! grep -q "0100007F:0CA8 00000000:0000 0A" /proc/net/tcp; do sleep 0.1; i=$((i + 1)); done
"$6" attach -r 127.0.0.1 -b "$7" || { kill $! 2>/dev/null; exit 1; }
wait' \
    sh "$ip" "$setpriv" "$account" "$socat" "$1" "$usbip" "$2" >/dev/null 2>&1 9>&- || { settled; no "the device could not be asked for"; }
  # Up to ten seconds for it to come; and nothing that came is listened to yet.
  new=; i=0
  while [ $i -lt 100 ] && in_time; do
    new=
    for b in $(arrived); do case "$before" in *" $b "*) ;; *) new="$new $b" ;; esac; done
    [ -z "$new" ] || break
    "$systemctl" is-active --quiet "$unit.service" 9>&- || break
    sleep 0.1
    i=$((i + 1))
  done
  set -f
  # shellcheck disable=SC2086
  set -- $new     # bus ids, each of which was looked at
  set +f
  [ $# -ge 1 ] || refused "" "the device did not come: the machine that lends it may have taken it back"
  [ $# -eq 1 ] || { for b in "$@"; do let_go "$b"; done; settled; no "more than one device came, and none of them is taken"; }
  b=$1
  echo "$b" > "$run/taken/$loan"
  d=$(echo "$sys"/devices/platform/vhci_hcd.*/usb[0-9]*/"$b")
  w=$(judged "$taken" "$d/descriptors")
  case "$w" in
    ok) ;;
    "never 0e"|"never 10"|"never rec") refused "$b" "what arrived says that it is $(named "${w#never }"), and was let go: $later" ;;
    never*) refused "$b" "what arrived says that it is $(named "${w#never }"): it was let go at once, and is not what was lent" ;;
    more*) refused "$b" "what arrived says that it is $(named "${w#more }"), $(unless_said)" ;;
    empty) refused "$b" "what arrived says of itself that it does nothing, and was let go" ;;
    *) refused "$b" "what arrived could not be read, and was let go" ;;
  esac
  # What it said of itself and its number, as they were read: once it is let in, they are read again, and if either
  # changed, what is let in is not what was read.
  read_before=$(cksum < "$d/descriptors" 2>/dev/null) || read_before=
  number=$(cat "$d/devnum" 2>/dev/null) || number=
  within "$d/authorized" 1 || refused "$b" "what arrived took too long to be let in, and was let go"
  if [ -z "$number" ] || [ "$(cksum < "$d/descriptors" 2>/dev/null)" != "$read_before" ] || [ "$(cat "$d/devnum" 2>/dev/null)" != "$number" ]; then
    shut "$d"; refused "$b" "what arrived changed while it was let in, and was let go"
  fi
  # Each of its parts, now that they are there and still held: let in only if every driver here that would take it may.
  parts=
  for p in "$d/$b":*; do
    [ -d "$p" ] || continue
    p=${p##*/}
    case "$p" in "$b":[0-9]*.[0-9]*) ;; *) continue ;; esac
    a=$(cat "$d/$p/modalias" 2>/dev/null) || a=
    w=$(part "$taken" "$a")
    case "$w" in
      ok) parts="$parts $p" ;;
      "never 0e"|"never 10") shut "$d"; refused "$b" "what arrived says that it is $(named "${w#never }"), and was let go: $later" ;;
      never*) shut "$d"; refused "$b" "what arrived says that it is $(named "${w#never }"): it was let go at once, and is not what was lent" ;;
      hub*) shut "$d"; refused "$b" "what arrived would be taken here as a hub (${w#hub }): it was let go at once, and is not what was lent" ;;
      keys*) shut "$d"; refused "$b" "what arrived would be taken here by a driver for keyboards, mice or the like (${w#keys }): it was let go at once, and is not what was lent" ;;
      other*) shut "$d"; refused "$b" "what arrived would be taken here by a driver for something else than storage, printers and sound (${w#other }), $(unless_said)" ;;
      *) shut "$d"; refused "$b" "what arrived could not be read, and was let go" ;;
    esac
  done
  [ -n "$parts" ] || { shut "$d"; refused "$b" "what arrived shows no part of itself here, and was let go"; }
  # All of them first, and then the drivers are asked: one that needs more than one part finds them all.
  for p in $parts; do
    within "$d/$p/authorized" 1 || { shut "$d"; refused "$b" "what arrived took too long to be let in, and was let go"; }
  done
  for p in $parts; do
    # A driver that will not take it is that driver's matter; a device that keeps one at it for too long is let go.
    within "$sys/bus/usb/drivers_probe" "$p" || [ $? -ne 124 ] || refused "$b" "what arrived took too long to be let in, and was let go"
  done
  echo "$b"
}

unless_said() { # how what is taken only when it was said is taken here
  if [ "$borrows" = any ]; then echo "$taken_only_when_said"; else echo "which $only_where_set_up"; fi
}

usb_give() {
  [ $# -eq 1 ] && is_way "$1" || no "that is not the way of a loan"
  set_up_to borrow
  unit=hermod-usb-take-$loan
  b=
  [ ! -f "$run/taken/$loan" ] || read -r b < "$run/taken/$loan" || true
  # Only while what carried it runs is the device at that bus its own: once that has stopped, the device went with it,
  # and the same bus may be another loan's by now.
  if [ -n "$b" ] && is_bus "$b" && "$systemctl" is-active --quiet "$unit.service" 9>&-; then given_up "$b"; else given_up ""; fi
  echo ok
}

# ── for whoever runs the machine ──

# Where root alone enters: the lock is there. Who can open it, also only to read it, can hold it, and keep root from its turn.
root_place() {
  mkdir -m 700 "$run/own" 2>/dev/null || true # it is there already, or another request made it just now; nothing is ever deleted here, or that one's lock would be
  [ -d "$run/own" ] && root_alone "$run/own" && chmod 700 "$run/own" || no "$run/own is not root's alone"
  rm -f "$run/lock" # where it was before
}

locked() { # one thing at a time, also for whoever runs the machine: a request that is at work is waited for
  [ -d "$run" ] || install -d -m 750 -o 0 -g "$account" "$run"
  mkdir -p "$run/loaded" "$run/bound" "$run/taken" "$run/held" "$run/held-parts" "$run/seated" "$run/sensed"
  root_place
  exec 9>"$run/own/lock"
  flock -w 30 9 || no "it is busy with what the service asked; try again in a moment"
}

end_all() { # every loan of a camera, or of a microphone: <which>. Fails where one of them could not be ended
  all_ended=yes
  for f in "$run"/sensed/*; do
    [ -f "$f" ] && is_name "${f##*/}" || continue
    u=
    read -r u rest < "$f" || true
    case "$1:$u" in camera:hermod-see-*|microphone:hermod-hear-*) ;; *) continue ;; esac
    ends=$(( $(date +%s) + patience ))
    sense_ended "${f##*/}" || all_ended=
  done
  [ -n "$all_ended" ]
}

setup() {
  sort=usb
  case "${1:-}:$#" in
    lend:1|borrow:1) ;;
    lend:2) case "$2" in usb|printer|speakers|screen|camera|microphone) sort=$2 ;; *) no "devices.sh setup lend, or devices.sh setup borrow [any]" ;; esac ;;
    borrow:2) [ "$2" = any ] || no "devices.sh setup lend, or devices.sh setup borrow [any]" ;;
    *) no "devices.sh setup lend, or devices.sh setup borrow [any]" ;;
  esac
  [ -d "$systemd" ] || no "this machine has no systemd"
  [ -x "$apt" ] || no "this machine has no apt-get, and this knows no other way to bring what lending a device needs"
  getent group "$account" >/dev/null 2>&1 || no "hermod is not installed here"
  for needs in flock timeout head od awk stat readlink getent date cksum find; do command -v $needs >/dev/null 2>&1 || no "this machine has no $needs, which this needs"; done
  [ -x "$unshare" ] && [ -x "$setpriv" ] && [ -x "$ip" ] && [ -x "$systemd_run" ] || no "this machine lacks unshare, setpriv, ip or systemd-run, which this needs"
  # Before anything is brought or written down: whether what is to be closed off can be, here.
  case "$sort" in camera|microphone)
    made_with || no "whether a camera or a microphone can be closed off here cannot be tried, so none is lent: with what it would be tried cannot be told"
    ! root_alone "$list" || rm -f "$list/.closed-off-$sort" # what an earlier trial found does not hold any more, whatever comes of this one
    rm -f "$run/own/closed-off-$sort"
    t=30; came_out=0
    closed_off "$sort" || came_out=$?
    made_with && [ "$with" = "$began_with" ] || no "this machine was given another Hermod or another system just now; say it again"
    if [ $came_out -ne 0 ]; then
      refusal=$why
      # That it failed stays written down: root's look at what is lent now finds it, and ends that, also where this does not
      # get its turn to do so here.
      if [ $came_out -eq 1 ] && [ -d "$list" ] && root_alone "$list"; then ( umask 077; printf 'failed %s\n' "$with" > "$list/.closed-off-$sort" ); fi
      [ ! -d "$run/sensed" ] || ( locked; end_all "$sort" ) || echo "hermod: a $sort of this machine may still be lent, for a few minutes at most" >&2
      no "$refusal"
    fi ;;
  esac
  # Where root alone writes which device a name is. One that is there and is not root's alone was not made by this,
  # and nothing in it is believed.
  if [ -e "$list" ] || [ -L "$list" ]; then { root_alone "$list" && [ -d "$list" ]; } || rm -rf "$list"; fi
  [ -d "$list" ] || mkdir -m 700 "$list" || no "$list cannot be made"
  root_alone "$list" || no "$list is not root's alone"
  case "$sort" in camera|microphone)
    [ -d "$run" ] || install -d -m 750 -o 0 -g "$account" "$run"
    root_place
    keep_found "$sort" "$with" || no "what was found of the closing off could not be written down" ;;
  esac
  chmod 700 "$list" # nobody else reads it either: that there is somebody's camera here, and what it is called, is told to nobody
  for f in "$list"/* "$list"/.[!.]*; do { [ -e "$f" ] || [ -L "$f" ]; } || continue; root_alone "$f" || rm -rf "$f"; done
  # Of what came with this before, what is still here: one that somebody took away since is not this one's any more,
  # even if it comes again by other hands.
  if [ -f "$list/.packages" ]; then
    installed=$(mktemp)
    "$dpkg_query" -W -f='${Package}\n' > "$installed" 2>/dev/null || true
    grep -Fx -f "$installed" "$list/.packages" > "$list/.packages.new" || true
    rm -f "$installed"
    chmod 644 "$list/.packages.new"
    mv -f "$list/.packages.new" "$list/.packages"
  fi
  # What is missing, and only that, from the machine's own archive. The tools for the kernel that runs now: not what
  # brings new ones with every kernel after, which would stay when this is taken away.
  bring=
  [ -x "$socat" ] || bring="$bring socat"
  [ -x "$openssl" ] || bring="$bring openssl"
  case "$sort" in
    printer) [ -x "$lp" ] || bring="$bring cups-client" ;;
    speakers) [ -x "$pwcat" ] || bring="$bring pipewire-bin" ;;
    screen) [ -x "$mpv" ] || bring="$bring mpv" ;;
    camera) [ -x "$ffmpeg" ] || bring="$bring ffmpeg" ;;
    microphone) [ -x "$arecord" ] || bring="$bring alsa-utils" ;;
  esac
  # By which whoever is logged in at the screen is told that one of these two is in use.
  case "$sort" in camera|microphone) [ -x "$notify_send" ] || bring="$bring libnotify-bin" ;; esac
  # Whoever borrows a printer, speakers or a screen is let at it by their account alone, and this is what writes that down.
  [ "$1" != borrow ] || [ -x "$setfacl" ] || bring="$bring acl"
  if [ "$sort" = usb ] && { ! "$usbip" version >/dev/null 2>&1 || [ ! -x "$usbipd" ]; }; then
    if "$apt" -s install --no-install-recommends "linux-tools-$kernel" >/dev/null 2>&1; then bring="$bring linux-tools-$kernel"; else bring="$bring usbip"; fi
  fi
  [ "$sort" != usb ] || { "$modprobe" -n -q usbip-host >/dev/null 2>&1 && "$modprobe" -n -q vhci-hcd >/dev/null 2>&1; } || bring="$bring linux-modules-extra-$kernel"
  brought=
  if [ -n "$bring" ]; then
    before=$(mktemp); after=$(mktemp); plan=$(mktemp)
    # shellcheck disable=SC2086
    planned() { "$apt" -s install --no-install-recommends $bring 2>/dev/null | sed -n 's/^Inst \([^ ]*\) (.*/\1/p' > "$plan"; }
    planned
    [ -s "$plan" ] || { "$apt" update -q >/dev/null 2>&1 || true; planned; }
    [ -s "$plan" ] || { rm -f "$before" "$after" "$plan"; no "what lending a device needs cannot be installed here: apt-get install$bring"; }
    "$dpkg_query" -W -f='${Package}\n' > "$before"
    # shellcheck disable=SC2086
    DEBIAN_FRONTEND=noninteractive "$apt" -o DPkg::Lock::Timeout=300 install -y -q --no-install-recommends $bring >/dev/null 2>&1 \
      || { rm -f "$before" "$after" "$plan"; no "what lending a device needs cannot be installed here: apt-get install$bring"; }
    "$dpkg_query" -W -f='${Package}\n' > "$after"
    came_with "$before" "$after" "$plan" > "$list/.came"
    cat "$list/.came" "$list/.packages" 2>/dev/null | sort -u > "$list/.packages.new" || true
    mv -f "$list/.packages.new" "$list/.packages"
    chmod 644 "$list/.packages"
    brought=$(tr '\n' ' ' < "$list/.came" | sed 's/ $//')
    rm -f "$before" "$after" "$plan" "$list/.came"
  fi
  # The service prints as itself. So for a printer nothing here may be asked for as root, and no way in is made; only that
  # what came is needed is written down.
  if [ "$sort" = printer ]; then
    echo yes > "$list/.printer.new"
    chmod 644 "$list/.printer.new"
    mv -f "$list/.printer.new" "$list/.printer"
    echo "ok: what printing needs is there${brought:+; brought from the archive: $brought}"
    return 0
  fi
  # What it was set up for, as whoever runs it said: what the way in does, and nothing else.
  if [ "$1" = lend ]; then printf 'yes\n'; else printf '%s\n' "${2:-known}"; fi > "$list/.$1.new"
  chmod 644 "$list/.$1.new"
  mv -f "$list/.$1.new" "$list/.$1"
  if [ "$1" = borrow ]; then
    # A disk that this machine borrows is the machine's once it is let in, and the desktop would mount it by itself for
    # whoever sits at the screen, also when the person who borrowed it is elsewhere: it is not mounted by itself.
    mkdir -p "$rules"
    cat > "$rules/.90-hermod-borrowed.rules.new" <<'RULE'
# Hermod: a disk that this machine borrowed from another is not mounted by itself, for whoever sits at its screen.
SUBSYSTEM=="block", DEVPATH=="/devices/platform/vhci_hcd.*", ENV{UDISKS_AUTO}="0"
RULE
    chmod 644 "$rules/.90-hermod-borrowed.rules.new"
    mv -f "$rules/.90-hermod-borrowed.rules.new" "$rules/90-hermod-borrowed.rules"
    "$udevadm" control --reload >/dev/null 2>&1 || true
  fi
  cat > "$units/hermod-devices.socket" <<UNIT
[Unit]
Description=Hermod: the way by which the service asks for what lending and borrowing a device needs as root

[Socket]
ListenStream=$socket
SocketUser=root
SocketGroup=$account
SocketMode=0660
Accept=yes
MaxConnections=4

[Install]
WantedBy=sockets.target
UNIT
  # It writes only in /run, where it keeps what it is at, and in the kernel's own files; it reads no home.
  cat > "$units/hermod-devices@.service" <<'UNIT'
[Unit]
Description=Hermod: one thing that lending or borrowing a device needs as root

[Service]
ExecStart=/bin/sh /opt/hermod/devices.sh serve
StandardInput=socket
StandardOutput=socket
StandardError=journal
NoNewPrivileges=yes
ProtectSystem=strict
ReadWritePaths=/run
ProtectHome=yes
PrivateTmp=yes
ProtectControlGroups=yes
UNIT
  chmod 644 "$units/hermod-devices.socket" "$units/hermod-devices@.service"
  "$systemctl" daemon-reload
  "$systemctl" enable --quiet --now hermod-devices.socket
  case "$sort" in camera|microphone)
    if timeout 5 "$notify_send" --help 2>/dev/null </dev/null | grep -q -e --print-id; then echo "hermod: whoever is at the screen of this machine sees a notice while one is used, and it goes when it is over"
    else echo "hermod: whoever is at the screen of this machine sees a notice when one begins to be used, and a second one when it is over: what shows notices here cannot take one back"; fi ;;
  esac
  echo "ok: the way in is there${brought:+; brought from the archive: $brought}"
}

add() {
  if [ $# -eq 2 ] && { [ "$2" = speakers ] || [ "$2" = screen ]; }; then
    is_name "$1" || no "a device's name is a small word of letters, digits and dashes, from 2 to 31 of them, such as tv"
    root_alone "$list" || no "there is no list here that root alone writes: devices.sh setup first"
    # A machine has one of each. Under two names two people could have it at once.
    for f in "$list"/*; do
      [ -f "$f" ] && [ "$f" != "$list/$1" ] && [ "$(cat "$f")" = "$2" ] || continue
      if [ "$2" = screen ]; then what="its screen"; else what="its speakers"; fi
      no "this machine lends $what already, under the name ${f##*/}; stop that first"
    done
    echo "$2" > "$list/.$1.new"
    chmod 644 "$list/.$1.new"
    mv -f "$list/.$1.new" "$list/$1"
    rm -f "$list/.$1.before" # what a camera of that name was before is nothing to go back to
    echo ok
    return 0
  fi
  if [ $# -eq 3 ] && { [ "$2" = camera ] || [ "$2" = microphone ]; }; then
    is_name "$1" || no "a device's name is a small word of letters, digits and dashes, from 2 to 31 of them, such as eye"
    root_alone "$list" || no "there is no list here that root alone writes: devices.sh setup first"
    if ! made_with || ! seen_of "$2" || [ "$seen" != yes ]; then # it was set up for another sort, or before the machine became another
      locked
      ends=$(( $(date +%s) + patience ))
      closed_here "$2" || no "$why"
    fi
    if [ "$2" = camera ]; then
      is_video "$3" || no "a camera is found by its video device, as the system names it: video0"
      at=$sys/class/video4linux/$3; is=$3
      [ -e "$at" ] || no "there is no video device $3 here now"
      its=$(cat "$at/index" 2>/dev/null) || its=
    else
      is_sound "$3" || no "a microphone is found by the id of its sound card and a number, as arecord -l shows them: hw:Webcam,0"
      records "$card" "$part" || no "there is no sound card here called so that records: arecord -l shows those that do"
      at=$sys/class/sound/card$c; is=$c; its=$part
    fi
    if [ "$2" = camera ]; then
      # A camera has more than one video device, and some of them give no picture. Where the system says what this one can do, it is asked.
      known_as "$at" 0 || true
      can=$(property ID_V4L_CAPABILITIES)
      case "$can" in ""|*:capture:*) ;; *) no "$3 gives no picture; a camera has more than one video device, and it is another of them" ;; esac
    fi
    # Where it is plugged in, and what it says that it is: only what fits in all of it is this one.
    known_as "$at" "$its" || no "the system does not say what that $2 is and where it is plugged in, in a way by which it could be told from another later; so it is not lent"
    written=$known
    find_now "$2" "$written" && [ $fits -eq 1 ] && [ "$now" = "$is" ] || no "two devices here are that $2 by what the system says of them; so it is not lent"
    # Under two names two people could have it at once, and it could be said to be two people's.
    for f_other in "$list"/*; do
      [ -f "$f_other" ] && [ "$f_other" != "$list/$1" ] || continue
      s=; which=
      read -r s which < "$f_other" || true
      [ "$s" = "$2" ] || continue
      find_now "$2" "$which" || no "what is plugged in here cannot be told now"
      [ "$which" != "$written" ] && { [ $fits -eq 0 ] || [ "$now" != "$is" ]; } || no "this machine lends that $2 already, under the name ${f_other##*/}; stop that first"
    done
    # What was there is kept beside it, for 'undo': whoever asked for this may have it refused elsewhere.
    if [ -f "$list/$1" ]; then cp "$list/$1" "$list/.$1.before"; else rm -f "$list/.$1.before"; fi
    echo "$2 $written" > "$list/.$1.new"
    chmod 600 "$list/.$1.new"
    mv -f "$list/.$1.new" "$list/$1"
    echo "ok $written"
    return 0
  fi
  [ $# -eq 3 ] || [ $# -eq 4 ] || no "devices.sh add <name> usb <maker:product> [any]"
  is_name "$1" || no "a device's name is a small word of letters, digits and dashes, from 2 to 31 of them, such as reader"
  [ "$2" = usb ] || no "root lends USB devices, speakers, a screen, a camera and a microphone here, and nothing else"
  is_id "$3" || no "a USB device is found by its maker and product, as lsusb shows them: 1d6b:0002"
  how=known
  [ $# -eq 3 ] || { [ "$4" = any ] || no "devices.sh add <name> usb <maker:product> [any]"; how=any; }
  root_alone "$list" || no "there is no list here that root alone writes: devices.sh setup first"
  n=0; bus=
  for b in $(all_of "$3"); do bus=$b; n=$((n + 1)); done
  [ $n -le 1 ] || no "two devices here have that maker and product, and this does not guess which of them is meant"
  # Said now, to whoever sets it up, and not only when somebody asks for it.
  if [ $n -eq 1 ]; then lendable "$bus" "$how"; else echo "hermod: it is not plugged in now; what it is, is looked at when it is lent" >&2; fi
  if [ "$how" = any ]; then printf 'usb %s any\n' "$3"; else printf 'usb %s\n' "$3"; fi > "$list/.$1.new"
  chmod 644 "$list/.$1.new"
  mv -f "$list/.$1.new" "$list/$1"
  rm -f "$list/.$1.before"
  echo ok
}

try() { # for whoever puts a newer Hermod on the machine: the first loan after that does not wait for it then
  if root_alone "$list" && [ -f "$list/.lend" ]; then
    locked
    for sort in camera microphone; do
      lends=
      for f in "$list"/*; do
        s=
        [ ! -f "$f" ] || read -r s rest < "$f" || true
        [ "$s" != "$sort" ] || lends=yes
      done
      [ -n "$lends" ] || continue
      ends=$(( $(date +%s) + patience ))
      closed_here "$sort" || echo "hermod: no $sort of this machine is lent now: $why" >&2
    done
  fi
  echo ok
}

undo() {
  [ $# -eq 1 ] && is_name "$1" || no "that is not the name of a device"
  locked
  root_alone "$list" || no "there is no list here that root alone writes"
  # The list first: whatever then cannot be ended, nothing new is lent of what was refused.
  if [ -f "$list/.$1.before" ]; then mv -f "$list/.$1.before" "$list/$1"; else rm -f "$list/$1"; fi
  ends=$(( $(date +%s) + patience ))
  sense_ended "$1" || no "what is sent from it could not be ended"
  echo ok
}

drop() {
  [ $# -eq 1 ] && is_name "$1" || no "that is not the name of a device"
  locked
  back "$1"
  ! root_alone "$list" || rm -f "$list/$1" "$list/.$1.before" # before the rest: whatever then cannot be ended, nothing new is lent of it
  ends=$(( $(date +%s) + patience ))
  seat_ended "$1" || no "what plays or shows here could not be ended"
  ends=$(( $(date +%s) + patience ))
  sense_ended "$1" || no "what is sent from it could not be ended"
  quiet
  echo ok
}

remove() {
  # No request comes in from now on, and one that is at work is waited for: nothing that is taken away here is in use by
  # it meanwhile, and one that was waiting finds afterwards that this machine was set up for nothing.
  "$systemctl" stop hermod-devices.socket >/dev/null 2>&1 || true
  mkdir -p -m 750 "$run"
  root_place
  exec 9>"$run/own/lock"
  flock -w 60 9 || echo "hermod: what the service asked last did not end in time; what it made is taken away all the same" >&2
  # What this machine borrows: every device that came for a loan is let go, and what carried it stopped.
  for f in "$run"/taken/loan*; do
    [ -f "$f" ] || continue
    loan=${f##*/}; unit=hermod-usb-take-$loan; b=
    read -r b < "$f" || true
    if [ -n "$b" ] && is_bus "$b"; then let_go "$b"; else let_go ""; fi
  done
  for u in $(timeout -k 1 10 "$systemctl" list-units --plain --no-legend --all 'hermod-usb-take-*' 2>/dev/null | awk '{ print $1 }'); do
    case "$u" in hermod-usb-take-loan*.service) "$systemctl" stop "$u" >/dev/null 2>&1 || true ;; esac
  done
  # What it lends: every device that this bound comes back to this machine.
  for f in "$run"/bound/*; do
    [ -e "$f" ] || continue
    b=${f##*/}
    is_bus "$b" || continue
    [ ! -e "$drivers/$b" ] || "$usbip" unbind -b "$b" >/dev/null 2>&1 || echo "hermod: a device could not be given back to this machine: $b" >&2
  done
  "$systemctl" stop hermod-usbipd.service >/dev/null 2>&1 || true
  # And what plays or shows for somebody, in whichever session it runs.
  for f in "$run"/seated/*; do
    [ -f "$f" ] && is_name "${f##*/}" || continue
    ends=$(( $(date +%s) + patience ))
    seat_ended "${f##*/}" || echo "hermod: what plays or shows here could not be ended: ${f##*/}" >&2
  done
  # And what sends from a camera or a microphone.
  for f in "$run"/sensed/*; do
    [ -f "$f" ] && is_name "${f##*/}" || continue
    ends=$(( $(date +%s) + patience ))
    sense_ended "${f##*/}" || echo "hermod: what is sent from a camera or a microphone here could not be ended: ${f##*/}" >&2
  done
  # Whatever was written down of them: every unit of these names is asked for, and what is still there afterwards is said.
  # Where the system does not answer that, it is not known, and that is said too.
  still=; unknown=
  its_units=$(timeout -k 1 10 "$systemctl" list-units --plain --no-legend --all 'hermod-see-*' 'hermod-hear-*' 'hermod-try-*' 'hermod-watch-*' 2>/dev/null) || unknown=yes
  for u in $(printf '%s\n' "$its_units" | awk '{ print $1 }'); do
    case "$u" in hermod-see-*.service|hermod-hear-*.service|hermod-try-*.service|hermod-watch-*.service) ;; *) continue ;; esac
    timeout -k 1 10 "$systemctl" stop "$u" >/dev/null 2>&1 || true
    ends=$(( $(date +%s) + patience ))
    says_state is-active "$u"
    case "$state" in inactive|failed|unknown) ;; *) still="$still $u" ;; esac
  done
  [ ! -d "$seats" ] || rmdir "$seats" 2>/dev/null || echo "hermod: something was put in $seats that this did not make, and stays until the machine starts again" >&2
  # The controller for borrowed devices listens again as it did, where it was somebody else's to say; but not while a
  # device is on it that this did not attach, or what came next would be listened to unread.
  if ! put_back; then
    for f in "$run"/held/usb* "$run"/held-parts/usb*; do
      [ ! -f "$f" ] || { echo "hermod: the controller for borrowed devices has a device on it that this did not attach, and goes on holding back what comes next until the machine starts again" >&2; break; }
    done
  fi
  # The parts of the kernel that this loaded, where nothing uses them now: a device on the controller, or one that is
  # handed over, would be torn off by taking them out.
  for m in vhci-hcd usbip-host; do
    [ -e "$run/loaded/$m" ] || continue
    if [ "$m" = vhci-hcd ]; then used=$(arrived); elif bound; then used=yes; else used=; fi
    if [ -n "$used" ] || ! "$modprobe" -r "$m" >/dev/null 2>&1; then echo "hermod: the part of the kernel $m is still in use here, and stays until the machine starts again" >&2; fi
  done
  "$systemctl" disable --quiet --now hermod-devices.socket 2>/dev/null || true
  rm -f "$units/hermod-devices.socket" "$units/hermod-devices@.service" "$socket"
  "$systemctl" daemon-reload 2>/dev/null || true
  if [ -e "$rules/90-hermod-borrowed.rules" ]; then
    rm -f "$rules/90-hermod-borrowed.rules"
    "$udevadm" control --reload >/dev/null 2>&1 || true
  fi
  # Exactly the packages that came with this, as root wrote them down; and only if taking them away takes nothing else.
  # Where they stay, what they are stays written down, so that a later remove knows them.
  keep=
  if root_alone "$list" && [ -s "$list/.packages" ] && root_alone "$list/.packages"; then
    names=
    while read -r p; do
      case "$p" in [a-z0-9]*) ;; *) continue ;; esac
      case "$p" in *[!a-z0-9.+-]*|*-) continue ;; esac
      names="$names $p"
    done < "$list/.packages"
    if [ -n "$names" ]; then
      # shellcheck disable=SC2086
      wanted=$(echo $names | tr ' ' '\n' | sort | tr '\n' ' ')
      # shellcheck disable=SC2086
      would=$("$apt" -s purge $names 2>/dev/null | sed -n 's/^Purg \([^ ]*\).*/\1/p' | sort | tr '\n' ' ')
      if [ "$wanted" != "$would" ]; then
        echo "hermod: what came for devices stays on this machine: taking it away would take others with it ($would)" >&2
        keep=yes
      else
        # shellcheck disable=SC2086
        DEBIAN_FRONTEND=noninteractive "$apt" -o DPkg::Lock::Timeout=300 purge -y -q $names >/dev/null 2>&1 \
          || { echo "hermod: the packages that came for devices could not be taken away now:$names" >&2; keep=yes; }
      fi
    fi
  fi
  if [ -n "$keep" ]; then
    for f in "$list"/* "$list"/.[!.]*; do [ "$f" = "$list/.packages" ] || rm -rf "$f"; done
  else
    rm -rf "$list"
  fi
  if [ -n "$still" ]; then # and what is written down of them stays, for the next time
    echo "hermod: what sends from a camera or a microphone here could not be ended, and may still run. Say this again, or start the machine again:$still" >&2
    exit 1
  fi
  if [ -n "$unknown" ]; then
    echo "hermod: the system did not answer whether anything still sends from a camera or a microphone here. Say this again, or start the machine again" >&2
    exit 1
  fi
  rm -rf "$run"
  echo "ok: nothing of it is left here"
}

serve() {
  serving=yes
  # One line, and no more of it than a request can be, and not for longer than a moment. What else was sent is read by
  # nothing: from here on, whatever runs has nothing of the asker's to read.
  line=$(timeout 5 head -c 1001 | head -n 1) || line=
  exec </dev/null
  ends=$(( $(date +%s) + patience ))
  [ "${#line}" -le 1000 ] || no "that is too long"
  set -f          # nothing in the line becomes the name of a file
  # shellcheck disable=SC2086
  set -- $line    # words, at spaces: no word is ever run
  set +f
  what=${1:-}
  [ $# -eq 0 ] || shift
  case "$what" in
    usb-lend|usb-back|usb-take|usb-give|seat-lend|seat-back|sense-lend|sense-back) ;;
    *) no "this does eight things, and that is none of them" ;;
  esac
  [ -d "$run" ] || install -d -m 750 -o 0 -g "$account" "$run"
  mkdir -p "$run/loaded" "$run/bound" "$run/taken" "$run/held" "$run/held-parts" "$run/seated" "$run/sensed"
  # One thing at a time, whoever asks. What is started from here does not hold this.
  root_place
  exec 9>"$run/own/lock"
  flock -w 5 9 || no "it is busy with what it was asked before"
  case "$what" in
    usb-lend) usb_lend "$@" ;;
    usb-back) usb_back "$@" ;;
    usb-take) usb_take "$@" ;;
    usb-give) usb_give "$@" ;;
    seat-lend) seat_lend "$@" ;;
    seat-back) seat_back "$@" ;;
    sense-lend) sense_lend "$@" ;;
    sense-back) sense_back "$@" ;;
  esac
}

began_with=
case "${1:-}" in setup|add|watch|try|serve) ! made_with || began_with=$with ;; esac
case "${1:-}" in
  setup) shift; setup "$@" ;;
  add) shift; add "$@" ;;
  drop) shift; drop "$@" ;;
  undo) shift; undo "$@" ;;
  try) try ;;
  watch) shift; watch "$@" ;;
  remove) remove ;;
  serve) serve ;;
  *) no "setup lend [usb|printer|speakers|screen|camera|microphone], setup borrow [any], add <name> usb <maker:product> [any], add <name> speakers, add <name> screen, add <name> camera <video device>, add <name> microphone <sound card>, undo <name>, try, drop <name>, remove; or serve and watch, as the system starts it" ;;
esac
