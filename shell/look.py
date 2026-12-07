"""Colours, settings and the sticker drawing style shared by every part of the desktop."""
import functools
import json
import math
import os
from pathlib import Path

import gi

gi.require_version("Gtk", "3.0")
gi.require_version("Gdk", "3.0")
gi.require_version("PangoCairo", "1.0")
from gi.repository import Gdk, GdkPixbuf, GLib, Gtk, Pango, PangoCairo  # noqa: E402
import cairo  # noqa: E402

import material  # noqa: E402

SHARE = Path(__file__).resolve().parent
if not (SHARE / "wallpaper-estella.jpg").exists():
    SHARE = SHARE.parent / "assets"
CONFIG = Path(GLib.get_user_config_dir()) / "sticker-desk" / "config.json"
SATURATION = 1.0  # for the desktop's pictures; the screen itself cannot mix its colours


def rgb(code):
    return tuple(int(code[i:i + 2], 16) / 255 for i in (1, 3, 5))


# paper: card fill; ink: lines and text; accent, soft, warm: tinted blocks; bar: the side bars.
PALETTES = {
    "Blossom": dict(paper="#fff5f8", ink="#3a2146", accent="#f7b9d3", soft="#e4d3f5", warm="#fddde6", bar="#33203f"),
    "Tide": dict(paper="#f4f8ff", ink="#172a55", accent="#a9c4f5", soft="#d6e4fb", warm="#c9eef2", bar="#162345"),
    "Meadow": dict(paper="#f8fbf1", ink="#23402a", accent="#bfe0a6", soft="#e1f0cf", warm="#fbeebc", bar="#1f3626"),
    "Crimson": dict(paper="#fff4f3", ink="#46141f", accent="#f1a1a8", soft="#fbd5d0", warm="#f7e0c8", bar="#3a1019"),
    "Night": dict(paper="#2a2338", ink="#f3e6ff", accent="#7b5a96", soft="#43385c", warm="#5c3f58", bar="#17121f"),
}

DEFAULTS = dict(
    palette="Wallpaper", seed=0, variant="Tonal", dark=False, motion="full", effects="hearts", wallpaper=str(SHARE / "wallpaper-estella.jpg"), name="", city="", picture="",
    widgets=dict(weather=True, calendar=True, palette=True, profile=True, clock=True, todo=True, note=True, picture=True, playing=True),
    clock24=True, layout={}, styles={}, bars={}, bar_hide=True, pins=None, stickers=None, todo=[], note="", volume=None, access="apps", zoom="quick", access_command="", hardware={},
)


# The wallpapers that come with the desktop, in the order the settings show them.
PAPERS = ["estella", "rossi", "phrolova", "shorekeeper", "miku", "teto"]


def papers():
    return [path for path in (SHARE / f"wallpaper-{name}.jpg" for name in PAPERS) if path.exists()]


