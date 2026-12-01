#!/bin/sh
# Shows a server's shared folder (SMB) as a folder on the laptop. Run it on the laptop:
#   sh share-setup.sh //SERVER/SHARE [NAME]
# The folder is ~/NAME ("Server" if not given). It connects when first opened, so starting up is not
# held back when the server is away. The share's password is kept in a file only root can read.
set -u
share=${1:?usage: sh share-setup.sh //SERVER/SHARE [NAME]}
name=${2:-Server}
case "$share$name" in *' '*) echo "Spaces are not supported in the share or the name." >&2; exit 2 ;; esac
point=/mnt/$(printf '%s' "$name" | tr 'A-Z' 'a-z')
cred=/etc/samba-$(basename "$point").cred
stop() { stty echo; echo "That did not work." >&2; exit 1; }

sudo -v || stop
sudo sh -ec "apt-get update -q; apt-get install -y -q --no-install-recommends cifs-utils; mkdir -p '$point'" || stop
printf 'User name on the share: '; IFS= read -r user
printf 'Password for the share: '; stty -echo; IFS= read -r secret; stty echo; echo
sudo install -m 600 /dev/null "$cred" || stop
printf 'username=%s\npassword=%s\n' "$user" "$secret" | sudo tee "$cred" >/dev/null || stop
secret=
if ! grep -q " $point " /etc/fstab; then
    options="credentials=$cred,uid=$(id -u),gid=$(id -g),iocharset=utf8,soft,_netdev,nofail,noauto"
    options="$options,x-systemd.automount,x-systemd.idle-timeout=600,x-systemd.mount-timeout=30"
    sudo cp /etc/fstab "/etc/fstab.before-$(basename "$point")" || stop
    printf '%s %s cifs %s 0 0\n' "$share" "$point" "$options" | sudo tee -a /etc/fstab >/dev/null || stop
fi
sudo systemctl daemon-reload
sudo systemctl stop "$(systemd-escape -p --suffix=automount "$point")" 2>/dev/null
sudo mount "$point" || stop
sudo umount "$point" && sudo systemctl start "$(systemd-escape -p --suffix=automount "$point")" || stop
[ -e "$HOME/$name" ] || ln -s "$point" "$HOME/$name"
mkdir -p "$HOME/.config/gtk-3.0"
grep -qs "^file://$point " "$HOME/.config/gtk-3.0/bookmarks" ||
    echo "file://$point $name" >> "$HOME/.config/gtk-3.0/bookmarks"
echo "Done: ~/$name"
