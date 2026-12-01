# Cursor themes installed for one user usually go to ~/.local/share/icons, which this X library does
# not search by itself. The chosen theme is loaded before the window manager starts.
export XCURSOR_PATH="$HOME/.icons:$HOME/.local/share/icons:/usr/share/icons:/usr/share/pixmaps"
[ -r "$HOME/.Xresources" ] && xrdb -merge "$HOME/.Xresources"

# A session of its own, away from the console. A password question asked on the console would
# otherwise stop every program of the desktop, leaving only the pointer moving.
exec setsid -w openbox-session
