#!/bin/sh
# Shorter start-up on the R51 (run with sudo from this folder). Measured with systemd-analyze:
# the journal flush, Tailscale and a catch-up backup sat on the way to the login screen, and the
# initramfs held every driver plus network-boot support (31.8 MB, read from a slow disk).
set -e
cd "$(dirname "$0")"
install -D -m 644 journald-size.conf /etc/systemd/journald.conf.d/sticker-size.conf
install -D -m 644 tailscaled-boot.conf /etc/systemd/system/tailscaled.service.d/sticker-boot.conf
install -D -m 644 dpkg-db-backup-boot.conf /etc/systemd/system/dpkg-db-backup.timer.d/sticker-boot.conf
systemctl daemon-reload
systemctl restart systemd-journald
journalctl --vacuum-size=16M >/dev/null
# Only this laptop's drivers in the initramfs. nbd-client (for network-booting a trial system) adds
# every network driver to it, so it goes from an installed laptop.
K=$(uname -r)
[ -e "/boot/initrd.img-$K.most-backup" ] || cp -a "/boot/initrd.img-$K" "/boot/initrd.img-$K.most-backup"
sed -i 's/^MODULES=most/MODULES=dep/' /etc/initramfs-tools/initramfs.conf
if dpkg -s nbd-client >/dev/null 2>&1; then apt-get purge -y nbd-client; fi
update-initramfs -u -k "$K"
ls -la "/boot/initrd.img-$K"
# The Wi-Fi rules for each country: without them the kernel complains on the screen at every start
# and the Wi-Fi keeps to the most limited rules.
apt-get install -y wireless-regdb
# Kernel warnings stay in the log instead of the screen.
if ! grep -q 'loglevel=3' /etc/default/grub; then
    sed -i 's/^GRUB_CMDLINE_LINUX_DEFAULT="quiet"/GRUB_CMDLINE_LINUX_DEFAULT="quiet loglevel=3"/' /etc/default/grub
    update-grub
fi
