#!/bin/sh
# Switches the laptop from signing in by itself to a login screen (LightDM). Run with sudo, from this
# folder, after `sticker-greeter-style --json > greeter.json` (the colours, made as the desktop's user).
# The older GTK greeter stays installed as a fallback: set greeter-session in lightdm.conf to use it.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
apt-get install -y -q --no-install-recommends lightdm lightdm-gtk-greeter gir1.2-lightdm-1 python3-pil python3-gi
install -D -m 644 "$here/lightdm.conf" /etc/lightdm/lightdm.conf.d/50-sticker-desk.conf
install -D -m 644 "$here/greeter.conf" /etc/lightdm/lightdm-gtk-greeter.conf
install -D -m 644 "$here/sticker-desk.desktop" /usr/share/xsessions/sticker-desk.desktop
install -m 755 "$here/sticker-session" /usr/local/bin/sticker-session
install -m 755 "$here/sticker-greeter" /usr/local/bin/sticker-greeter
install -D -m 644 "$here/sticker-greeter.desktop" /usr/share/xgreeters/sticker-greeter.desktop
[ -f "$here/greeter.json" ] && install -m 644 "$here/greeter.json" /etc/sticker-greeter.json
install -m 755 "$here/sticker-greeter-style" /usr/local/bin/sticker-greeter-style
if [ -f "$here/greeter.css" ]; then
    home=$(getent passwd lightdm | cut -d: -f6)
    install -d -o lightdm -g lightdm "$home/.config" "$home/.config/gtk-3.0"
    install -o lightdm -g lightdm -m 644 "$here/greeter.css" "$home/.config/gtk-3.0/gtk.css"
fi
# The wallpaper, in a place the greeter's own user can read.
for picture in "$here/wallpaper.jpg" /usr/local/share/sticker-desk/wallpaper-estella.jpg "$here/../../assets/wallpaper-estella.jpg"; do
    if [ -f "$picture" ]; then
        install -D -m 644 "$picture" /usr/share/backgrounds/sticker-desk-login.jpg
        break
    fi
done
# No more signing in by itself on the first console; the login screen takes over from the next start.
rm -f /etc/systemd/system/getty@tty1.service.d/autologin.conf
systemctl daemon-reload
systemctl enable lightdm.service
echo "Login screen set up. It appears at the next start."
