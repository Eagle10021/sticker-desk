#!/bin/sh
# Boots the R51 into the built system over the cable, writing nothing to its disk. Run with sudo or
# pkexec and leave it running. Ctrl+C, or creating build/netboot.stop, stops serving and closes the
# firewall again; so does twelve hours passing.
#
#   sudo tools/netboot.sh [interface]        (default: eno1)
#
# Only the R51's network card is answered. Changes made on it are kept in build/netboot.qcow2 here;
# deleting that file goes back to the freshly built system.
set -eu
# pkexec names the person by number, sudo by name; the disk is served as that person.
[ -z "${SUDO_USER:-}" ] && [ -n "${PKEXEC_UID:-}" ] && SUDO_USER=$(id -nu "$PKEXEC_UID")
[ "$(id -u)" = 0 ] && [ -n "${SUDO_USER:-}" ] || { echo "Run it as: sudo $0"; exit 1; }
cd "$(dirname "$0")/.."
build=$PWD/build
iface=${1:-eno1}
# Read as text, not run: this script has root's rights, and the file does not.
card=$(sed -n 's/^R51_MAC=\([0-9a-fA-F:]\{17\}\)$/\1/p' tools/local.conf 2>/dev/null | head -1)
[ -n "$card" ] || { echo "Put the laptop's wired card address in tools/local.conf: R51_MAC=aa:bb:cc:dd:ee:ff"; exit 1; }
full=$(ip -4 -o addr show "$iface" | awk '{print $4; exit}')
[ -n "$full" ] || { echo "No address on $iface; is the cable in?"; exit 1; }
address=${full%/*}
subnet=$(python3 -I -c 'import ipaddress, sys; print(ipaddress.ip_interface(sys.argv[1]).network)' "$full")
[ -f "$build/netboot/pxelinux.0" ] && [ -f "$build/rootfs.ext4" ] || { echo "Build first: tools/build.sh"; exit 1; }
user() { runuser -u "$SUDO_USER" -- "$@"; }
sed "s/@SERVER@/$address/" tools/pxelinux.cfg | user tee "$build/netboot/pxelinux.cfg/default" >/dev/null
[ -f "$build/netboot.qcow2" ] || (cd "$build" && user qemu-img create -q -f qcow2 -b rootfs.ext4 -F raw netboot.qcow2)

rules() {  # $1: "allow" or "delete allow"
    for port in 67 69 4011 50000:50020; do
        ufw $1 in on "$iface" proto udp from any to any port "$port" >/dev/null
    done
    ufw $1 in on "$iface" proto tcp from "$subnet" to any port 10809 >/dev/null
}
disk=
boot=
rm -f "$build/netboot.stop"
added=
arp=
stop() {
    trap - EXIT INT TERM
    [ -n "$added" ] && ip route del "$subnet" dev "$iface" metric 50 2>/dev/null
    [ -n "$arp" ] && sysctl -qw net.ipv4.conf.all.arp_ignore="$arp"
    [ -n "$boot" ] && kill "$boot" 2>/dev/null
    [ -n "$disk" ] && kill "$disk" 2>/dev/null
    rm -f "$build/netboot.stop"
    if command -v ufw >/dev/null; then rules "delete allow" || echo "Check 'ufw status' for leftover rules"; fi
    echo "Stopped."
}
trap stop EXIT
trap 'exit 130' INT TERM
command -v ufw >/dev/null && rules allow

# With the cable and Wi-Fi on the same network, the R51 must be answered over the cable: for the time
# of serving, the network is routed there first, and each port answers only for its own address.
if ip route add "$subnet" dev "$iface" src "$address" metric 50 2>/dev/null; then added=1; fi
arp=$(sysctl -n net.ipv4.conf.all.arp_ignore)
sysctl -qw net.ipv4.conf.all.arp_ignore=1

# The disk is served by the ordinary user, to this network only. Several connections are allowed:
# one left over from before a restart would otherwise keep the next boot waiting for ever.
runuser -u "$SUDO_USER" -- qemu-nbd --persistent --shared=4 --export-name=sticker --bind="$address" --port=10809 --format=qcow2 "$build/netboot.qcow2" &
disk=$!

cat <<TEXT

Serving on $iface ($address). On the R51: plug in the network cable, switch it on, press F12 and
choose the network entry (Intel Boot Agent). Keep this running while the R51 is in Linux, and shut
the R51 down before stopping it.

TEXT
dnsmasq --keep-in-foreground --conf-file=/dev/null --port=0 --user=root --log-facility=- --log-dhcp \
    --interface="$iface" --bind-interfaces \
    --dhcp-range="$address",proxy --dhcp-host="$card",set:r51 --dhcp-ignore='tag:!r51' \
    --pxe-prompt=tag:r51,"Sticker Desk",1 --pxe-service=tag:r51,x86PC,"Sticker Desk",pxelinux \
    --enable-tftp --tftp-root="$build/netboot" --tftp-port-range=50000,50020 &
boot=$!
left=43200
while [ "$left" -gt 0 ] && [ ! -e "$build/netboot.stop" ] && kill -0 "$boot" 2>/dev/null && kill -0 "$disk" 2>/dev/null; do
    sleep 2
    left=$((left - 2))
done
