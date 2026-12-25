#!/bin/sh
# Rooms: places of their own on this machine, for people of the house or their guests to run programs in. Incus makes
# them; this sets it up so that the service, which has no rights of its own, can make rooms and nothing else, and so
# that a room reaches the internet and neither this machine, nor the network at home, nor another room.
# 'hermod rooms' runs it as root:
#   sh rooms.sh setup <how many> <processors each> <memory each, MiB> <disk each, GiB> <address> <first port> [card]
#     <address> is the one at home at which people come into their rooms. With a second one after a comma, the same
#     ports are led to the rooms at that one too: for whoever is not at home, such as the machine's address in Tailscale.
#   sh rooms.sh remove       everything that the first made, and Incus itself if this brought it and nobody else uses it
# Each step of 'setup' is taken only if it has not been taken yet, so it can be run again.
#
# The way into a room is made here and not by the service: a port of this machine is led to a fixed address on the
# rooms' network, one for each room that there may be. Incus could make such doors for the service, but whoever may
# make one of those may also lead it to Incus's own socket, and is root on the machine from then on.
#
# What this writes down for itself, and what the unit of the doors runs at every start, lies in /etc/hermod-rooms, which
# is root's alone. Not in /etc/hermod: that is the service's, which could put a file of its own there for root to run, a
# link for root to write through, or words for root to believe when the rooms are taken away.
# On a Mac sudo keeps the PATH of whoever typed it, and on it can be folders that are not root's.
[ "$(/usr/bin/uname -s 2>/dev/null)" != Darwin ] || { PATH=/usr/bin:/bin:/usr/sbin:/sbin; export PATH; }
set -eu
export LC_ALL=C # lists are sorted and compared here, and both must go by the same order of letters
umask 022       # what it writes down is believed later only if nobody else may change it
no() { echo "hermod: $*" >&2; exit 1; }
# Which packages came with this: those that are there now and were not before, and that apt itself said it would bring
# new. Only these are ever taken away again. Both halves are needed: on a real machine, a list that was sorted by another
# order of letters than it was compared by made packages look new that had been there for years, and they were purged.
came_with() { # <names before> <names after> <names that apt said it would bring new>
  b=$(mktemp); a=$(mktemp); p=$(mktemp)
  sort -u "$1" > "$b"; sort -u "$2" > "$a"; sort -u "$3" > "$p"
  comm -13 "$b" "$a" | comm -12 - "$p"
  rm -f "$b" "$a" "$p"
}
[ "${1:-}" != came-with ] || { came_with "$2" "$3" "$4"; exit 0; }
# For a test, the machine's files can be a made-up tree and the service's account another, where this runs as a pretend
# root in a space of its own (unshare -r). As the machine's own root they cannot, whatever its environment says.
{ read -r a b c < /proc/self/uid_map; } 2>/dev/null && [ "$a $b $c" != "0 0 4294967295" ] || unset HERMOD_TREE HERMOD_ACCOUNT
tree=${HERMOD_TREE:-}
account=${HERMOD_ACCOUNT:-hermod}
[ "$(id -u)" = 0 ] || no "this needs root"
[ -d "$tree/run/systemd/system" ] && command -v apt-get >/dev/null 2>&1 || no "rooms are for a Debian or Ubuntu machine with systemd"
bridge=hermodbr0
pool=hermod-rooms
rules=hermod-rooms
note=$tree/etc/hermod-rooms
unit=$tree/etc/systemd/system/hermod-rooms-doors.service
# Where these were written before 0.3.0 was out: in the service's folder. Only ever taken away there, and never read.
was=$tree/etc/hermod/rooms
# The settings of the kernel that setup changes, by way of Incus: only these are ever put back, and only to a number.
tuned="fs.inotify.max_user_instances fs.inotify.max_user_watches fs.inotify.max_queued_events kernel.keys.maxkeys kernel.keys.maxbytes net.core.bpf_jit_limit vm.max_map_count fs.aio-max-nr kernel.dmesg_restrict"
# What this was written against and tried with. Another Incus may answer differently, and then no rooms are given.
tried="6.0. 7.0."
x() { incus "$@" < /dev/null; }
has() { x "$@" >/dev/null 2>&1; }

