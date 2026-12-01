#!/bin/sh
# Shows and controls a Sticker Desk laptop's screen from another computer.
# Usage: tools/view.sh [ssh options] user@address
#
# Nothing listens on the network: a VNC server is started over SSH, reachable only from the laptop
# itself, for this one viewing, and ends with it. The picture travels inside the SSH connection.
set -u
fail() {
    echo "$1" >&2
    command -v notify-send >/dev/null && notify-send "Laptop screen" "$1"
    exit 1
}
[ $# -ge 1 ] || { echo "usage: $0 [ssh options] user@address" >&2; exit 2; }
command -v vncviewer >/dev/null || fail "A VNC viewer is needed here (TigerVNC)."
port=$(python3 -c 'import socket; s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1])')
folder=$(mktemp -d) || exit 1
link=
trap '[ -n "$link" ] && kill "$link" 2>/dev/null; rm -rf "$folder"' EXIT
trap 'exit 130' INT TERM
# -once and -timeout: the server leaves when the viewer does, or if none arrives.
ssh -o BatchMode=yes -o ConnectTimeout=15 -o ExitOnForwardFailure=yes -L "127.0.0.1:$port:127.0.0.1:5951" "$@" '
    command -v x11vnc >/dev/null || { echo MISSING; exit 1; }
    pkill -u "$(id -u)" -x x11vnc && sleep 1
    exec x11vnc -display :0 -auth "$HOME/.Xauthority" -localhost -noipv6 -rfbport 5951 -once -timeout 40 \
        -nopw -repeat -norc -nolookup -quiet' > "$folder/log" 2>&1 &
link=$!
tries=0
until grep -q '^PORT=5951' "$folder/log"; do
    grep -q '^MISSING' "$folder/log" && fail "x11vnc is not installed on the laptop being viewed."
    kill -0 "$link" 2>/dev/null || fail "Could not connect: $(tail -n 1 "$folder/log")"
    tries=$((tries + 1))
    [ "$tries" -lt 150 ] || fail "The laptop did not start sharing its screen."
    sleep 0.2
done
vncviewer -SecurityTypes None -RemoteResize=0 -AlwaysCursor=1 -CursorType=Dot -CompressLevel=1 "127.0.0.1::$port"
