#!/bin/sh
# Switches off services that have nothing to do on this laptop. $1 is the root of the system being
# built; without it, the running system is changed (as root).
set -u
root=${1:-}
run() { if [ -n "$root" ]; then chroot "$root" systemctl "$@"; else systemctl "$@"; fi; }
# Network interfaces are NetworkManager's; nothing at boot needs to wait for a connection.
# Scrubbing is for logical volumes, of which there are none. Scheduled jobs all have systemd timers,
# so cron has nothing left to do. Package lists are fetched when asked for, not in the background.
# The ThinkPad's buttons are read by the desktop and by logind, which leaves acpid no events to act on.
for unit in networking.service NetworkManager-wait-online.service e2scrub_all.timer e2scrub_reap.service \
    cron.service apt-daily.timer apt-daily-upgrade.timer acpid.service acpid.socket acpid.path; do
    run disable -q "$unit" 2>/dev/null || true
done