root_alone() { # whether a file or a directory is root's alone: root's, no link, and nobody else may write it
  [ -e "$1" ] && [ ! -L "$1" ] || return 1
  o=$(stat -c %u "$1") && m=$(stat -c %a "$1") || return 1
  [ "$o" = 0 ] || return 1
  # The last two digits are what its group and everybody else may: none of them may write.
  g=${m%?}; g=${g#"${g%?}"}; e=${m#"${m%?}"}
  case "$g$e" in *[2367]*) return 1 ;; esac
}
# Whether root wrote this down: a file in root's own folder, and both root's alone. Nothing else is believed.
noted() { [ -d "$note" ] && root_alone "$note" && [ -f "$note/$1" ] && root_alone "$note/$1"; }
# The service's own place in Incus: user- and the number of its account, and nothing else.
is_project() { case "$1" in user-*) ;; *) return 1 ;; esac; case "${1#user-}" in ""|*[!0-9]*) return 1 ;; esac; }

remove() {
  project=
  ! noted project || project=$(head -n 1 "$note/project")
  is_project "$project" || project=
  if [ -z "$project" ] && id "$account" >/dev/null 2>&1; then project=user-$(id -u "$account"); fi
  # The packages that came with the rooms, as root wrote them down: each a name, and none that apt-get could read as
  # anything else.
  packages=
  if noted packages; then
    while read -r p; do
      case "$p" in [a-z0-9]*) ;; *) continue ;; esac
      case "$p" in *[!a-z0-9.+-]*|*-) continue ;; esac
      packages="$packages $p"
    done < "$note/packages"
  fi
  others=""
  if command -v incus >/dev/null 2>&1 && has info; then
    if [ -n "$project" ] && has project show "$project"; then
      for n in $(x list --project "$project" -f csv -c n 2>/dev/null); do x delete -f "$n" --project "$project" >/dev/null 2>&1 || true; done
      for f in $(x image list --project "$project" -f csv -c f 2>/dev/null); do x image delete "$f" --project "$project" >/dev/null 2>&1 || true; done
      x project delete "$project" >/dev/null 2>&1 || echo "hermod: the place of the rooms in Incus, $project, could not be taken away" >&2
    fi
    # What Incus keeps of the service itself, so that it knew it again: of no use to anybody now.
    if [ -n "$project" ]; then
      for f in $(x config trust list -f csv 2>/dev/null | grep "^incus-$project," | cut -d, -f4); do x config trust remove "$f" >/dev/null 2>&1 || true; done
      rm -rf "$tree/var/lib/incus/users/${project#user-}"
    fi
    x network unset "$bridge" security.acls >/dev/null 2>&1 || true
    x network acl delete "$rules" >/dev/null 2>&1 || true
    x network delete "$bridge" >/dev/null 2>&1 || true
    x storage delete "$pool" >/dev/null 2>&1 || true
    # Whatever else Incus holds is somebody's who came after: then Incus stays.
    others=$( { x list --all-projects -f csv -c n; x storage list -f csv -c n; x network list -f csv -c n,m | grep ',YES$' || true; x project list -f csv -c n | grep -v '^default' || true; } 2>/dev/null | tr '\n' ' ')
  fi
  systemctl disable --now hermod-rooms-doors.service >/dev/null 2>&1 || true
  rm -f "$unit"
  nft delete table ip hermod_rooms 2>/dev/null || true
  if command -v iptables >/dev/null 2>&1; then
    iptables -S DOCKER-USER 2>/dev/null | grep -- '--comment hermod-rooms' | sed 's/^-A /-D /' | while read -r rule; do
      set -f; set -- $rule; set +f   # the words of the rule as iptables printed it, handed back as words: none of them is run
      iptables "$@" 2>/dev/null || true
    done
  fi
  if command -v ufw >/dev/null 2>&1; then
    while :; do
      n=$(ufw status numbered 2>/dev/null | sed -n 's/^\[ *\([0-9]*\)\].*# hermod-rooms$/\1/p' | tail -n 1)
      [ -n "$n" ] || break
      ufw --force delete "$n" >/dev/null
    done
  fi
  if id "$account" >/dev/null 2>&1 && id -nG "$account" | tr ' ' '\n' | grep -qx incus; then
    gpasswd -d "$account" incus >/dev/null 2>&1 || true
    systemctl try-restart hermod.service >/dev/null 2>&1 || true # or it keeps the right until it is started again
  fi
  if [ -n "$packages" ] && [ -n "$(echo "$others" | tr -d ' ')" ]; then
    echo "hermod: Incus stays on this machine, because it holds more than the rooms: $others" >&2
  elif [ -n "$packages" ]; then # Incus came with this, so it goes with it, and with it what its packages left in the machine
    wanted=$(echo $packages | tr ' ' '\n' | sort | tr '\n' ' ')
    # shellcheck disable=SC2086
    would=$(apt-get -s purge $packages 2>/dev/null | sed -n 's/^Purg \([^ ]*\).*/\1/p' | sort | tr '\n' ' ')
    if [ "$wanted" != "$would" ]; then
      echo "hermod: Incus stays on this machine: taking its packages away would take others with them ($would)" >&2
    else
      systemctl stop incus.service incus.socket incus-user.service incus-user.socket incus-startup.service lxcfs.service >/dev/null 2>&1 || true
      # shellcheck disable=SC2086
      if DEBIAN_FRONTEND=noninteractive apt-get -o DPkg::Lock::Timeout=300 purge -y -q $packages >/dev/null 2>&1; then
        rm -rf "$tree/var/lib/incus" "$tree/var/log/incus" "$tree/var/cache/incus" "$tree/var/lib/lxcfs" "$tree/run/incus"
        ! noted subuid || sed -i '/^root:1000000:1000000000$/d' "$tree/etc/subuid" "$tree/etc/subgid" || true
        ! noted user || { id incus >/dev/null 2>&1 && userdel incus 2>/dev/null || true; }
        getent group incus >/dev/null 2>&1 && groupdel incus 2>/dev/null || true
        getent group incus-admin >/dev/null 2>&1 && groupdel incus-admin 2>/dev/null || true
        # The rules for its containers stay loaded in the kernel when their files are gone; those that came with it are taken out.
        if noted apparmor && [ -r "$tree/sys/kernel/security/apparmor/profiles" ]; then
          sed 's/ ([a-z]*)$//' "$tree/sys/kernel/security/apparmor/profiles" | sort | comm -13 "$note/apparmor" - | grep -E '^(/usr/bin/lxc-|lxc-|incus)' | while read -r p; do printf '%s' "$p" > "$tree/sys/kernel/security/apparmor/.remove" 2>/dev/null || true; done
        fi
        if noted sysctl; then
          while read -r k v; do
            case " $tuned " in *" $k "*) ;; *) continue ;; esac
            case "$v" in ""|*[!0-9]*) continue ;; esac
            sysctl -q -w "$k=$v" 2>/dev/null || true
          done < "$note/sysctl"
        fi
        ! noted dnsmasq || rmdir "$tree/etc/dnsmasq.d" 2>/dev/null || true
      else
        echo "hermod: the packages of Incus could not be taken away now:$packages" >&2
      fi
    fi
  elif [ -e "$was.packages" ]; then
    echo "hermod: what came with the rooms was written down where it is believed no more, so Incus stays on this machine, with all that came with it" >&2
  fi
  # Its tables in the packet filter stay behind, empty, when its last network is gone.
  if command -v nft >/dev/null 2>&1; then
    for family in inet bridge netdev; do
      if nft list table $family incus >/dev/null 2>&1 && ! nft list table $family incus | grep -q 'chain '; then nft delete table $family incus 2>/dev/null || true; fi
    done
  fi
  rm -rf "$note"
  # A name in the service's folder is only taken away there, which follows no link.
  for n in project packages subuid user dnsmasq apparmor sysctl nft forward image; do rm -f "$was.$n" 2>/dev/null || true; done
  systemctl daemon-reload
}

