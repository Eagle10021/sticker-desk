"""The pointer, cursor, keyboard and screen choices, and how they are put into effect.

Choices are kept in the desktop's settings under "hardware" and applied again at every start and
whenever a device is plugged in. Anything never chosen is left as the system has it."""
import configparser
import os
import re
import shutil
from pathlib import Path

from gi.repository import Gtk

import system

XINPUT = os.environ.get("SDESK_XINPUT") or shutil.which("xinput")

# Setting name: the libinput property behind it, and the property holding its default.
PROPERTIES = dict(
    speed=("libinput Accel Speed", "libinput Accel Speed Default"),
    profile=("libinput Accel Profile Enabled", "libinput Accel Profile Enabled Default"),
    natural=("libinput Natural Scrolling Enabled", "libinput Natural Scrolling Enabled Default"),
    left=("libinput Left Handed Enabled", "libinput Left Handed Enabled Default"),
    middle=("libinput Middle Emulation Enabled", "libinput Middle Emulation Enabled Default"),
    tap=("libinput Tapping Enabled", "libinput Tapping Enabled Default"),
    tap_map=("libinput Tapping Button Mapping Enabled", "libinput Tapping Button Mapping Default"),
    tap_drag=("libinput Tapping Drag Enabled", "libinput Tapping Drag Enabled Default"),
    drag_lock=("libinput Tapping Drag Lock Enabled", "libinput Tapping Drag Lock Enabled Default"),
    typing=("libinput Disable While Typing Enabled", "libinput Disable While Typing Enabled Default"),
    horizontal=("libinput Horizontal Scroll Enabled", None),
    scroll=("libinput Scroll Method Enabled", "libinput Scroll Method Enabled Default"),
    lock=("libinput Button Scrolling Button Lock Enabled", "libinput Button Scrolling Button Lock Enabled Default"),
    use=("libinput Send Events Mode Enabled", "libinput Send Events Mode Enabled Default"),
)
# Settings that pick one of several switches: the value, and which switch is on.
CHOICES = dict(profile=("adaptive", "flat"), tap_map=("right", "middle"), scroll=("two", "edge", "button"),
               use=("off", "mouse"))
NOTHING = dict(scroll="off", use="on")  # the value when no switch is on


def pointers():
    """The numbers of the pointing devices now present, by kind."""
    found = dict(touchpad=[], trackpoint=[], mouse=[])
    if not XINPUT:
        return found
    for line in system.run(XINPUT, "list", "--short").splitlines():
        match = re.search(r"↳ (.*?)\s+id=(\d+)\s+\[slave\s+pointer", line)
        if not match or "XTEST" in match[1]:
            continue
        name = match[1].lower()
        kind = ("trackpoint" if "trackpoint" in name else
                "touchpad" if "touchpad" in name or "synaptics" in name else "mouse")
        found[kind].append(int(match[2]))
    return found


def properties(device):
    """A device's properties by name, each as a list of words."""
    found = {}
    for line in system.run(XINPUT, "list-props", str(device)).splitlines():
        match = re.match(r"\s+(.*?) \(\d+\):\s*(.*)$", line)
        if match:
            found[match[1]] = [word.strip() for word in match[2].split(",")]
    return found


def value(have, key):
    """What a setting is on a device with these properties, or None where it has no such setting."""
    words = have.get(PROPERTIES[key][0])
    if not words or words[0].startswith("<"):
        return None
    if key == "speed":
        return float(words[0])
    if key in CHOICES:
        for name, word in zip(CHOICES[key], words):
            if word == "1":
                return name
        return NOTHING.get(key)
    return words[0] == "1"


def offered(have, key):
    """The choices a device can take for a setting that picks among several."""
    base = dict(profile="libinput Accel Profiles Available", scroll="libinput Scroll Methods Available",
                use="libinput Send Events Modes Available").get(key)
    names = CHOICES[key]
    if base in have:
        names = tuple(name for name, word in zip(names, have[base]) if word == "1")
    return names


def put(device, have, key, chosen):
    name = PROPERTIES[key][0]
    if name not in have:
        return
    if key == "speed":
        words = [f"{max(-1.0, min(1.0, chosen)):.3f}"]
    elif key in CHOICES:
        words = ["1" if choice == chosen else "0" for choice in CHOICES[key]]
        words = (words + ["0"] * 3)[:len(have[name])]
    else:
        words = ["1" if chosen else "0"]
    system.run(XINPUT, "set-prop", str(device), name, *words)