class Settings(dict):
    """The saved choices; every change is written straight away and told to whoever listens."""

    def __init__(self):
        super().__init__(json.loads(json.dumps(DEFAULTS)))
        self.listeners = []
        try:
            saved = json.loads(CONFIG.read_text())
            widgets = {**self["widgets"], **saved.get("widgets", {})}
            self.update(saved)
            self["widgets"] = widgets
        except (OSError, ValueError):
            pass
        # A wallpaper that has since gone, as when the set is changed, gives way to the usual one.
        if not os.path.exists(self["wallpaper"]):
            self["wallpaper"] = DEFAULTS["wallpaper"]
        self.saturation()

    def saturation(self):
        global SATURATION
        SATURATION = float(self.get("hardware", {}).get("screen", {}).get("saturation", 1.0))

    def save(self, tell=True):
        CONFIG.parent.mkdir(parents=True, exist_ok=True)
        part = CONFIG.with_suffix(".tmp")
        part.write_text(json.dumps(self, indent=1))
        os.replace(part, CONFIG)
        self.saturation()
        if tell:
            for listener in list(self.listeners):
                listener()

    def set(self, key, value):
        self[key] = value
        self.save()

    def hour(self, when):
        """The hour as the chosen clock shows it."""
        return when.hour if self["clock24"] else when.hour % 12 or 12

    def time(self, when):
        """A time of day in words: 21:05, or 9:05 PM."""
        if self["clock24"]:
            return f"{when.hour:02d}:{when.minute:02d}"
        return f"{self.hour(when)}:{when.minute:02d} {'PM' if when.hour >= 12 else 'AM'}"

    @property
    def colours(self):
        if self["palette"] == "Wallpaper":
            found = material.colours(self["wallpaper"], self["seed"], self["variant"], self["dark"])
            if found:
                return found
        return PALETTES.get(self["palette"], PALETTES["Blossom"])

    def next_colours(self):
        """Steps through the wallpaper's own colours, then the fixed sets, and round again."""
        names = list(PALETTES)
        found = len(material.seeds(self["wallpaper"]))
        if self["palette"] == "Wallpaper" and self["seed"] + 1 < found:
            self["seed"] += 1
        elif self["palette"] == "Wallpaper":
            self["palette"] = names[0]
        elif self["palette"] in names and names.index(self["palette"]) + 1 < len(names):
            self["palette"] = names[names.index(self["palette"]) + 1]
        else:
            self["palette"], self["seed"] = "Wallpaper" if found else names[0], 0
        self.save()


def source(ctx, code, alpha=1.0):
    ctx.set_source_rgba(*rgb(code), alpha)


def rounded(ctx, x, y, w, h, r):
    r = max(0, min(r, w / 2, h / 2))
    ctx.new_sub_path()
    ctx.arc(x + w - r, y + r, r, -1.5708, 0)
    ctx.arc(x + w - r, y + h - r, r, 0, 1.5708)
    ctx.arc(x + r, y + h - r, r, 1.5708, 3.1416)
    ctx.arc(x + r, y + r, r, 3.1416, 4.7124)
    ctx.close_path()


def sticker(ctx, c, x, y, w, h, fill=None, r=14, lift=4, line=2.2):
    """An outlined, rounded block with a solid edge below it."""
    if lift:
        rounded(ctx, x, y + lift, w, h, r)
        source(ctx, c["ink"] if c["ink"] < "#888888" else c["bar"])
        ctx.fill()
    rounded(ctx, x, y, w, h, r)
    source(ctx, fill or c["paper"])
    ctx.fill_preserve()
    source(ctx, c["ink"])
    ctx.set_line_width(line)
    ctx.stroke()


def text(ctx, x, y, value, size, colour, weight=700, align="left", width=None, wrap=False, alpha=1.0):
    """Draws text with its top at y; x is the left edge, the middle or the right edge. Returns its size."""
    layout = PangoCairo.create_layout(ctx)
    font = Pango.FontDescription()
    font.set_family("Nunito")
    font.set_absolute_size(size * Pango.SCALE)
    font.set_weight(Pango.Weight(weight) if weight in (400, 500, 600, 700, 800, 900) else Pango.Weight.BOLD)
    layout.set_font_description(font)
    layout.set_text(str(value), -1)
    if width:
        layout.set_width(int(width * Pango.SCALE))
        if wrap:
            layout.set_wrap(Pango.WrapMode.WORD_CHAR)
        else:
            layout.set_ellipsize(Pango.EllipsizeMode.END)
        layout.set_alignment({"left": Pango.Alignment.LEFT, "center": Pango.Alignment.CENTER, "right": Pango.Alignment.RIGHT}[align])
    w, h = layout.get_pixel_size()
    if width:
        left = x - {"left": 0, "center": width / 2, "right": width}[align]
    else:
        left = x - {"left": 0, "center": w / 2, "right": w}[align]
    ctx.move_to(left, y)
    source(ctx, colour, alpha)
    PangoCairo.show_layout(ctx, layout)
    return w, h


