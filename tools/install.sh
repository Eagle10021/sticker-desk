#!/bin/sh
# Installs Sticker Desk beside Windows XP. Runs as root on the laptop itself while it is booted over
# the network; tools/install-laptop.sh drives it. The steps, in order:
#
#   install.sh check               look at the disk, change nothing
#   install.sh partition           shrink XP's partition and add swap and Linux
#   install.sh unpack < system     format them and unpack the system (a tar stream)
#   install.sh boot                set up the system on its disk and the GRUB menu
#
# It expects exactly the layout of a plain XP disk: one NTFS partition starting at sector 63.
set -eu
disk=${DISK:-/dev/sda}
xp_start=63
swap_start=41945088          # XP ends just before: 20 GiB, on a 1 MiB boundary
swap_size=4194304            # 2 GiB, enough to hibernate into
root_start=$((swap_start + swap_size))
xp_size=$((swap_start - xp_start))
ntfs_bytes=21470000000       # a little less than the partition
target=/mnt/sticker

say() { printf '\n== %s\n' "$*"; }
stop() { echo "STOP: $*" >&2; exit 1; }
[ "$(id -u)" = 0 ] || stop "run as root"
findmnt -no SOURCE / | grep -q nbd || stop "this is for the network-booted system only"
[ -b "$disk" ] || stop "no disk $disk"

heads() { dd if="$1" bs=1 skip=26 count=2 2>/dev/null | od -An -tu2 | tr -d ' '; }
unused() { ! grep -qE "^$disk[0-9]* " /proc/mounts && ! grep -q "^$disk" /proc/swaps; }

check() {
    unused || stop "something on $disk is in use"
    [ "$(sfdisk -d "$disk" | grep -c "^$disk")" = 1 ] || stop "$disk does not hold exactly one partition"
    sfdisk -d "$disk" | grep -qE "^${disk}1 : start= *$xp_start, .*type=7" || stop "the first partition is not NTFS at sector $xp_start"
    [ "$(blockdev --getsz "$disk")" -gt $((root_start + 16000000)) ] || stop "the disk is too small"
    # Anything but a clean volume is left for Windows to sort out.
    ntfs-3g.probe --readwrite "${disk}1" || stop "Windows did not shut down cleanly (or is hibernated): start XP and restart it properly"
    ntfsresize --no-action --size $ntfs_bytes "${disk}1" </dev/null | tail -3
    echo "ready: XP keeps $((xp_size / 2097152)) GiB; boot sector says $(heads "${disk}1") heads"
}

case "${1:-}" in
check) check ;;
partition)
    check
    before=$(heads "${disk}1")
    label=$(sfdisk -d "$disk" | awk '/^label-id/ {print $2}')
    say "shrinking the Windows file system"
    echo y | ntfsresize --size $ntfs_bytes "${disk}1"
    say "writing the new partition table"
    # The disk's signature and XP's start stay the same, which is what Windows knows it by.
    sfdisk --no-reread --wipe never "$disk" <<TABLE
label: dos
label-id: $label

start=$xp_start, size=$xp_size, type=7, bootable
start=$swap_start, size=$swap_size, type=82
start=$root_start, type=83
TABLE
    blockdev --rereadpt "$disk" || partprobe "$disk"
    udevadm settle
    [ "$(blockdev --getsz "${disk}1")" = "$xp_size" ] || stop "the kernel does not see the new table"
    # The BIOS counts 240 heads; Windows will not start if the boot sector says otherwise.
    [ "$(heads "${disk}1")" = "$before" ] || stop "the boot sector's head count changed from $before"
    ntfsresize --info --force "${disk}1" </dev/null | grep -E "Current volume size|Space in use"
    sfdisk -l "$disk"
    ;;
unpack)
    [ "$(blockdev --getsz "${disk}1")" = "$xp_size" ] && unused || stop "partition the disk first"
    say "formatting"
    mkswap -q -L swap "${disk}2"
    mkfs.ext4 -q -F -L sticker "${disk}3"
    mkdir -p $target
    mount "${disk}3" $target
    say "unpacking the system"
    tar --numeric-owner --xattrs --xattrs-include='*' -C $target -xpf -
    sync
    df -h $target | tail -1
    ;;
boot)
    mountpoint -q $target || mount "${disk}3" $target
    root=$(blkid -s UUID -o value "${disk}3")
    swap=$(blkid -s UUID -o value "${disk}2")
    printf 'UUID=%s / ext4 defaults,noatime 0 1\nUUID=%s none swap sw 0 0\n' "$root" "$swap" > $target/etc/fstab
    mkdir -p $target/etc/initramfs-tools/conf.d
    echo "RESUME=UUID=$swap" > $target/etc/initramfs-tools/conf.d/resume
    for part in dev dev/pts proc sys run; do mountpoint -q "$target/$part" || mount --bind "/$part" "$target/$part"; done
    say "initial RAM disk"
    chroot $target update-initramfs -u
    say "GRUB menu"
    cat > $target/etc/default/grub <<'GRUB'
GRUB_DEFAULT=0
GRUB_TIMEOUT=60
GRUB_TIMEOUT_STYLE=menu
GRUB_DISTRIBUTOR="Sticker Desk"
GRUB_CMDLINE_LINUX_DEFAULT="quiet"
GRUB_CMDLINE_LINUX=""
GRUB_GFXMODE=1024x768
GRUB_GFXPAYLOAD_LINUX=keep
GRUB_DISABLE_RECOVERY=true
GRUB_DISABLE_OS_PROBER=true
GRUB_THEME=/boot/grub/themes/sticker/theme.txt
GRUB
    # The menu: Sticker Desk, its older kernels, and XP started through its own boot sector. The name
    # is shown as it is, without "GNU/Linux" after it.
    sed -i 's|OS="${GRUB_DISTRIBUTOR} GNU/Linux"|OS="${GRUB_DISTRIBUTOR}"|' $target/etc/grub.d/10_linux
    cat > $target/etc/grub.d/40_custom <<'XP'
#!/bin/sh
exec tail -n +3 $0
menuentry "Windows XP" {
    insmod part_msdos
    insmod ntfs
    set root=(hd0,msdos1)
    chainloader +1
}
XP
    chmod 755 $target/etc/grub.d/40_custom
    # An entry for firmware setup, which this old BIOS does not offer.
    chmod -x $target/etc/grub.d/30_uefi-firmware 2>/dev/null || true
    install -m 755 /tmp/grub-theme.py $target/tmp/grub-theme.py
    chroot $target python3 /tmp/grub-theme.py /usr/local/share/sticker-desk/wallpaper-estella.jpg /boot/grub/themes/sticker /home/eagle/.config/sticker-desk/config.json
    chroot $target chown -R eagle:eagle /home/eagle
    chroot $target grub-install --target=i386-pc "$disk"
    chroot $target update-grub
    grep -E "^menuentry|^\s*menuentry" $target/boot/grub/grub.cfg | cut -c1-70
    rm -f $target/tmp/grub-theme.py
    sync
    echo "installed. A password for the user: chroot $target passwd eagle"
    ;;
*) stop "say check, partition, unpack or boot" ;;
esac
