#!/bin/sh
# Applies the project's own files and settings to a freshly installed system in $1.
set -eu
R=$1
# Copied as root: the files belong to the person who builds, who must not own them on the target.
into() { mkdir -p "$2"; tar -C "$1" --owner=0 --group=0 --exclude=__pycache__ -cf - . | tar -C "$2" --no-overwrite-dir -xf -; }
into overlay "$R"
into shell "$R/usr/local/share/sticker-desk"
into assets "$R/usr/local/share/sticker-desk"
chmod -R u=rwX,go=rX "$R/usr/local/share/sticker-desk"
echo thinkpad-r51 > "$R/etc/hostname"
printf '127.0.0.1 localhost\n127.0.1.1 thinkpad-r51\n' > "$R/etc/hosts"
echo 'en_CA.UTF-8 UTF-8' > "$R/etc/locale.gen"
chroot "$R" locale-gen >/dev/null
echo 'LANG=en_CA.UTF-8' > "$R/etc/default/locale"
zone=$(sed -n 's|^TIMEZONE=\([A-Za-z0-9_/+-]*\)$|\1|p' tools/local.conf 2>/dev/null | head -1)
ln -sf "/usr/share/zoneinfo/${zone:-Etc/UTC}" "$R/etc/localtime"
# Windows XP keeps the hardware clock in local time; both systems on the laptop must agree.
printf '0.0 0 0.0\n0\nLOCAL\n' > "$R/etc/adjtime"
# One user, without a password until one is set on the machine itself.
for g in sudo audio video plugdev netdev input dialout; do chroot "$R" getent group "$g" >/dev/null || chroot "$R" groupadd -r "$g"; done
chroot "$R" useradd -m -s /bin/bash -G sudo,audio,video,plugdev,netdev,input,dialout eagle
# The pictures, where a person would look for them.
install -d "$R/home/eagle/Pictures/Anime/pfp"
for name in Estella Rossi Phrolova Shorekeeper Miku Teto; do
    lower=$(echo "$name" | tr A-Z a-z)
    cp "assets/wallpaper-$lower.jpg" "$R/home/eagle/Pictures/Anime/$name.jpg"
    cp "overlay/etc/skel/.config/fastfetch/pictures/$lower.png" "$R/home/eagle/Pictures/Anime/pfp/$name.png"
done
install -d -m 700 "$R/home/eagle/.ssh"
if [ -f build/authorized_keys ]; then install -m 600 build/authorized_keys "$R/home/eagle/.ssh/authorized_keys"; fi
chroot "$R" chown -R eagle:eagle /home/eagle
chroot "$R" systemctl enable -q ssh NetworkManager thinkpad-keys.service netboot-keep-link.service
sh tools/trim.sh "$R"
: > "$R/etc/resolv.conf"  # NetworkManager fills it in; the builder's own is not kept
chmod 755 "$R"/usr/local/bin/*
chroot "$R" fc-cache -f >/dev/null
