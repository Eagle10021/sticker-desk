#!/bin/sh
# Run with sudo, from this folder.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
install -m 755 "$here/sticker-sleep-prepare" /usr/local/bin/sticker-sleep-prepare
install -D -m 644 "$here/sleep-release-shares.service" /etc/systemd/system/sleep-release-shares.service
install -D -m 644 "$here/pm-debug.conf" /etc/tmpfiles.d/pm-debug.conf
systemctl daemon-reload
systemctl enable sleep-release-shares.service
systemd-tmpfiles --create /etc/tmpfiles.d/pm-debug.conf
# A share that has been idle for a minute is let go, so that fewer stay connected when sleep comes.
sed -i 's/x-systemd.idle-timeout=600/x-systemd.idle-timeout=60/' /etc/fstab
echo "Sleep settings installed."
