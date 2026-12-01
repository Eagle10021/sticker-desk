#!/bin/sh
# Copies the working copy of the desktop into the running virtual machine and restarts it there.
set -eu
cd "$(dirname "$0")/.."
O="-o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null -o LogLevel=ERROR"
ssh $O -p 2251 eagle@127.0.0.1 'mkdir -p dev && rm -rf dev/*'
tar -cf - --exclude=__pycache__ -C shell . -C ../assets . | ssh $O -p 2251 eagle@127.0.0.1 'tar -xf - -C dev'
# Two commands: pkill -f would otherwise match the shell that also names the program.
ssh $O -p 2251 eagle@127.0.0.1 'pkill -f "[s]desk[.]py" || true'
ssh $O -p 2251 eagle@127.0.0.1 'export DISPLAY=:0 XAUTHORITY=$(ls /tmp/serverauth.* | head -1) XDG_RUNTIME_DIR=/run/user/1000 DBUS_SESSION_BUS_ADDRESS=unix:path=/run/user/1000/bus; setsid python3 dev/sdesk.py > .sticker-desk.log 2>&1 < /dev/null &'
