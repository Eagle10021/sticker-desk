#!/bin/sh
# Builds the system image with Docker. Output: build/rootfs.ext4, vmlinuz, initrd.img.
set -eu
cd "$(dirname "$0")/.."
mkdir -p build
cp "$HOME/.ssh/id_ed25519.pub" build/authorized_keys
docker run --rm --privileged -e OWNER="$(id -u):$(id -g)" -v "$PWD:/work" debian:trixie sh /work/tools/rootfs.sh
