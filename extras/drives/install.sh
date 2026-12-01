#!/bin/sh
# Run with sudo, from this folder: hides the floppy drive that is not there, and lists the DVD drive
# in the file manager even while it holds no disc.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
install -D -m 644 "$here/blacklist-floppy.conf" /etc/modprobe.d/blacklist-floppy.conf
rmmod floppy 2>/dev/null || true
# The driver is also in the start-up image, which loads it before the rule above is read.
if command -v update-initramfs >/dev/null; then update-initramfs -u; fi
mkdir -p /media/cdrom0
grep -q ' /media/cdrom0 ' /etc/fstab || printf '%s\n' \
    '/dev/sr0 /media/cdrom0 udf,iso9660 user,noauto,ro,x-gvfs-show,x-gvfs-name=DVD%20drive 0 0' >> /etc/fstab
systemctl daemon-reload
echo "Drive settings installed."
