#!/bin/sh
# Builds the system image with Docker. Output: rootfs.ext4, rootfs.tar.zst, vmlinuz and initrd.img in
# build/, or in another folder under it named by OUT (as in OUT=build/release).
set -eu
cd "$(dirname "$0")/.."
mkdir -p build
cp "$HOME/.ssh/id_ed25519.pub" build/authorized_keys
docker run --rm --privileged -e OUT="${OUT:-build}" -e OWNER="$(id -u):$(id -g)" -v "$PWD:/work" debian:trixie sh /work/tools/rootfs.sh
