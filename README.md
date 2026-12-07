# Sticker Desk for the ThinkPad R51

> **Made with an LLM.** The desktop built for this project, with the scripts that set it up, was
> written with a large language model, Anthropic's Claude, directed and tried out on the real laptop
> by its owner. Linux itself was not: the kernel and programs are Debian's, used as they come. No
> graphics or images were generated: the pictures are official art, and the terminal's text art was
> drawn by people, all credited under [Art and credits](#art-and-credits).

A small 32-bit Linux with a sticker-scrapbook desktop, to sit beside Windows XP on a ThinkPad R51
(2887AU1: Pentium M without PAE, 2 GB, Intel 855GM, 1024 x 768).

![Estella](assets/banner.jpg)

![Sticker Desk on the R51 with its terminal greeting](screenshots/fastfetch.png)

**State:** installed on the R51 beside Windows XP, with a themed boot menu. "Sticker Desk" is a
working name.

## The laptop

| Part | What it is |
| --- | --- |
| Model | IBM ThinkPad R51, 2887AU1 (BIOS 1VET58WW 1.16) |
| Processor | Intel Pentium M 1.7 GHz, one core, SSE2, no PAE |
| Memory | 2 GB |
| Graphics | Intel 82852/855GM, 2D acceleration only |
| Screen | 1024 x 768 |
| Storage | Hitachi HTS726060M9AT00, 60 GB IDE; Matsushita UJ-811 DVD drive |
| Network | Intel 82541GI gigabit Ethernet; Atheros AR5212 Wi-Fi (802.11a/b/g) |
| Sound | Intel ICH4 AC'97 with AD1981B |
| Disk layout | Windows XP 20 GB, swap 2 GB, Linux 34 GB |

On this machine the installed system uses about 2.9 GB of disk and about 0.4 GB of memory when idle,
and Linux starts in about 45 seconds.

![The desktop](screenshots/decorated.png)

## What it does

- Debian 13 (i386) with Debian 12's non-PAE 6.1 kernel, since Debian 13 has no 32-bit kernel.
  Firefox ESR, LibreOffice, Geany, Git.
- Openbox and one Python/GTK 3 program for the desktop, side bars and phone-shaped pop-ups.
- Colours from the wallpaper with Google's Material You algorithm, or fixed sets.
- Cards: weather, calendar, flip clock (12 or 24 hour), to-do, note, picture, now playing.
- Washi tape, charms, shaped and patterned cards, tilt, die-cut and photo stickers, tap effects.
- Bouncy animations at about 30 frames a second on the R51, without a compositor or 3D.
- Two terminals: xfce4-terminal for everyday use, and kitty, drawn in software, where `fastfetch`
  shows a real picture. On the R51 kitty opens in about 3 seconds and idles at 2% processor.
- ThinkPad buttons: volume in 5% steps, mute, Access IBM and Fn+Space.

![The six wallpapers, each with the colours taken from it](screenshots/wallpapers.png)

![Kitty's picture greeting and the taskbar](screenshots/kitty.png)

After changing the desktop's files on the laptop, `sdeskctl restart` reloads it. Starting it afresh
over SSH instead would leave it outside the local session, and network and power requests from it
would be refused.

## Build and try

    cp tools/local.conf.example tools/local.conf   # the laptop's wired card address and time zone
    tools/build.sh      # needs Docker; writes build/rootfs.ext4, the kernel and the boot files
    tools/vm.sh         # boots it in QEMU without PAE (ssh -p 2251 eagle@127.0.0.1)
    tools/dev.sh        # pushes desktop changes into that virtual machine

The wallpapers and round profile pictures are also put in `~/Pictures/Anime`.

The build adds `~/.ssh/id_ed25519.pub` to the system. Its user, `eagle`, has no password until one
is set on the machine.

### On the laptop, writing nothing to its disk

1. On the build computer, in a terminal: `sudo tools/netboot.sh`, and leave it running.
2. Network cable into the R51, power on, F12, choose the network entry (Intel Boot Agent).
3. Afterwards, shut the R51 down first, then Ctrl+C.

The script answers only the card named in `tools/local.conf`, opens the firewall while it runs and
closes it again. The disk is served from `build/netboot.qcow2`. A trial boot like this allows `sudo`
without a password over SSH (`sticker.trial`); an installed system must not use that option.
`tools/netboot-test.sh` does the same inside QEMU.

## Install beside Windows XP

**Back up the disk first.** This shrinks the Windows partition and replaces the boot record. The
script expects a plain XP disk, one NTFS partition starting at sector 63, and refuses anything else,
including a Windows that was not shut down cleanly. It has been run on one laptop, the R51 above.

    OUT=build/release tools/build.sh        # the system to install
    # network-boot the laptop as above, then:
    tools/install-laptop.sh eagle@ADDRESS

XP keeps 20 GB, 2 GB becomes swap and the rest Linux. The GRUB menu starts Sticker Desk after 60
seconds, with Windows XP as the other choice. Before restarting, set a password on the laptop:
`sudo chroot /mnt/sticker passwd eagle`. Windows checks its disk once on its first start after the
resize.

## Hardware settings

Settings has a **Hardware** page (also in the app list): cursor picture, size and click timing;
TouchPad, TrackPoint and mouse speed, acceleration, scroll direction and taps; keyboard layout and
key repeat; screen, sound and the laptop's readings. Choices are applied again at each start and
when a device is plugged in. Pointers are set through `xinput`; the TrackPoint's sensitivity and the
ThinkLight need the udev rule in `overlay/etc/udev/rules.d/`.

![The TrackPoint page on the R51](screenshots/hardware.png)

A program that needs the administrator password asks in a window (lxpolkit). The desktop also runs
in a session of its own (`setsid` in `.xinitrc`): without both, such a question went to the hidden
first console and stopped every program of the desktop, leaving only the pointer moving.

## Files

Thunar, set up on the first start (`sticker-files-setup`) to look and work much like KDE's Dolphin:
a side bar of places and devices, pink folders, a path that can be typed into, tabs (Ctrl+T), a split
view (the toolbar button or F3) and no menu bar. Dolphin itself would bring some 180 packages.

## Round corners

Without a compositor a window can only be cut to a hard-edged shape. picom's XRender backend needs
no 3D and runs on the 855GM's 2D acceleration (about 2% of the processor while the desktop moves), so
it runs all the time. The bars and pop-ups then draw their own corners with soft edges; programs'
windows are rounded by picom (`~/.config/picom/picom.conf`, radius 8, with a 4 pixel frame, since a
thinner frame is eaten away at the corners). Without picom the older shapes are used.

## Login screen, sleep and drives

Three optional fixes in `extras/`, each with an `install.sh` to run with `sudo` from its folder:

- `login-screen/` replaces signing in by itself with LightDM and its GTK greeter, dressed in the
  desktop's colours and wallpaper. Run `sticker-greeter-style > greeter.css` first, as the desktop's
  user. Without the greeter, the first console still starts the desktop after a manual login.
- `sleep-fix/` lets go of network shares just before sleeping (by then the Wi-Fi is already off, and a
  mounted share can stop the laptop from ever reaching sleep) and makes the kernel log how far each
  sleep gets.
- `drives/` hides the floppy drive that the BIOS reports but the R51 does not have, and lists the DVD
  drive in the file manager even without a disc.

## Windows cursor packs

[CursorPort Lite](https://github.com/Eagle10021/Custom-Cursors-Linux/tree/main/lite) (`sudo apt
install nodejs`, then `sh lite/install.sh` from that repository) converts a pack from a folder or
`.zip`, previews it and installs it. **Hardware → Cursor** then has a button for it.

## Arduino

The Arduino IDE (1.8.19, Debian's own, 32-bit) is not part of the built system. On the laptop:

    sudo apt install arduino
    sudo usermod -a -G dialout "$USER"     # permission to upload; then restart
    arduino --install-library "LiquidCrystal,Keypad,SevSeg,DHT11"
    arduino --board arduino:avr:mega:cpu=atmega2560 --pref update.check=false --save-prefs

The libraries and the Mega 2560 default are what its owner's course needs. On the R51 the IDE opens
in about half a minute and a small Mega sketch compiles in 20 to 30 seconds. Uploading to a board has
not been tried yet.

## Files on a home server

    sh extras/share-setup.sh //SERVER/SHARE Name

shows an SMB share as `~/Name`, also listed in the file manager's side bar. It connects when first
opened. On the R51 it is used over Tailscale, so it works away from home too.

## Claude Code

Not possible on this processor; [`extras/claude-remote`](extras/claude-remote/README.md) runs it on a
home server and opens it from the app list, with the laptop's files shared while it is open.

## See it from another computer

    tools/view.sh eagle@ADDRESS      # needs TigerVNC's vncviewer on the viewing computer

Shows the laptop's screen in a window, with its mouse and keyboard. A VNC server is started over SSH
for that one viewing, reachable only from the laptop itself, and ends when the window closes, so
nothing listens on the network the rest of the time. Sound is not carried.

## Cards and decorations

Hold a card or an empty spot (or right-click) to arrange. Drag a card to move it; its three dots
resize it, tilt it (up to 15 degrees) and open its trimmings: edge, outline, pattern, washi tape and
charm. "Stickers" adds die-cut shapes or a picture, each sized and turned with one dot. Settings has
"Scrapbook" and "Simple" for all cards at once, and the click effect.

The to-do list, note and picture take any shape; the others grow in proportion, from 65% to 180%.

## Browser

**Sticker Browser** is a small browser on WebKitGTK, with tabs, saved pages, find, downloads, a short
list of blocked advertising hosts and WebKit's sandbox. It has two profiles, each with its own cookies
and saved pages: **Direct**, and **Home server**, whose search engine (a SearXNG of your own, say) and
proxy are set from the button at the right of the toolbar. It draws in software, as the 855GM needs.

Measured on the R51's own screen, with the WebKit browser Vimb standing in for the same engine:

| | Firefox ESR | Vimb (WebKit) | NetSurf |
| --- | --- | --- | --- |
| Window opens | 17-21 s | 5-6 s | 1-2 s |
| Page title shows | 24-33 s | 6-10 s | 4-9 s |
| Memory used | 345-435 MB | 90-160 MB | 17-48 MB |
| Scrolling test | 9 frames/s | 23 frames/s | no scripts |
| 360p video, of 30 frames/s | 29 | 26 | no video |

NetSurf draws today's pages badly. Firefox stays installed for the pages that need it.

## Music

**Sticker Music** is a small player for a Navidrome or other Subsonic server: albums, artists,
playlists, search and a queue, in the desktop's colours, with the sound played by mpv. It asks for the
server and the password on first start and keeps only the salted token, in
`~/.config/sticker-music/server.json`. The desktop's "playing" card shows and controls it.

## Side bars

The right bar is also the taskbar. Pinned programs come first, then anything else with a window.
The app list scrolls with the wheel, the arrow keys or its scroll bar.
A right click there, or on a program in the app list, opens a menu: its windows and actions, pinning
and the order of the pins. A note shows while a program starts.
Marks beside an icon count its windows; the open one is tinted. A click brings a program forward,
steps through its windows or puts it away; a middle click starts it again; pointing at an icon shows
its title.

Each bar reserves its width with a strut. While a window is maximized the bars slide away; the
pointer at a screen edge brings a bar back over it. While arranging, a dot beside each bar sets its
width.

## Graphics

Current Mesa has no driver for the 855GM, and the display server deadlocked while trying it. Intel's
own X driver gives 2D acceleration (SNA) with 3D switched off. Movement stays quick because each
card and pop-up is drawn once and then only copied about.

## Buttons

Worked out from the laptop's ACPI table and `drivers/platform/x86/thinkpad_acpi.c`:

| Button | How the firmware reports it | Linux |
| --- | --- | --- |
| Fn+F3, F4, F5, F7, F8, F9, F12 | ACPI hotkey (`MHKA` = 0x09DC) | driver, as is |
| Volume down, up, mute | no event; CMOS commands 0, 1, 2 | CMOS polling; scan codes 0x14-0x16, unmapped by default |
| Access IBM | no event; a bit in CMOS memory | CMOS polling; scan 0x17, `KEY_VENDOR`, which X cannot see |
| Fn+Space | CMOS memory | scan 0x13, `KEY_ZOOM`, likewise |

`thinkpad-keys.service` puts them all in the hotkey mask and a hwdb file renames the codes. The
amplifier has only fifteen levels, so with `volume_control=1` the desktop holds it at full, steps
the system volume by 5% and restores the old level at shut-down.

Confirmed on the laptop: volume, mute, Access IBM, Fn+Space. Not yet: sleep, hibernate, the other
Fn keys.

## Left to do

1. Sleep, hibernate and the remaining Fn keys.
2. Heavy web pages rendered on a home server, a Discord client, a focus mode.

## Phone launcher

[`launcher/`](launcher) holds **Sticker Launcher**, the Android home screen in the same sticker style
(beta). Its APKs are published as `launcher-v...` releases of this repository; see the
[launcher README](launcher/README.md).

## Layout

`shell/` the desktop, `overlay/` system settings, `tools/` build and boot scripts, `extras/` things set
up on the owner's laptop only, `launcher/` the Android launcher, `assets/`
pictures and font. `firmware/` (the laptop's own tables) is kept out of the repository.

## Art and credits

Official art only, cropped and resized (Miku and Teto also set on a plain background). Nothing is
generated or redrawn.

| Wallpaper and picture | Source | Owner |
| --- | --- | --- |
| Estella (also cropped as the banner and emblem) | *Arknights: Endfield* official art | Hypergryph / GRYPHLINE |
| Rossi | *Arknights: Endfield* operator splash art, from endfield.wiki.gg | Hypergryph / GRYPHLINE |
| Phrolova | *Wuthering Waves* promotional art | Kuro Games |
| Shorekeeper | *Wuthering Waves* official art | Kuro Games |
| Hatsune Miku | Official illustration by KEI, piapro.net | Crypton Future Media |
| Kasane Teto | Synthesizer V 2 official illustration, kasaneteto.jp | TWINDRILL |

This is a personal, non-commercial project, not affiliated with any of these companies, Lenovo or IBM.

- Terminal text art, unchanged with signatures: Mihoshi from *Tenchi Muyo* by Dov Sherman, and
  others to choose from by cgmm and ejm (ascii.co.uk), Joan G. Stark (jgs), Hayley Jane Wakenshaw
  (hjw) and Marie Bird (Valkyrie) (asciiart.eu). See
  `overlay/etc/skel/.config/fastfetch/art/CREDITS.txt`.
- The look follows a desktop shared on TikTok by @acewalker020.
- Nunito: SIL Open Font License (`assets/Nunito-OFL.txt`).