def restore(kind):
    """Returns every setting of one kind of pointer to the driver's own defaults."""
    for device in pointers()[kind]:
        have = properties(device)
        for name, default in PROPERTIES.values():
            if name in have and default in have:
                system.run(XINPUT, "set-prop", str(device), name, *have[default])


def apply_pointers(saved):
    for kind, devices in pointers().items():
        wanted = saved.get(kind, {})
        for device in devices if wanted else ():
            have = properties(device)
            for key, chosen in wanted.items():
                if key in PROPERTIES:
                    put(device, have, key, chosen)
    for key, chosen in saved.get("trackpoint", {}).items():
        if key in TRACKPOINT:
            set_trackpoint(key, chosen)


# The TrackPoint's own controls, kept by the kernel. A udev rule lets this user change them.
TRACKPOINT = ("sensitivity", "press_to_select")


def trackpoint_file(name):
    return next(iter(sorted(Path("/sys/bus/serio/devices").glob(f"*/{name}"))), None)


def trackpoint(name):
    path = trackpoint_file(name)
    text = system.read(path) if path else ""
    return int(text) if text.isdigit() else None


def set_trackpoint(name, chosen):
    path = trackpoint_file(name)
    if path:
        try:
            path.write_text(str(int(chosen)))
            return True
        except OSError:
            pass
    return False


# Keyboard.

def apply_keyboard(saved):
    if saved.get("repeat") is False:
        system.run("xset", "r", "off")
    elif {"repeat", "delay", "rate"} & set(saved):
        system.run("xset", "r", "on")
        system.run("xset", "r", "rate", str(saved.get("delay", 660)), str(saved.get("rate", 25)))
    if {"layout", "caps"} & set(saved):
        system.run("setxkbmap", "-option", "")
        command = ["setxkbmap", "-layout", saved.get("layout", "us")]
        option = dict(ctrl="ctrl:nocaps", escape="caps:escape", off="caps:none").get(saved.get("caps"))
        system.run(*command, *(["-option", option] if option else []))
    if "bell" in saved:
        system.run("xset", "b", "on" if saved["bell"] else "off")


# Screen.

# The older "Colour" choice, as an amount of warmth.
WARMTH = dict(normal=0.0, warm=0.45, warmer=0.85)
COLOUR = dict(contrast=0.0, black=0.0, gamma=1.0, warmth=0.0, red=1.0, green=1.0, blue=1.0)


def colour_curve(saved, channel, x):
    """One point of the screen's colour table, 0...1 in and out. Contrast bends the middle into an S,
    which keeps black and white where they are; black level pulls the dark end down, as a washed-out
    panel needs; gamma darkens (above 1) or lightens the middle; warmth and the channels scale."""
    import math
    s = {**COLOUR, **saved}
    if isinstance(s["warmth"], str):
        s["warmth"] = WARMTH.get(s["warmth"], 0.0)
    y = x - s["contrast"] * math.sin(2 * math.pi * x) / (2 * math.pi)
    y = max(0.0, (y - s["black"]) / (1 - s["black"])) if s["black"] < 1 else 0.0
    y = y ** s["gamma"]
    gain = {"red": s["red"], "green": s["green"] * (1 - 0.16 * s["warmth"]), "blue": s["blue"] * (1 - 0.36 * s["warmth"])}
    return max(0.0, min(1.0, y * gain[channel]))


