#!/bin/sh
# Boots the built image in QEMU as a stand-in for the R51: 32-bit, no PAE, 2 GB, 1024 x 768, IDE disk.
# Changes go to build/vm.qcow2; deleting it starts from the fresh image. SSH: ssh -p 2251 eagle@127.0.0.1
set -eu
cd "$(dirname "$0")/../build"
[ -f vm.qcow2 ] || qemu-img create -q -f qcow2 -b rootfs.ext4 -F raw vm.qcow2
exec qemu-system-i386 -enable-kvm -cpu qemu32,-pae,+sse2 -smp 1 -m 2048 -name sticker-r51 \
  -kernel vmlinuz -initrd initrd.img -append "root=LABEL=sticker rw quiet video=1024x768 console=ttyS0 console=tty0" \
  -drive file=vm.qcow2,if=ide -vga none -device VGA,xres=1024,yres=768 -nic user,model=e1000,hostfwd=tcp:127.0.0.1:2251-:22 \
  -audiodev none,id=a0 -device AC97,audiodev=a0 -serial file:serial.log \
  -monitor unix:monitor.sock,server,nowait -display none "$@"
