#!/bin/sh
# Tries the network boot in QEMU: its own boot server hands out pxelinux, and the disk comes over NBD.
set -eu
cd "$(dirname "$0")/../build"
rm -rf netboot-test netboot-test.qcow2
cp -r netboot netboot-test
sed 's/@SERVER@/10.0.2.2/; s/ip=dhcp/ip=dhcp console=ttyS0 console=tty0/' ../tools/pxelinux.cfg > netboot-test/pxelinux.cfg/default
qemu-img create -q -f qcow2 -b rootfs.ext4 -F raw netboot-test.qcow2
qemu-nbd --shared=4 --export-name=sticker --bind=127.0.0.1 --port=10809 --format=qcow2 netboot-test.qcow2 &
trap 'kill $! 2>/dev/null' EXIT
qemu-system-i386 -enable-kvm -cpu qemu32,-pae,+sse2 -m 2048 -boot n -vga none -device VGA,xres=1024,yres=768 \
  -nic user,model=e1000,tftp=netboot-test,bootfile=pxelinux.0,hostfwd=tcp:127.0.0.1:2251-:22 \
  -serial file:serial.log -monitor unix:monitor.sock,server,nowait -display none "$@"
