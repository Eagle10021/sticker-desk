# Sticker Desk for the ThinkPad R51

> **Made with an LLM.** The desktop built for this project, with the scripts that set it up, was
> written with a large language model, Anthropic's Claude, directed and tried out on the real laptop
> by its owner. Linux itself was not: the kernel and programs are Debian's, used as they come. No
> graphics or images were generated: the pictures are official game art and fan art, credited under
> [Art and credits](#art-and-credits).

A small 32-bit Linux with a sticker-scrapbook desktop, to sit beside Windows XP on a ThinkPad R51
(2887AU1: Pentium M without PAE, 2 GB, Intel 855GM, 1024 x 768).

![The desktop on the R51](screenshots/decorated.png)

**State:** boots and runs on the R51 over the network, with nothing written to its disk. Installing
it beside XP is not done yet. "Sticker Desk" is a working name.

## What it does

- Debian 13 (i386) with Debian 12's non-PAE 6.1 kernel, since Debian 13 has no 32-bit kernel.
  Firefox ESR, LibreOffice, Geany, Git.
- Openbox and one Python/GTK 3 program for the desktop, side bars and phone-shaped pop-ups.
- Colours from the wallpaper with Google's Material You algorithm, or fixed sets.
- Cards: weather, calendar, flip clock (12 or 24 hour), to-do, note, picture, now playing.
- Washi tape, charms, shaped and patterned cards, tilt, die-cut and photo stickers, tap effects.
- Bouncy animations at about 30 frames a second on the R51, without a compositor or 3D.
- ThinkPad buttons: volume in 5% steps, mute, Access IBM and Fn+Space.

![Weather card](screenshots/weather-card.png)

## Build and try

    cp tools/local.conf.example tools/local.conf   # the laptop's wired card address and time zone
    tools/build.sh      # needs Docker; writes build/rootfs.ext4, the kernel and the boot files
    tools/vm.sh         # boots it in QEMU without PAE (ssh -p 2251 eagle@127.0.0.1)
    tools/dev.sh        # pushes desktop changes into that virtual machine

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

## Cards and decorations

Hold a card or an empty spot (or right-click) to arrange. Drag a card to move it; its three dots
resize it, tilt it (up to 15 degrees) and open its trimmings: edge, outline, pattern, washi tape and
charm. "Stickers" adds die-cut shapes or a picture, each sized and turned with one dot. Settings has
"Scrapbook" and "Simple" for all cards at once, and the click effect.

The to-do list, note and picture take any shape; the others grow in proportion, from 65% to 180%.

## Side bars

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

1. Install beside XP: back up the disk, shrink XP, add a themed GRUB menu.
2. Sleep and the remaining Fn keys.
3. Heavy web pages rendered on a home server, a Discord client, a focus mode.

## Layout

`shell/` the desktop, `overlay/` system settings, `tools/` build and boot scripts, `assets/`
pictures and font. `firmware/` (the laptop's own tables) is kept out of the repository.

## Art and credits

- *Wuthering Waves* and Cartethyia belong to **Kuro Games**. `wallpaper-spring.jpg` and
  `wallpaper-winter.jpg` are official art, only cropped and resized.
- `wallpaper-meadow@swd3e22.jpg` is fan art by **@swd3e22**.
- This is a personal, non-commercial project, not affiliated with Kuro Games, Lenovo or IBM.
- The look follows a desktop shared on TikTok by @acewalker020.
- Nunito: SIL Open Font License (`assets/Nunito-OFL.txt`).
