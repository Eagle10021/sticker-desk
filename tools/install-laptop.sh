#!/bin/sh
# Drives the installation from the build computer, while the laptop is booted over the network.
#
#   tools/install-laptop.sh user@address [ssh port]
#
# It installs what is in build/release (make it with: OUT=build/release tools/build.sh) and the home
# folder saved in build/keep/home.tar, if there is one. Back up the disk first.
set -eu
cd "$(dirname "$0")/.."
host=${1:?say user@address}
port=${2:-22}
options="-o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null -o BatchMode=yes -o ServerAliveInterval=15 -o LogLevel=ERROR"
on() { ssh $options -p "$port" "$host" "$@"; }
[ -s build/release/rootfs.tar.zst ] || { echo "Build first: OUT=build/release tools/build.sh"; exit 1; }

on 'cat > /tmp/install.sh' < tools/install.sh
on 'cat > /tmp/grub-theme.py' < tools/grub-theme.py
on 'sudo sh /tmp/install.sh check'
on 'sudo sh /tmp/install.sh partition'
zstd -dc build/release/rootfs.tar.zst | on 'sudo sh /tmp/install.sh unpack'
if [ -s build/keep/home.tar ]; then
    echo "== putting back the saved home folder"
    on 'sudo tar -C /mnt/sticker/home/eagle -xf -' < build/keep/home.tar
fi
on 'sudo sh /tmp/install.sh boot'
