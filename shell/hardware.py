"""The hardware settings: a sideways pop-up with a page for each part of the laptop."""
import os
import shutil
from pathlib import Path

from gi.repository import GLib, Gtk

import devices
import system
from look import rounded, source, sticker, text
from panels import Phone

PAGES = [("cursor", "Cursor"), ("touchpad", "TouchPad"), ("taps", "Taps"), ("trackpoint", "TrackPoint"),
         ("mouse", "Mouse"), ("keyboard", "Keyboard"), ("screen", "Screen"), ("colour", "Colour"), ("sound", "Sound"),
         ("laptop", "Laptop")]
LEFT, RIGHT = 190, 676  # the edges of a page
FIELD = 320             # where the controls start
TOP, ROW = 104, 39
LIGHT = Path("/sys/class/leds/tpacpi::thinklight")


class Hardware(Phone):
    def __init__(self, shell, page="cursor"):
        super().__init__(shell, 720, 520)
        self.page = page
        self.saved = self.settings.setdefault("hardware", {})
        self.note = ""
        self.later = {}  # changes waiting for a slider to come to rest
        self.read()
        self.try_out = Gtk.Entry(placeholder_text="Type here to try the keyboard", has_frame=False)
        self.try_out.get_style_context().add_class("sticker")
        self.try_out.set_size_request(RIGHT - LEFT - 20, 28)
        self.fixed.put(self.try_out, LEFT + 8, TOP + 7 * ROW + 6)
        self.connect("destroy", lambda *_: self.flush())

    def open(self):
        super().open()
        self.try_out.set_visible(self.page == "keyboard")

    def show_page(self, page):
        self.flush()
        self.page, self.note = page, ""
        self.try_out.set_visible(page == "keyboard")
        self.read()

    def read(self):
        """Asks the machine how things stand; drawing then needs no further questions."""
        kind = "touchpad" if self.page == "taps" else self.page
        self.found = devices.pointers()
        self.have = {}
        if kind in self.found and self.found[kind]:
            self.have = devices.properties(self.found[kind][0])
        if self.page == "sound":
            self.mixer = {name: system.run("amixer", "get", name) for name in ("Capture", "Mic", "Mic Boost (+20dB)")}
            self.level = system.volume()

    # Keeping and applying a choice.

    def keep(self, group, key, chosen):
        self.saved.setdefault(group, {})[key] = chosen
        self.settings.save(tell=False)

    def pointer(self, kind, key, chosen):
        if key == "use" and chosen == "off" and not self.another(kind):
            self.note = "That would leave no way to point. Plug in a mouse first."
            return
        self.keep(kind, key, chosen)
        for device in self.found[kind]:
            devices.put(device, devices.properties(device), key, chosen)
        self.note = ""
        self.read()

    def another(self, kind):
        """Whether some other pointing device would still work with this kind switched off."""
        for other, found in self.found.items():
            if other != kind and found and devices.value(devices.properties(found[0]), "use") in (None, "on"):
                return True
        return False

    def defaults(self, kind):
        self.saved.pop(kind, None)
        self.settings.save(tell=False)
        devices.restore(kind)
        self.note = "Back to the driver's defaults."
        self.read()

    def group(self, group, apply, key, chosen):
        self.keep(group, key, chosen)
        apply(self.saved[group])

    def soon(self, name, action):
        """Runs an action once a slider has rested for a moment: each one starts a program."""
        waiting = self.later.pop(name, None)
        if waiting:
            GLib.source_remove(waiting[0])

        def now():
            self.later.pop(name, None)
            action()
            self.forget()
            return False

        self.later[name] = (GLib.timeout_add(140, now), action)

    def flush(self):
        for name in list(self.later):
            timer, action = self.later.pop(name)
            GLib.source_remove(timer)
            action()

    # Pieces of a page.

    def label(self, ctx, c, row, words):
        text(ctx, LEFT + 6, TOP + row * ROW + 7, words, 12, c["ink"], 900, width=FIELD - LEFT - 12)

    def pick(self, ctx, c, row, words, options, chosen, press, per_line=4):
        """A labelled row of buttons; options are (value, name)."""
        self.label(ctx, c, row, words)
        count = min(per_line, max(2, len(options)))
        wide = (RIGHT - FIELD - (count - 1) * 8) / count
        for i, (key, name) in enumerate(options):
            x, y = FIELD + (i % count) * (wide + 8), TOP + (row + i // count) * ROW
            self.chip(ctx, c, x, y, wide, 28, name, lambda k=key: press(k), key == chosen, size=11)

    def switch(self, ctx, c, row, words, on, press):
        self.pick(ctx, c, row, words, ((True, "On"), (False, "Off")), on, press)

    def slider(self, ctx, c, row, words, fraction, shown, change):
        self.label(ctx, c, row, words)
        x, y, w = FIELD, TOP + row * ROW, RIGHT - FIELD - 62
        fraction = max(0.0, min(1.0, fraction))
        sticker(ctx, c, x, y, w, 28, r=12)
        rounded(ctx, x + 3, y + 3, max(22, (w - 6) * fraction), 22, 9)
        source(ctx, c["accent"])
        ctx.fill_preserve()
        source(ctx, c["ink"])
        ctx.set_line_width(1.8)
        ctx.stroke()
        text(ctx, RIGHT, y + 6, shown, 12, c["ink"], 800, "right")
        self.canvas.hit(x, y, w, 28, change, drag=True)

    def words(self, ctx, c, row, value, alpha=0.75):
        text(ctx, LEFT + 6, TOP + row * ROW + 6, value, 12, c["ink"], 700, width=RIGHT - LEFT - 12, wrap=True, alpha=alpha)

    def draw(self, ctx):
        c = self.frame(ctx, 0.92)
        self.chip(ctx, c, 34, 48, 100, 34, "‹ Desktop", lambda: self.shell.panel("settings", "Look"), size=12)
        text(ctx, LEFT, 54, "Hardware: " + dict(PAGES)[self.page], 18, c["ink"], 900)
        self.chip(ctx, c, self.w - 78, 48, 42, 34, "✕", self.shell.close_panel, size=13)
        for i, (key, name) in enumerate(PAGES):
            self.chip(ctx, c, 34, TOP - 8 + i * 39, 130, 31, name, lambda k=key: self.show_page(k), key == self.page, size=12)
        sticker(ctx, c, LEFT - 12, TOP - 10, RIGHT - LEFT + 24, self.h - TOP - 14, r=18)
        if self.page in ("touchpad", "taps", "trackpoint", "mouse"):
            kind = "touchpad" if self.page == "taps" else self.page
            if not devices.XINPUT:
                self.words(ctx, c, 0, "The xinput program is missing, so pointers cannot be set.")
                return
            if not self.found[kind]:
                self.words(ctx, c, 0, "No mouse is plugged in. Its settings appear here when one is."
                           if kind == "mouse" else "This device was not found.")
                return
            self.chip(ctx, c, self.w - 190, 48, 102, 34, "Defaults", lambda: self.defaults(kind), size=12)
        getattr(self, "page_" + self.page)(ctx, c)
        if self.note:
            text(ctx, 360, self.h - 24, self.note, 10, c["bar"], 800, "center", width=620)

    # Pointers.

    def rows(self, ctx, c, kind, wanted):
        """Draws the settings a device actually has, one row each."""
        row = 0
        names = dict(on="On", off="Off", mouse="Off with a mouse", adaptive="Speeds up", flat="Even",
                     two="Two fingers", edge="Right edge", button="Middle button", right="Right click",
                     middle="Middle click")
        for key, words, options in wanted:
            now = devices.value(self.have, key)
            if now is None:
                continue
            press = lambda chosen, k=key: self.pointer(kind, k, chosen)
            if key == "speed":
                def change(fraction, k=key):
                    chosen = round(fraction * 20 - 10) / 10
                    self.have[devices.PROPERTIES[k][0]] = [str(chosen)]
                    self.soon(k, lambda: self.pointer(kind, k, chosen))

                self.slider(ctx, c, row, words, (now + 1) / 2, f"{round(now * 10):+d}" if now else "0", change)
            elif key in ("use", "scroll", "profile", "tap_map"):
                possible = devices.offered(self.have, key)
                if key == "use":
                    possible = ("on",) + possible
                elif key == "scroll":
                    possible = possible + ("off",)
                self.pick(ctx, c, row, words, [(n, names[n]) for n in possible], now, press)
            else:
                self.pick(ctx, c, row, words, options or ((True, "On"), (False, "Off")), now, press)
            row += 1
        return row

    SCROLLING = ((False, "Normal"), (True, "Inverted"))
    HANDS = ((False, "Right-handed"), (True, "Left-handed"))

    def page_touchpad(self, ctx, c):
        self.rows(ctx, c, "touchpad", (
            ("use", "TouchPad", None), ("speed", "Pointer speed", None), ("profile", "Acceleration", None),
            ("natural", "Scroll direction", self.SCROLLING), ("scroll", "Scroll with", None),
            ("horizontal", "Sideways scrolling", None), ("left", "Buttons", self.HANDS)))

    def page_taps(self, ctx, c):
        row = self.rows(ctx, c, "touchpad", (
            ("tap", "Tap to click", None), ("tap_map", "Two-finger tap", None), ("tap_drag", "Tap and drag", None),
            ("drag_lock", "Drag lock", None), ("typing", "Ignore while typing", None)))
        self.words(ctx, c, row + 1, "Two-finger taps and scrolling need a pad that can feel two fingers. If they "
                                    "do nothing, scroll with the right edge instead.")

    def page_trackpoint(self, ctx, c):
        row = self.rows(ctx, c, "trackpoint", (
            ("use", "TrackPoint", None), ("speed", "Pointer speed", None), ("profile", "Acceleration", None),
            ("natural", "Scroll direction", self.SCROLLING), ("scroll", "Scroll with", None),
            ("lock", "Scroll button lock", None), ("middle", "Two-button middle", None),
            ("left", "Buttons", self.HANDS)))
        force = devices.trackpoint("sensitivity")
        if force is not None:
            writable = os.access(devices.trackpoint_file("sensitivity"), os.W_OK)

            def change(fraction):
                chosen = max(1, round(fraction * 255))
                if devices.set_trackpoint("sensitivity", chosen):
                    self.keep("trackpoint", "sensitivity", chosen)
                else:
                    self.note = "The system does not allow changing this yet."

            self.slider(ctx, c, row, "Sensitivity", force / 255, str(force) if writable else "locked", change)
            row += 1
        press = devices.trackpoint("press_to_select")
        if press is not None:
            def select(on):
                if devices.set_trackpoint("press_to_select", on):
                    self.keep("trackpoint", "press_to_select", int(on))
                else:
                    self.note = "The system does not allow changing this yet."

            self.switch(ctx, c, row, "Tap cap to click", bool(press), select)

    def page_mouse(self, ctx, c):
        self.rows(ctx, c, "mouse", (
            ("use", "Mouse", None), ("speed", "Pointer speed", None), ("profile", "Acceleration", None),
            ("natural", "Scroll direction", self.SCROLLING), ("left", "Buttons", self.HANDS),
            ("middle", "Two-button middle", None)))

    # Cursor.

    def cursor(self, key, chosen):
        self.keep("cursor", key, chosen)
        devices.apply_cursor(self.saved["cursor"])

    def page_cursor(self, ctx, c):
        themes = devices.cursor_themes()[:12]
        short = {name: name.replace("DMZ-", "DMZ ").replace("_", " ").title().replace("Dmz", "DMZ") for name in themes}
        now = devices.current("theme")
        self.pick(ctx, c, 0, "Pointer picture", [(n, short[n]) for n in themes], now if now in themes else "Adwaita",
                  lambda v: self.cursor("theme", v), per_line=3)
        row = max(1, -(-len(themes) // 3))
        self.pick(ctx, c, row, "Pointer size", [(n, str(n)) for n in (24, 32, 48, 64)], devices.current("size") or 24,
                  lambda v: self.cursor("size", v))
        self.pick(ctx, c, row + 1, "Double-click speed", [(250, "Fast"), (400, "Usual"), (600, "Slow"), (900, "Slowest")],
                  devices.current("double"), lambda v: self.cursor("double", v))
        self.pick(ctx, c, row + 2, "Drag starts after", [(4, "A touch"), (8, "Usual"), (16, "Further")],
                  devices.current("drag"), lambda v: self.cursor("drag", v))
        self.switch(ctx, c, row + 3, "Blinking text cursor", devices.current("blink"), lambda v: self.cursor("blink", v))
        porter = Path.home() / ".local/share/cursorport-lite/cursorport_lite.py"
        last = row + 4
        if porter.exists():
            self.chip(ctx, c, FIELD, TOP + last * ROW + 2, 230, 28, "Add a Windows cursor pack",
                      lambda: (self.shell.close_panel(), system.start(["python3", str(porter)])), size=11)
            last += 1
        if last < 10:
            self.words(ctx, c, last, "Open programs take a new pointer after they are reopened.")

    # Keyboard.

    def page_keyboard(self, ctx, c):
        k = self.saved.get("keyboard", {})
        press = lambda key: lambda v: self.group("keyboard", devices.apply_keyboard, key, v)
        self.pick(ctx, c, 0, "Layout", [("us", "US"), ("ca", "Canadian French"), ("gb", "UK")], k.get("layout", "us"),
                  press("layout"), per_line=3)
        self.pick(ctx, c, 1, "Caps Lock key", [("caps", "Caps Lock"), ("ctrl", "Ctrl"), ("escape", "Escape"), ("off", "Off")],
                  k.get("caps", "caps"), press("caps"))
        self.switch(ctx, c, 2, "Held keys repeat", k.get("repeat", True), press("repeat"))
        delay, rate = k.get("delay", 660), k.get("rate", 25)

        def sliding(key, chosen):
            self.saved.setdefault("keyboard", {})[key] = chosen
            self.soon(key, lambda: self.group("keyboard", devices.apply_keyboard, key, chosen))

        self.slider(ctx, c, 3, "Repeat delay", (delay - 150) / 850, f"{delay} ms",
                    lambda f: sliding("delay", 150 + round(f * 85) * 10))
        self.slider(ctx, c, 4, "Repeats a second", (rate - 5) / 55, str(rate), lambda f: sliding("rate", 5 + round(f * 55)))
        self.switch(ctx, c, 5, "System beep", k.get("bell", True), press("bell"))
        sticker(ctx, c, LEFT, TOP + 7 * ROW, RIGHT - LEFT, 40, c["soft"], r=12, lift=0)

    # Screen, sound and the rest.

    def page_screen(self, ctx, c):
        s = self.saved.get("screen", {})
        press = lambda key: lambda v: self.group("screen", devices.apply_screen, key, v)
        light = system.brightness()
        if light is not None:
            self.slider(ctx, c, 0, "Brightness", light, f"{round(light * 100)}%",
                        lambda f: system.set_brightness(max(0.05, f)))
        self.pick(ctx, c, 1, "Screen off after", [(5, "5 min"), (10, "10 min"), (15, "15 min"), (30, "30 min"), (0, "Never")],
                  s.get("blank"), press("blank"), per_line=5)
        self.words(ctx, c, 2, "Contrast, warmth and the rest are on the Colour page.")
        if LIGHT.exists():
            writable = os.access(LIGHT / "brightness", os.W_OK)
            on = system.read(LIGHT / "brightness") not in ("", "0")

            def thinklight(chosen):
                try:
                    (LIGHT / "brightness").write_text(system.read(LIGHT / "max_brightness") if chosen else "0")
                except OSError:
                    self.note = "Fn+PgUp still switches the ThinkLight."

            self.switch(ctx, c, 3, "ThinkLight", on, thinklight)
            if not writable:
                self.words(ctx, c, 4, "Fn+PgUp switches the ThinkLight.")
        self.words(ctx, c, 6, "Fn+Home and Fn+End also change the brightness.")

    # Colour: a table in the graphics chip for each channel, and the desktop's own pictures.
    COLOUR_ROWS = [("contrast", "Contrast", 0.0, 1.0, lambda v: f"{round(v * 100)}%"),
                   ("black", "Black level", 0.0, 0.2, lambda v: f"{round(v * 100)}%"),
                   ("gamma", "Midtones", 0.6, 1.8, lambda v: "darker" if v > 1.03 else "lighter" if v < 0.97 else "even"),
                   ("warmth", "Warmth", 0.0, 1.0, lambda v: f"{round(v * 100)}%"),
                   ("red", "Red", 0.5, 1.0, lambda v: f"{round(v * 100)}%"),
                   ("green", "Green", 0.5, 1.0, lambda v: f"{round(v * 100)}%"),
                   ("blue", "Blue", 0.5, 1.0, lambda v: f"{round(v * 100)}%"),
                   ("saturation", "Pictures", 0.5, 2.0, lambda v: f"{round(v * 100)}%")]
    PRESETS = {"Normal": dict(devices.COLOUR, saturation=1.0),
               "Vivid": dict(devices.COLOUR, contrast=0.35, black=0.03, gamma=1.1, saturation=1.3),
               # The R51's TN panel looks right from below, about 75 degrees off: darker middle, more contrast.
               "Angle": dict(devices.COLOUR, contrast=0.25, black=0.02, gamma=1.35, saturation=1.15),
               "Night": dict(devices.COLOUR, contrast=0.2, gamma=1.1, warmth=0.85, saturation=1.1)}

    def page_colour(self, ctx, c):
        s = self.saved.setdefault("screen", {})
        if isinstance(s.get("warmth"), str):
            s["warmth"] = devices.WARMTH.get(s["warmth"], 0.0)
        for row, (key, words, low, high, shown) in enumerate(self.COLOUR_ROWS):
            value = s.get(key, 1.0 if key == "saturation" else devices.COLOUR[key])

            def change(fraction, key=key, low=low, high=high):
                s[key] = round(low + (high - low) * fraction, 3)
                if key == "saturation":
                    self.soon("saturation", lambda: self.settings.save())  # the desktop redraws its pictures
                else:
                    self.soon("colour", lambda: (devices.set_colour(s), self.settings.save(tell=False)))

            self.slider(ctx, c, row, words, (value - low) / (high - low), shown(value), change)
        x = FIELD
        for name, values in self.PRESETS.items():
            def preset(values=values):
                s.update(values)
                devices.set_colour(s)
                self.settings.save()
            self.chip(ctx, c, x, TOP + 8 * ROW, 82, 28, name, preset, size=11)
            x += 88
        self.label(ctx, c, 8, "Presets")
        self.words(ctx, c, 9, "The screen cannot mix its colours, so Pictures only changes the desktop's own.", 0.6)

    def page_sound(self, ctx, c):
        level, muted = self.level
        capture, boost = self.mixer["Capture"], self.mixer["Mic Boost (+20dB)"]

        def louder(fraction):
            self.level = (fraction, False)
            self.soon("volume", lambda: self.volume(fraction))

        self.slider(ctx, c, 0, "Volume", level, f"{round(level * 100)}%", louder)
        self.switch(ctx, c, 1, "Sound", not muted, lambda on: self.mute(on == muted))
        if "%" in capture:
            record = int(capture.split("[", 1)[1].split("%", 1)[0]) / 100

            def hear(fraction):
                self.mixer["Capture"] = f"[{round(fraction * 100)}%]" + (" [off]" if "[off]" in capture else " [on]")
                self.soon("capture", lambda: self.amixer("Capture", f"{round(fraction * 100)}%"))

            self.slider(ctx, c, 2, "Recording level", record, f"{round(record * 100)}%", hear)
            self.switch(ctx, c, 3, "Recording", "[off]" not in capture,
                        lambda on: self.amixer("Capture", "cap" if on else "nocap"))
        if "[o" in boost:
            self.switch(ctx, c, 4, "Microphone boost", "[on]" in boost,
                        lambda on: self.amixer("Mic Boost (+20dB)", "on" if on else "off"))
        self.chip(ctx, c, FIELD, TOP + 6 * ROW, 170, 30, "Play a test sound",
                  lambda: system.start("speaker-test -c 2 -t sine -f 440 -l 1"), size=11)

    def volume(self, fraction):
        system.set_volume(fraction)
        self.settings["volume"] = fraction
        self.settings.save(tell=False)
        self.heard()

    def mute(self, wanted):
        if wanted:
            system.toggle_mute()
        self.heard()

    def heard(self):
        self.level = self.shell.sound = system.volume()
        self.shell.bar.canvas.queue_draw()

    def amixer(self, name, setting):
        system.run("amixer", "-q", "set", name, setting)
        self.read()

    def page_laptop(self, ctx, c):
        lines = []
        battery = Path("/sys/class/power_supply/BAT0")
        power = system.battery()
        if power:
            lines.append(("Battery", f"{power[0]}%, {system.read(battery / 'status').lower()}"))
            for now, made in (("energy_full", "energy_full_design"), ("charge_full", "charge_full_design")):
                full, new = system.read(battery / now), system.read(battery / made)
                if full.isdigit() and new.isdigit() and int(new):
                    lines.append(("Battery health", f"{round(int(full) * 100 / int(new))}% of its capacity when new"))
                    break
        speed = system.read("/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq")
        if speed.isdigit():
            governor = system.read("/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor")
            lines.append(("Processor", f"{int(speed) / 1e6:.1f} GHz now ({governor})"))
        heat = system.read("/proc/acpi/ibm/thermal").split()
        if len(heat) > 1:
            lines.append(("Temperature", f"{heat[1]} °C"))
        fan = [line.split()[-1] for line in system.read("/proc/acpi/ibm/fan").splitlines() if line.startswith("speed")]
        if fan:
            lines.append(("Fan", f"{fan[0]} turns a minute"))
        memory = dict(line.split(":", 1) for line in system.read("/proc/meminfo").splitlines())
        if "MemTotal" in memory:
            free, total = (int(memory[k].split()[0]) / 1048576 for k in ("MemAvailable", "MemTotal"))
            lines.append(("Memory", f"{free:.1f} of {total:.1f} GB free"))
        disk = shutil.disk_usage("/")
        lines.append(("Disk", f"{disk.free / 1e9:.0f} of {disk.total / 1e9:.0f} GB free"))
        lines.append(("Running for", system.uptime()))
        for row, (name, words) in enumerate(lines):
            self.label(ctx, c, row, name)
            text(ctx, FIELD, TOP + row * ROW + 7, words, 12, c["ink"], 700, width=RIGHT - FIELD)
        y = TOP + 8 * ROW + 6
        self.chip(ctx, c, FIELD, y, 170, 30, "ThinkPad buttons", lambda: self.shell.panel("settings", "Buttons"), size=11)
        self.chip(ctx, c, FIELD + 180, y, 170, 30, "Networks",
                  lambda: (self.shell.close_panel(), system.start("xfce4-terminal -T Networks -e nmtui")), size=11)