_icons = {}


def icon(ctx, name, x, y, size, colour=None):
    """A themed icon; with a colour, the symbolic form painted in it."""
    matrix = ctx.get_matrix()
    grown = math.hypot(matrix.xx, matrix.yx)  # the scale, whether or not the card is also tilted
    if abs(grown - 1) > 0.04:
        ctx.save()
        ctx.translate(x, y)
        ctx.scale(1 / grown, 1 / grown)
        icon(ctx, name, 0, 0, max(8, round(size * grown)), colour)
        ctx.restore()
        return
    key = (name, size, colour)
    if key not in _icons:
        theme = Gtk.IconTheme.get_default()
        pixbuf = None
        info = None
        if isinstance(name, str):
            if name.startswith("/"):
                try:
                    pixbuf = GdkPixbuf.Pixbuf.new_from_file_at_size(name, size, size)
                except GLib.Error:
                    pass
            else:
                info = theme.lookup_icon(name, size, Gtk.IconLookupFlags.FORCE_SIZE)
        else:
            info = theme.lookup_by_gicon(name, size, Gtk.IconLookupFlags.FORCE_SIZE)
        if info:
            try:
                if colour:
                    shade = Gdk.RGBA(*rgb(colour), 1)
                    pixbuf = info.load_symbolic(shade, None, None, None)[0]
                else:
                    pixbuf = info.load_icon()
            except GLib.Error:
                pass
        _icons[key] = pixbuf
    pixbuf = _icons[key]
    if pixbuf is None:
        if size > 20:
            return icon(ctx, "application-x-executable", x, y, size, colour) if name != "application-x-executable" else None
        return None
    Gdk.cairo_set_source_pixbuf(ctx, pixbuf, x + (size - pixbuf.get_width()) / 2, y + (size - pixbuf.get_height()) / 2)
    ctx.paint()


def cover(path, width, height):
    """A picture scaled and cropped to fill the given size, favouring its upper part. Kept once made:
    loading and scaling a wallpaper takes a good part of a second on an old processor."""
    return _cover(path, width, height, os.path.getmtime(path) if os.path.exists(path) else 0, SATURATION)


@functools.lru_cache(maxsize=12)
def _cover(path, width, height, _changed, saturation=1.0):
    picture = GdkPixbuf.Pixbuf.new_from_file(path)
    scale = max(width / picture.get_width(), height / picture.get_height())
    w, h = max(width, round(picture.get_width() * scale)), max(height, round(picture.get_height() * scale))
    scaled = picture.scale_simple(w, h, GdkPixbuf.InterpType.BILINEAR)
    if abs(saturation - 1) > 0.01:
        scaled.saturate_and_pixelate(scaled, saturation, False)
    surface = cairo.ImageSurface(cairo.FORMAT_RGB24, width, height)
    ctx = cairo.Context(surface)
    Gdk.cairo_set_source_pixbuf(ctx, scaled, -(w - width) / 2, -(h - height) / 4)
    ctx.paint()
    return surface


def kept(widget, picture):
    """A copy of a drawing held by the display server, which the graphics chip can move and scale."""
    window = widget.get_window()
    if window is None:
        return picture
    copy = window.create_similar_surface(cairo.CONTENT_COLOR_ALPHA, picture.get_width(), picture.get_height())
    ctx = cairo.Context(copy)
    ctx.set_operator(cairo.OPERATOR_SOURCE)
    ctx.set_source_surface(picture, 0, 0)
    ctx.paint()
    return copy