def set_colour(saved):
    """Writes the colour table into the graphics chip through XRandR (xrandr --gamma has only a power
    curve per channel). Returns False if it could not."""
    import ctypes
    from ctypes import POINTER, Structure, c_int, c_ulong, c_ushort, c_void_p

    class Gamma(Structure):
        _fields_ = [("size", c_int), ("red", POINTER(c_ushort)), ("green", POINTER(c_ushort)), ("blue", POINTER(c_ushort))]

    class Resources(Structure):
        _fields_ = [("timestamp", c_ulong), ("config_timestamp", c_ulong), ("ncrtc", c_int), ("crtcs", POINTER(c_ulong)),
                    ("noutput", c_int), ("outputs", POINTER(c_ulong)), ("nmode", c_int), ("modes", c_void_p)]

    try:
        x11, xrr = ctypes.CDLL("libX11.so.6"), ctypes.CDLL("libXrandr.so.2")
    except OSError:
        return False
    x11.XOpenDisplay.restype = c_void_p
    x11.XOpenDisplay.argtypes = [ctypes.c_char_p]
    x11.XDefaultRootWindow.restype = c_ulong
    x11.XDefaultRootWindow.argtypes = [c_void_p]
    xrr.XRRGetScreenResourcesCurrent.restype = POINTER(Resources)
    xrr.XRRGetScreenResourcesCurrent.argtypes = [c_void_p, c_ulong]
    xrr.XRRGetCrtcGammaSize.argtypes = [c_void_p, c_ulong]
    xrr.XRRAllocGamma.restype = POINTER(Gamma)
    xrr.XRRAllocGamma.argtypes = [c_int]
    xrr.XRRSetCrtcGamma.argtypes = [c_void_p, c_ulong, POINTER(Gamma)]
    xrr.XRRFreeGamma.argtypes = [POINTER(Gamma)]
    xrr.XRRFreeScreenResources.argtypes = [POINTER(Resources)]
    display = x11.XOpenDisplay(None)
    if not display:
        return False
    try:
        found = xrr.XRRGetScreenResourcesCurrent(display, x11.XDefaultRootWindow(display))
        if not found:
            return False
        for i in range(found.contents.ncrtc):
            crtc = found.contents.crtcs[i]
            size = xrr.XRRGetCrtcGammaSize(display, crtc)
            if size < 2:
                continue
            table = xrr.XRRAllocGamma(size)
            for channel in ("red", "green", "blue"):
                values = getattr(table.contents, channel)
                for n in range(size):
                    values[n] = round(colour_curve(saved, channel, n / (size - 1)) * 65535)
            xrr.XRRSetCrtcGamma(display, crtc, table)
            xrr.XRRFreeGamma(table)
        xrr.XRRFreeScreenResources(found)
        x11.XFlush(display)
        return True
    finally:
        x11.XCloseDisplay(display)


def output():
    match = re.search(r"^(\S+) connected", system.run("xrandr", "--current"), re.M)
    return match[1] if match else None


def apply_screen(saved):
    if "blank" in saved:
        seconds = str(saved["blank"] * 60)
        if saved["blank"]:
            system.run("xset", "s", seconds, seconds)
            system.run("xset", "+dpms")
            system.run("xset", "dpms", seconds, seconds, seconds)
        else:
            system.run("xset", "s", "off")
            system.run("xset", "-dpms")
    if any(key in saved for key in COLOUR):
        set_colour(saved)


# The cursor, and how programs treat clicks.

GTK_KEYS = dict(theme="gtk-cursor-theme-name", size="gtk-cursor-theme-size", double="gtk-double-click-time",
                drag="gtk-dnd-drag-threshold", blink="gtk-cursor-blink")


def cursor_themes():
    found = set()
    for folder in (Path.home() / ".icons", Path.home() / ".local/share/icons", Path("/usr/share/icons")):
        found.update(path.parent.name for path in folder.glob("*/cursors"))
    found.discard("default")
    return sorted(found, key=str.lower)


def current(key):
    """A cursor or click setting as the desktop's own windows now have it."""
    return Gtk.Settings.get_default().get_property(GTK_KEYS[key])


def apply_cursor(saved):
    if not saved:
        return
    for key, chosen in saved.items():
        Gtk.Settings.get_default().set_property(GTK_KEYS[key], chosen)
    # Programs started from now on read these.
    path = Path.home() / ".config/gtk-3.0/settings.ini"
    ini = configparser.ConfigParser(interpolation=None)
    ini.optionxform = str
    ini.read(path)
    if not ini.has_section("Settings"):
        ini.add_section("Settings")
    for key, chosen in saved.items():
        ini.set("Settings", GTK_KEYS[key], str(int(chosen)) if isinstance(chosen, bool) else str(chosen))
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w") as file:
        ini.write(file, space_around_delimiters=False)
    if not {"theme", "size"} & set(saved):
        return
    theme, size = saved.get("theme") or current("theme") or "Adwaita", saved.get("size") or current("size") or 24
    os.environ["XCURSOR_THEME"], os.environ["XCURSOR_SIZE"] = theme, str(size)
    resources = Path.home() / ".Xresources"
    kept = [line for line in system.read(resources).splitlines() if not line.startswith("Xcursor.")]
    resources.write_text("\n".join(kept + [f"Xcursor.theme: {theme}", f"Xcursor.size: {size}"]) + "\n")
    system.run("xrdb", "-merge", str(resources))
    default = Path.home() / ".icons/default/index.theme"
    default.parent.mkdir(parents=True, exist_ok=True)
    default.write_text(f"[Icon Theme]\nInherits={theme}\n")
    system.run("xsetroot", "-cursor_name", "left_ptr")
    system.run("openbox", "--reconfigure")


def apply_all(saved):
    apply_cursor(saved.get("cursor", {}))
    apply_keyboard(saved.get("keyboard", {}))
    apply_screen(saved.get("screen", {}))
    apply_pointers(saved)
