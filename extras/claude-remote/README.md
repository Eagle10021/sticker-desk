# Claude Code from the laptop

Claude Code needs a 64-bit processor and 4 GB of memory, so it cannot run on the R51. These files run
it on a home server instead: the R51 shows the terminal, and its home folder is mounted on the server
while the window is open, so that Claude can read and edit the laptop's files. Commands run on the
server.

The server needs Claude Code (signed in) and `sshfs`; both machines need to reach each other over SSH.

**On the laptop**

    mkdir -p ~/.local/bin ~/.local/share/applications
    install -m 755 claude-remote ~/.local/bin/
    cp claude-remote.desktop ~/.local/share/applications/
    echo 'HOST=user@address' > ~/.config/claude-remote.conf
    ssh-keygen -t ed25519 -f ~/.ssh/claude_remote          # choose a passphrase

Put the server's host key in `~/.ssh/claude_known_hosts`, as one line:
`address ssh-ed25519 AAAA...`, taken from `/etc/ssh/ssh_host_ed25519_key.pub` on the server.

**On the server**

    install -m 755 claude-remote-server ~/.local/bin/

Add the laptop's public key to `~/.ssh/authorized_keys` on one line, limited to this script and, if
the laptop's address is fixed, to that address:

    from="LAPTOP-ADDRESS",restrict,pty,command="/home/USER/.local/bin/claude-remote-server" ssh-ed25519 AAAA...

Deleting that line takes the laptop's access away.

**What this gives access to.** While the window is open, the server can read and change everything in
the laptop's home folder. The key can start Claude and nothing else, but Claude can run commands on
the server as that user (it asks first, unless told otherwise).