case "${1:-}" in
  remove) remove; exit 0 ;;
  setup) ;;
  *) echo "rooms.sh setup <how many> <processors each> <memory each, MiB> <disk each, GiB> <address> <first port> [card] | remove" >&2; exit 2 ;;
esac
id "$account" >/dev/null 2>&1 || no "hermod is not installed on this machine"
project=user-$(id -u "$account")
many=$2; cpus=$3; memory=$4; disk=$5; address=$6; first=$7; card=${8:-}
for n in "$many" "$cpus" "$memory" "$disk" "$first"; do case "$n" in ""|0|*[!0-9]*) no "that is no number to go by: $n" ;; esac; done
[ "$many" -le 100 ] || no "at most a hundred rooms"
case "$address" in ""|*[!0-9.,]*|*,*,*|,*|*,) no "that is no address: $address" ;; esac
doors=$(echo "$address" | sed 's/,/, /') # one address, or the one at home and the one for elsewhere
command -v nft >/dev/null 2>&1 || no "the doors of the rooms are made with nft, which is not on this machine: apt-get install nftables"
# A room with the card is made ready for it when it is made, and without this none of them would start.
[ "$card" != card ] || command -v nvidia-container-cli >/dev/null 2>&1 || no "to lend a card to rooms, this machine needs NVIDIA's toolkit for containers: nvidia-container-toolkit"

