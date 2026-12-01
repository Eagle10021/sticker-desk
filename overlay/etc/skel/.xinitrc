# A session of its own, away from the console. A password question asked on the console would
# otherwise stop every program of the desktop, leaving only the pointer moving.
exec setsid -w openbox-session
