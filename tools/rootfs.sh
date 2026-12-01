#!/bin/sh
# Runs inside a Debian container: builds the 32-bit system into build/rootfs.ext4
# and copies out its kernel and initramfs for booting in QEMU.
set -eu
cd /work
out=${OUT:-build}
export DEBIAN_FRONTEND=noninteractive
apt-get update -qq
apt-get install -qq -y mmdebstrap e2fsprogs debian-archive-keyring pxelinux syslinux-common >/dev/null
rm -rf /tmp/root
packages=$(grep -v '^#' tools/packages.txt | tr -s ' \n' ',,' | sed 's/,$//')
# Debian 13 has no 32-bit kernel; Debian 12's non-PAE one comes from its own repositories at low priority.
mmdebstrap --architectures=i386 --variant=important --include="$packages" \
  --aptopt='Apt::Install-Recommends "false"' \
  --customize-hook='cp /etc/resolv.conf "$1/etc/resolv.conf"' \
  --setup-hook='mkdir -p "$1/etc/apt/preferences.d"; printf "Package: *\nPin: release n=bookworm\nPin-Priority: 100\n\nPackage: *\nPin: release n=bookworm-security\nPin-Priority: 100\n" > "$1/etc/apt/preferences.d/bookworm-kernel"' \
  trixie /tmp/root \
  "deb http://deb.debian.org/debian trixie main contrib non-free-firmware" \
  "deb http://deb.debian.org/debian trixie-updates main contrib non-free-firmware" \
  "deb http://security.debian.org/debian-security trixie-security main contrib non-free-firmware" \
  "deb http://deb.debian.org/debian bookworm main" \
  "deb http://security.debian.org/debian-security bookworm-security main"
# Google's colour algorithm for Material You, built for 32-bit from a source release pinned by its hash.
cp tools/requirements.txt /tmp/root/tmp/
chroot /tmp/root env PIP_ROOT_USER_ACTION=ignore python3 -m pip install -q --break-system-packages --no-deps --no-build-isolation \
  --no-cache-dir --require-hashes --no-binary :all: -r /tmp/requirements.txt
sh tools/configure.sh /tmp/root
mkdir -p "$out"
cp "$(ls /tmp/root/boot/vmlinuz-* | sort -V | tail -1)" "$out/vmlinuz"
cp "$(ls /tmp/root/boot/initrd.img-* | sort -V | tail -1)" "$out/initrd.img"
# What a network boot serves; tools/netboot.sh adds the boot settings.
mkdir -p "$out/netboot/pxelinux.cfg"
cp /usr/lib/PXELINUX/pxelinux.0 /usr/lib/syslinux/modules/bios/ldlinux.c32 "$out/netboot/"
cp "$out/vmlinuz" "$out/initrd.img" "$out/netboot/"
chmod 644 "$out/netboot/vmlinuz" "$out/netboot/initrd.img"
rm -f "$out/rootfs.ext4" "$out/netboot.qcow2" "$out/vm.qcow2"
mke2fs -q -t ext4 -L sticker -d /tmp/root "$out/rootfs.ext4" 8G
# The same system as an archive, which the installer unpacks onto the laptop's own disk.
apt-get install -qq -y zstd >/dev/null
tar --numeric-owner --xattrs --xattrs-include='*' -C /tmp/root -cf - . | zstd -q -3 -f -o "$out/rootfs.tar.zst"
du -sh /tmp/root | sed 's/^/installed size: /'
chroot /tmp/root dpkg-query -W linux-image-6\* firefox-esr libreoffice-writer openbox
chown -R "${OWNER:-0:0}" build "$out"