# Where root writes down what it needs later. One that is there and is not root's alone was not made by this, and
# nothing in it is believed.
if [ -e "$note" ] || [ -L "$note" ]; then { [ -d "$note" ] && root_alone "$note"; } || rm -rf "$note"; fi
[ -d "$note" ] || mkdir -m 700 "$note"
chmod 700 "$note"
root_alone "$note" || no "$note is not root's alone"
for f in "$note"/* "$note"/.[!.]*; do { [ -e "$f" ] || [ -L "$f" ]; } || continue; root_alone "$f" || rm -rf "$f"; done

if ! command -v incus >/dev/null 2>&1; then
  bring="incus-base incus-client btrfs-progs"
  before=$(mktemp); after=$(mktemp); plan=$(mktemp)
  new() { apt-get -s install --no-install-recommends $bring 2>/dev/null | sed -n 's/^Inst \([^ ]*\) (.*/\1/p' > "$plan"; }
  new
  [ -s "$plan" ] || { apt-get update -q >/dev/null 2>&1; new; }
  [ -s "$plan" ] || { rm -f "$before" "$after" "$plan"; no "Incus cannot be installed here: apt-get install $bring"; }
  dpkg-query -W -f='${Package}\n' > "$before"
  grep -q '^root:1000000:1000000000$' "$tree/etc/subuid" 2>/dev/null || : > "$note/subuid"
  # The packages of its makers bring a user of that name (7.0); Debian's and Ubuntu's own bring none.
  id incus >/dev/null 2>&1 || : > "$note/user"
  [ -d "$tree/etc/dnsmasq.d" ] || : > "$note/dnsmasq"
  [ ! -r "$tree/sys/kernel/security/apparmor/profiles" ] || sed 's/ ([a-z]*)$//' "$tree/sys/kernel/security/apparmor/profiles" | sort > "$note/apparmor"
  for k in $tuned; do
    v=$(sysctl -n "$k" 2>/dev/null) && echo "$k $v"
  done > "$note/sysctl"
  DEBIAN_FRONTEND=noninteractive apt-get -o DPkg::Lock::Timeout=300 install -y -q --no-install-recommends $bring >/dev/null 2>&1 \
    || { rm -f "$before" "$after" "$plan" "$note/subuid" "$note/user" "$note/dnsmasq" "$note/apparmor" "$note/sysctl"; no "Incus cannot be installed here: apt-get install $bring"; }
  dpkg-query -W -f='${Package}\n' > "$after"
  came_with "$before" "$after" "$plan" > "$note/packages"
  rm -f "$before" "$after" "$plan"
fi
echo "$project" > "$note/project"
i=0; until has info; do i=$((i + 1)); [ $i -le 60 ] || no "Incus does not answer"; sleep 1; done
is=$(x version 2>/dev/null | sed -n 's/^Server version: //p')
known=no
for line in $tried; do case "$is" in "$line"*) known=yes ;; esac; done
[ "$known" = yes ] || no "this was made for Incus $(echo "$tried" | sed 's/\. /.x and /; s/\.$/.x/') and tried with them, and this machine has $is. Rooms are not given with another one until that has been tried too"

