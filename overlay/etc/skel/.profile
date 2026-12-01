# The desktop starts by itself on the first console.
[ -r "$HOME/.bashrc" ] && . "$HOME/.bashrc"
if [ -z "$DISPLAY" ] && [ "$(tty)" = /dev/tty1 ]; then
    exec startx > "$HOME/.xsession.log" 2>&1
fi