class Canvas(Gtk.DrawingArea):
    """A drawing that answers clicks, drags and the wheel on the areas it names while drawing."""

    def __init__(self, paint):
        super().__init__()
        self.paint = paint
        self.hits = []
        self.middles, self.tips = [], []  # areas answering a middle click, and what areas are called
        self.rights = []  # areas with a menu on the right button
        self.drag = None
        self.pressed = None
        self.missed = None
        self.changed = None  # called after a click or drag, for drawings that are kept
        self.arrange = None  # takes the pointer while cards are being moved
        self.tapped = None   # told of every click, for the tap effects
        self.let_go = None
        self.add_events(Gdk.EventMask.BUTTON_PRESS_MASK | Gdk.EventMask.BUTTON_RELEASE_MASK |
                        Gdk.EventMask.POINTER_MOTION_MASK | Gdk.EventMask.SCROLL_MASK | Gdk.EventMask.SMOOTH_SCROLL_MASK)
        self.connect("draw", self._draw)
        self.connect("button-press-event", self._press)
        self.connect("button-release-event", self._release)
        self.connect("motion-notify-event", self._motion)

    def middle(self, x, y, w, h, press):
        self.middles.append((x, y, w, h, press))

    def right(self, x, y, w, h, press):
        """press is given the event, for a menu to open at the pointer."""
        self.rights.append((x, y, w, h, press))

    def tip(self, x, y, w, h, words):
        self.tips.append((x, y, w, h, words))

    def describe(self, _widget, px, py, _keyboard, tooltip):
        for x, y, w, h, words in self.tips:
            if x <= px <= x + w and y <= py <= y + h:
                tooltip.set_text(words)
                tooltip.set_tip_area(self.area(x, y, w, h))
                return True
        return False

    @staticmethod
    def area(x, y, w, h):
        box = Gdk.Rectangle()
        box.x, box.y, box.width, box.height = int(x), int(y), int(w), int(h)
        return box

    def _draw(self, _widget, ctx):
        self.middles, self.tips, self.rights = [], [], []
        self.hits = []
        self.paint(ctx)
        return False

    def hit(self, x, y, w, h, press, drag=False):
        self.hits.append((x, y, w, h, press, drag))

    def _press(self, _widget, event):
        if event.type != Gdk.EventType.BUTTON_PRESS:
            return False
        if event.button == 3:
            for x, y, w, h, press in reversed(self.rights):
                if x <= event.x <= x + w and y <= event.y <= y + h:
                    press(event)
                    return True
        if event.button == 3 and self.arrange:
            self.arrange.finish() if self.arrange.active else self.arrange.start()
            return True
        if event.button == 2:
            for x, y, w, h, press in self.middles:
                if x <= event.x <= x + w and y <= event.y <= y + h:
                    press()
                    return True
        if event.button != 1:
            return False
        if self.arrange and self.arrange.active:
            if self.arrange.press(event):
                return True
        elif self.tapped:
            self.tapped(event.x, event.y)
        for x, y, w, h, press, drag in reversed(self.hits):
            if x <= event.x <= x + w and y <= event.y <= y + h:
                self.pressed = (x, y, w, h)
                if drag == "y":
                    # Dragged downwards, as a scroll bar is. Whoever is told redraws only if needed.
                    self.pressed = None
                    self.drag = (y, h, press, True)
                    press((event.y - y) / h)
                    return True
                if drag:
                    self.drag = (x, w, press, False)
                    press((event.x - x) / w)
                else:
                    press()
                if self.changed:
                    self.changed()
                self.queue_draw()
                return True
        if self.missed:
            self.missed(event.x, event.y)
        return False

    def _release(self, _widget=None, event=None):
        self.drag = None
        if self.arrange and self.arrange.active:
            self.arrange.release()
        elif self.let_go:
            self.let_go(event)
        return False

    def _motion(self, _widget, event):
        if self.arrange and self.arrange.active:
            self.arrange.motion(event)
        elif self.drag:
            start, size, press, down = self.drag
            press(min(1, max(0, ((event.y if down else event.x) - start) / size)))
            if self.changed and not down:
                self.changed()
            self.queue_draw()
        return False