# Run again with other numbers, what there is follows them where that harms no room: more and larger, never smaller.
if ! has storage show "$pool"; then
  x storage create "$pool" btrfs size=$((many * disk + 6))GiB >/dev/null
else
  is=$(x storage get "$pool" size); is=${is%GiB}
  case "$is" in ""|*[!0-9]*) ;; *) [ $((many * disk + 6)) -le "$is" ] || x storage set "$pool" size=$((many * disk + 6))GiB >/dev/null || no "the place for the rooms on the disk could not be made larger" ;; esac
fi
if ! has network show "$bridge"; then
  made=""
  for n in 80 81 82 83 84 85 86 87 88 89; do
    ip -4 route show match "10.77.$n.0/24" 2>/dev/null | grep -qv '^default' && continue # somebody has this network already, or one that it lies in
    x network create "$bridge" ipv4.address=10.77.$n.1/24 ipv4.nat=true ipv6.address=none >/dev/null && { made=yes; break; }
  done
  [ -n "$made" ] || no "no network could be made for the rooms"
fi
own=$(x network get "$bridge" ipv4.address | cut -d/ -f1)
net=${own%.*}
# Names are looked up for the rooms by this machine. It does not tell them of the house: no name that leads to an address
# at home, no address at home looked up backwards, and no name of another room.
x network set "$bridge" dns.mode=none >/dev/null
x network set "$bridge" raw.dnsmasq="bogus-priv
stop-dns-rebind" >/dev/null

# What a room may reach is said to Incus, which holds every room to it whatever the room does. Incus lets a room ask this
# machine for an address and for names by itself. Everything that is refused here is refused before anything is allowed,
# in whichever order it stands: nothing at home, nothing that is everybody's or nobody's address, and no mail.
if has network acl show "$rules"; then x network unset "$bridge" security.acls >/dev/null 2>&1 || true; x network acl delete "$rules" >/dev/null; fi
x network acl create "$rules" >/dev/null
x network acl rule add "$rules" egress action=reject destination=10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,100.64.0.0/10,169.254.0.0/16,224.0.0.0/4,240.0.0.0/4,0.0.0.0/8,127.0.0.0/8 >/dev/null
x network acl rule add "$rules" egress action=reject protocol=tcp destination_port=25 >/dev/null
x network acl rule add "$rules" egress action=allow >/dev/null
x network acl rule add "$rules" ingress action=allow protocol=tcp destination_port=22 >/dev/null
x network set "$bridge" security.acls="$rules" >/dev/null

# The doors: port by port of this machine to the place of each room, in a table of the packet filter that is this alone.
# Docker closes forwarding for everybody on a machine; where it does, three rules beside its own name this bridge and
# nothing else. Both are put back whenever the machine or Docker starts.
{
  echo "table ip hermod_rooms"
  echo "delete table ip hermod_rooms"
  echo "table ip hermod_rooms {"
  for hook in prerouting output; do
    echo "  chain $hook { type nat hook $hook priority -110; policy accept;"
    k=0; while [ $k -lt "$many" ]; do echo "    ip daddr { $doors } tcp dport $((first + k)) dnat to $net.$((11 + k)):22"; k=$((k + 1)); done
    echo "  }"
  done
  echo "}"
} > "$note/doors.nft"
: > "$note/doors.sh"
if iptables -S FORWARD 2>/dev/null | grep -q -- '-P FORWARD DROP' && iptables -S DOCKER-USER >/dev/null 2>&1; then
  for rule in "-i $bridge -m comment --comment hermod-rooms -j ACCEPT" "-o $bridge -m conntrack --ctstate RELATED,ESTABLISHED -m comment --comment hermod-rooms -j ACCEPT" "-o $bridge -p tcp -m tcp --dport 22 -m comment --comment hermod-rooms -j ACCEPT"; do
    echo "iptables -C DOCKER-USER $rule 2>/dev/null || iptables -I DOCKER-USER $rule" >> "$note/doors.sh"
  done
