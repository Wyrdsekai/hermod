#!/bin/sh
# For the page: a certificate that phones believe by themselves. Tailscale gets one for the name that this machine has
# there, and a timer of the system asks again each week, which renews it in time. 'hermod page --tailscale' runs it as
# root: sh page-cert.sh <the name>, and sh page-cert.sh --not to take it away again.
#
# The two files go into the service's folder, /etc/hermod, which the service may change as it likes: it can put a link in
# the place of anything there at any moment. So root does nothing by a name in it. Tailscale writes them into a folder of
# root's alone, and from there they are put into the service's folder by the service's own account, each into a new
# file of its own that then takes the place of the old one: whatever link the service put there leads only where it
# could write anyway.
# On a Mac sudo keeps the PATH of whoever typed it, and on it can be folders that are not root's.
[ "$(/usr/bin/uname -s 2>/dev/null)" != Darwin ] || { PATH=/usr/bin:/bin:/usr/sbin:/sbin; export PATH; }
set -eu
no() { echo "hermod: $*" >&2; exit 1; }
# For a test, the machine's files can be a made-up tree and the service's account another, where this runs as a pretend
# root in a space of its own (unshare -r). As the machine's own root they cannot, whatever its environment says.
{ read -r a b c < /proc/self/uid_map; } 2>/dev/null && [ "$a $b $c" != "0 0 4294967295" ] || unset HERMOD_TREE HERMOD_ACCOUNT
tree=${HERMOD_TREE:-}
account=${HERMOD_ACCOUNT:-hermod}
[ "$(id -u)" = 0 ] || no "this needs root"
[ -d "$tree/run/systemd/system" ] || no "this is for a machine with systemd"
unit=$tree/etc/systemd/system/hermod-page-cert
own=$tree/etc/hermod
as_service() { setpriv --reuid="$account" --regid="$account" --clear-groups --no-new-privs "$@"; }
if [ "${1:-}" = --not ]; then
  systemctl disable --now hermod-page-cert.timer >/dev/null 2>&1 || true
  rm -f "$unit.timer" "$unit.service"
  as_service rm -f "$own/page-tailscale.crt" "$own/page-tailscale.key" 2>/dev/null || true
  systemctl daemon-reload
  exit 0
fi
name=${1:-}
case "$name" in ""|*[!a-z0-9.-]*) no "that is no name: $name" ;; esac
command -v tailscale >/dev/null 2>&1 || no "there is no tailscale on this machine"
new=$(mktemp -d "$tree/run/hermod-page-cert.XXXXXX")
trap 'rm -rf "$new"' EXIT
tailscale cert --min-validity 720h --cert-file "$new/crt" --key-file "$new/key" "$name" >/dev/null || no "tailscale gave no certificate for $name"
for f in crt key; do
  # shellcheck disable=SC2016
  as_service sh -c 'umask 077; t=$(mktemp "$1/.page-tailscale.$2.XXXXXX") || exit 1; cat > "$t" && mv -f "$t" "$1/page-tailscale.$2" || { rm -f "$t"; exit 1; }' \
    sh "$own" "$f" < "$new/$f" || no "the certificate could not be handed to the service"
done
printf '[Unit]\nDescription=Hermod: the certificate of the page, renewed in time\n\n[Service]\nType=oneshot\nExecStart=/bin/sh /opt/hermod/page-cert.sh %s\n' "$name" > "$unit.service"
printf '[Unit]\nDescription=Hermod: the certificate of the page, looked at each week\n\n[Timer]\nOnCalendar=weekly\nRandomizedDelaySec=6h\nPersistent=true\n\n[Install]\nWantedBy=timers.target\n' > "$unit.timer"
systemctl daemon-reload
systemctl enable --now hermod-page-cert.timer >/dev/null 2>&1
echo "/etc/hermod/page-tailscale.crt /etc/hermod/page-tailscale.key"
