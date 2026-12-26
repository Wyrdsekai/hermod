#!/bin/sh
# The ports of a machine that carries messages or serves the page for phones, where ufw guards it. Run as root.
#   firewall.sh add <address> <port> [other carriers' addresses]   open what carrying needs, and nothing more
#   firewall.sh page <port> <address> [more of its addresses]       open the page
#   firewall.sh no-page                                             close the page
#   firewall.sh space <port> <address>, firewall.sh no-space        the same for the space that it lends
#   firewall.sh folders <port> <address>, firewall.sh no-folders    and for the folders that people's devices bring to it
#   firewall.sh devices <address> <first> <last>, no-devices        and for the ways of the devices that it lends
#   firewall.sh remove                                              close all of it
# Every rule has the comment 'hermod', 'hermod-page', 'hermod-space', 'hermod-folders' or 'hermod-devices', and no other
# rule is looked at.
# On a Mac sudo keeps the PATH of whoever typed it, and on it can be folders that are not root's.
[ "$(/usr/bin/uname -s 2>/dev/null)" != Darwin ] || { PATH=/usr/bin:/bin:/usr/sbin:/sbin; export PATH; }
set -eu
command -v ufw >/dev/null 2>&1 || { echo "hermod: no ufw here, so no rule is needed or made"; exit 0; }

remove() {
  while :; do
    n=$(ufw status numbered | sed -n "s/^\[ *\([0-9]*\)\].*# $1\$/\1/p" | tail -n 1)
    [ -n "$n" ] || break
    ufw --force delete "$n" >/dev/null
  done
}

case "${1:-}" in
  add)
    addresses=$2; port=$3; shift 3
    case "$port" in ""|*[!0-9]*) echo "hermod: that is no port: $port" >&2; exit 2 ;; esac
    case "$addresses" in ""|,*|*,|*,,*|*[!0-9.,]*) echo "hermod: that is no address: $addresses" >&2; exit 2 ;; esac
    primary=${addresses%%,*}
    for other in "$@"; do case "$other" in ""|*[!0-9.]*) echo "hermod: that is no address: $other" >&2; exit 2 ;; esac; done
    remove hermod
    old_ifs=$IFS; IFS=,
    for address in $addresses; do
      IFS=$old_ifs
      ufw allow proto tcp to "$address" port "$port" comment hermod >/dev/null
    done
    IFS=$old_ifs
    for other in "$@"; do ufw allow proto tcp from "$other" to "$primary" port $((port + 2000)) comment hermod >/dev/null; done
    ufw status | grep -F '# hermod' || echo "hermod: the rules are in, and ufw is not switched on"
    ;;
  page|space|folders)
    what=$1; port=$2; shift 2
    remove "hermod-$what"
    for address in "$@"; do ufw allow proto tcp to "$address" port "$port" comment "hermod-$what" >/dev/null; done
    ufw status | grep -F "# hermod-$what" || echo "hermod: the rule is in, and ufw is not switched on"
    ;;
  no-page) remove hermod-page ;;
  no-space) remove hermod-space ;;
  devices)
    # The ports at which the ways of the devices that it lends wait, at the address(es) that the others reach it at: a
    # way lets in nobody but the other machine of its loan, and nothing waits at them while nothing is lent.
    addresses=$2; first=$3; last=$4
    case "$addresses" in ""|,*|*,|*,,*|*[!0-9.,]*) echo "hermod: that is no address: $addresses" >&2; exit 2 ;; esac
    for n in "$first" "$last"; do case "$n" in ""|*[!0-9]*) echo "hermod: that is no port: $n" >&2; exit 2 ;; esac; done
    remove hermod-devices
    old_ifs=$IFS; IFS=,
    for address in $addresses; do
      IFS=$old_ifs
      ufw allow proto tcp to "$address" port "$first:$last" comment hermod-devices >/dev/null
    done
    IFS=$old_ifs
    ufw status | grep -F "# hermod-devices" || echo "hermod: the rule is in, and ufw is not switched on"
    ;;
  no-folders) remove hermod-folders ;;
  no-devices) remove hermod-devices ;;
  remove) remove hermod; remove hermod-page; remove hermod-space; remove hermod-folders; remove hermod-devices ;;
  *) echo "firewall.sh add <address> <port> [others] | page|space|folders <port> <address> | devices <address> <first> <last> | no-page | no-space | no-folders | no-devices | remove" >&2; exit 2 ;;
esac