fi
printf '[Unit]\nDescription=Hermod: the doors of the rooms of this machine, and their way out beside the rules of Docker\nAfter=docker.service\nPartOf=docker.service\n\n[Service]\nType=oneshot\nRemainAfterExit=yes\nExecStart=%s -f %s\nExecStart=/bin/sh %s\n\n[Install]\nWantedBy=multi-user.target docker.service\n' "$(command -v nft)" "$note/doors.nft" "$note/doors.sh" > "$unit"
# What was written in the service's folder before is not run any more, and goes.
for n in nft forward; do rm -f "$was.$n" 2>/dev/null || true; done
systemctl daemon-reload
systemctl enable hermod-rooms-doors.service >/dev/null 2>&1
systemctl restart hermod-rooms-doors.service || no "the doors of the rooms could not be made"
if command -v ufw >/dev/null 2>&1 && ufw status 2>/dev/null | grep -q '^Status: active'; then
  while :; do # anew each time, so that other numbers than last time are followed
    n=$(ufw status numbered 2>/dev/null | sed -n 's/^\[ *\([0-9]*\)\].*# hermod-rooms$/\1/p' | tail -n 1)
    [ -n "$n" ] || break
    ufw --force delete "$n" >/dev/null
  done
  ports=$first; [ "$many" = 1 ] || ports="$first:$((first + many - 1))"
  ufw allow in on "$bridge" to any port 53 comment hermod-rooms >/dev/null
  ufw allow in on "$bridge" to any port 67 proto udp comment hermod-rooms >/dev/null
  ufw route allow in on "$bridge" comment hermod-rooms >/dev/null
  ufw route allow out on "$bridge" to "$net.0/24" port 22 proto tcp comment hermod-rooms >/dev/null
  for a in $(echo "$address" | tr ',' ' '); do ufw allow proto tcp to "$a" port "$ports" comment hermod-rooms >/dev/null; done
fi

# The place that the service may work in: rooms with limits, each as somebody else on this machine, the card if it is
# lent, and nothing of the machine: no folder, no device, no door.
gpu=block; [ "$card" != card ] || gpu=allow
has project show "$project" || x project create "$project" -c features.images=true -c features.profiles=true -c features.storage.volumes=true -c features.networks=false -c restricted=true >/dev/null
x project unset "$project" restricted.idmap.uid >/dev/null 2>&1 || true
x project unset "$project" restricted.idmap.gid >/dev/null 2>&1 || true
x project set "$project" restricted.containers.nesting=allow restricted.containers.privilege=isolated restricted.containers.lowlevel=block restricted.devices.disk=managed restricted.devices.gpu=$gpu \
  restricted.devices.proxy=block restricted.devices.nic=managed restricted.devices.unix-char=block restricted.devices.unix-block=block restricted.devices.usb=block restricted.devices.pci=block \
  restricted.virtual-machines.lowlevel=block restricted.networks.access="$bridge" \
  limits.virtual-machines=0 limits.disk=$((many * disk + 5))GiB >/dev/null
if ! x profile device show default --project "$project" 2>/dev/null | grep -q '^root:'; then
  x profile device add default root disk path=/ pool="$pool" size="${disk}GiB" --project "$project" >/dev/null
else
  is=$(x profile device get default root size --project "$project"); is=${is%GiB}
  if [ "$is" != "$disk" ]; then
    # Every room has the disk that is said here. Larger is given to all of them; smaller would put one over what it may have.
    [ "$disk" -gt "${is:-0}" ] || [ -z "$(x list --project "$project" -f csv -c n 2>/dev/null)" ] || no "the rooms that there are have $is GB of disk each, and cannot be given less. Take them away first, or say --disk ${is}G"
    x profile device set default root size="${disk}GiB" --project "$project" >/dev/null
  fi
fi
x profile device show default --project "$project" 2>/dev/null | grep -q '^eth0:' || x profile device add default eth0 nic network="$bridge" name=eth0 --project "$project" >/dev/null
# Each room by itself on the network, and only with the address that it was given: or one could take another's place at its door.
x profile device set default eth0 security.port_isolation=true security.mac_filtering=true security.ipv4_filtering=true --project "$project" >/dev/null

# What every room begins as: a Debian with a way in by SSH and a key, and no password anywhere. Made the first time, and
# anew when this is run and it is older than a month: a room that is made from it should not begin with old programs.
# The rooms that there are stay as they are; what is in them is their people's to keep up.
old=""
if x image alias list --project "$project" -f csv 2>/dev/null | grep -q '^hermod-room,'; then
  made=$(cat "$note/image" 2>/dev/null || echo 0)
  case "$made" in ""|*[!0-9]*) made=0 ;; esac
  [ $(($(date +%s) - made)) -lt 2592000 ] || old=$(x image list hermod-room --project "$project" -f csv -c F 2>/dev/null | head -n 1)
fi
if [ -n "$old" ] || ! x image alias list --project "$project" -f csv 2>/dev/null | grep -q '^hermod-room,'; then
  # While it is made there is one more than the rooms, for a moment.
  x project set "$project" limits.containers=$((many + 1)) limits.cpu=$(((many + 1) * cpus)) limits.memory=$(((many + 1) * memory))MiB limits.processes=$(((many + 1) * 4096)) >/dev/null
  ! has info hermod-room-build --project "$project" || x delete -f hermod-room-build --project "$project" >/dev/null
  x launch images:debian/13 hermod-room-build --project "$project" -c security.nesting=true -c security.idmap.isolated=true -c limits.cpu="$cpus" -c limits.memory="${memory}MiB" -c limits.processes=4096 -d eth0,ipv4.address="$net.10" >/dev/null 2>&1 || no "the first room could not be started"
  i=0; until x exec hermod-room-build --project "$project" -- getent hosts deb.debian.org >/dev/null 2>&1; do
    i=$((i + 1)); [ $i -le 60 ] || { x delete -f hermod-room-build --project "$project" >/dev/null 2>&1; no "a room does not reach the internet from here"; }; sleep 1
  done
  x exec hermod-room-build --project "$project" -- sh -c 'export DEBIAN_FRONTEND=noninteractive; apt-get update -q >/dev/null 2>&1 && apt-get install -y -q --no-install-recommends openssh-server sudo ca-certificates curl less nano >/dev/null 2>&1 && apt-get clean && rm -f /etc/ssh/ssh_host_* && : > /etc/machine-id && printf "PasswordAuthentication no\nKbdInteractiveAuthentication no\nPermitRootLogin no\n" > /etc/ssh/sshd_config.d/hermod.conf && useradd -m -s /bin/bash guest && passwd -l guest >/dev/null && echo "guest ALL=(ALL) NOPASSWD: ALL" > /etc/sudoers.d/guest && systemctl enable ssh >/dev/null 2>&1' \
    || { x delete -f hermod-room-build --project "$project" >/dev/null 2>&1; no "what a room needs could not be installed in it"; }
  x stop hermod-room-build --project "$project" >/dev/null
  x publish hermod-room-build --project "$project" --alias hermod-room --reuse >/dev/null
  x delete hermod-room-build --project "$project" >/dev/null
  [ -z "$old" ] || x image delete "$old" --project "$project" >/dev/null 2>&1 || true
  date +%s > "$note/image"
fi
# So many rooms, and what they may have together, and no more.
x project set "$project" limits.containers="$many" limits.cpu=$((many * cpus)) limits.memory=$((many * memory))MiB limits.processes=$((many * 4096)) >/dev/null 2>&1 \
  || no "there are more rooms on this machine, or larger ones, than these numbers allow. Take some away first: hermod rooms"

if ! id -nG "$account" | tr ' ' '\n' | grep -qx incus; then
  usermod -aG incus "$account"
  systemctl restart hermod.service
  i=0; while [ ! -S "$tree/run/hermod/hermod.sock" ] || ! hermod status >/dev/null 2>&1; do i=$((i + 1)); [ $i -le 60 ] || no "the service does not start again"; sleep 0.5; done
fi
! iptables -S 2>/dev/null | grep -q '^-N evpn' || echo "hermod: a VPN's lock is on this machine. While the VPN is on, the rooms go out through it, as the machine does." >&2
echo "$project $own"
