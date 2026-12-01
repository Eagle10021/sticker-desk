"""The side bar, the dock, the phone-shaped pop-ups and the volume and brightness meter."""
import datetime as dt
import math
from pathlib import Path

import cairo
from gi.repository import Gdk, GdkPixbuf, Gio, GLib, Gtk

import anim
import decor
import material
import system
from look import PALETTES, Canvas, cover, icon, kept, papers, rounded, source, sticker, text


def screen_size():
    screen = Gdk.Screen.get_default()
    return screen.get_width(), screen.get_height()


def see_through(window):
    """Gives a window an alpha channel, if a compositor is running, so that it can draw its own round
    corners with soft, anti-aliased edges. Returns whether it did.

    Without a compositor a window can only be cut to a shape with hard edges, or stay rectangular with
    its rounded corners blended over a copy of what lies behind (below). The R51's graphics chip has no
    3D, but the compositor needs none: picom's XRender backend runs on the chip's 2D acceleration."""
    screen = window.get_screen()
    visual = screen.get_rgba_visual()
    if visual is None or not screen.is_composited():
        return False
    window.set_visual(visual)
    window.set_app_paintable(True)
    window.get_style_context().add_class("bare")
    return True


def clear(ctx):
    """Empties a see-through window's drawing, so that only what is then painted shows."""
    ctx.save()
    ctx.set_operator(cairo.OPERATOR_SOURCE)
    ctx.set_source_rgba(0, 0, 0, 0)
    ctx.paint()
    ctx.restore()


# Without a compositor the windows stay rectangular, and their rounded corners are blended over a
# copy of what lies behind them.
def behind(widget, x, top, width, height, corner):
    """The two columns of the screen that a rounded window's corners will pass over."""
    root = Gdk.get_default_root_window()
    picture = cairo.ImageSurface(cairo.FORMAT_RGB24, width, height)
    ctx = cairo.Context(picture)
    for left in (0, width - corner):
        grabbed = Gdk.pixbuf_get_from_window(root, x + left, top, corner, height)
        if grabbed:
            Gdk.cairo_set_source_pixbuf(ctx, grabbed, left, 0)
            ctx.rectangle(left, 0, corner, height)
            ctx.fill()
    return kept(widget, picture)


def corners(ctx, picture, offset, width, height, corner):
    """Paints what lies behind into the four corners; offset is the picture's top within the window."""
    ctx.save()
    for x in (0, width - corner):
        for y in (0, height - corner):
            ctx.rectangle(x, y, corner, corner)
    ctx.set_source_surface(picture, 0, offset)
    ctx.fill()
    ctx.restore()


BAR_USUAL = dict(left=38, right=44)  # the widths the bars' contents are drawn for
BAR_WIDTHS = (28, 64)
BAR_GAP = 6


class Strip(Gtk.Window):
    """A slim rounded bar down one side of the screen. It reserves its room on the screen with a
    strut, which it gives up while hidden, so that a maximized window then has the whole width."""

    def __init__(self, shell, side, paint):
        super().__init__(title="Sticker bar")
        self.shell, self.side, self.paint = shell, side, paint
        self.usual = BAR_USUAL[side]
        self.set_type_hint(Gdk.WindowTypeHint.DOCK)
        self.set_decorated(False)
        self.alpha = see_through(self)
        self.size = (self.usual, 100)  # as the contents see it, before scaling
        self.x = 0
        self.tucked, self.peeking = False, False
        self.over = None  # what a bar brought out over a window covers
        self.place = None  # where the workspace mark is, between two numbers while it glides
        self.hop = (None, 1.0)
        self.canvas = Canvas(self.draw)
        self.canvas.set_has_tooltip(True)
        self.canvas.connect("query-tooltip", self.canvas.describe)
        self.add(self.canvas)
        self.shaped = None
        self.connect("size-allocate", lambda *_: self.shape())
        self.fit()
        self.show_all()
        self.reserve()
        self.shape()

    def width(self):
        return max(BAR_WIDTHS[0], min(BAR_WIDTHS[1], self.shell.settings["bars"].get(self.side, self.usual)))

    def home(self):
        return BAR_GAP if self.side == "left" else screen_size()[0] - BAR_GAP - self.width()

    def away(self):
        return -self.width() - 2 if self.side == "left" else screen_size()[0] + 2

    def fit(self):
        """Takes the chosen width."""
        width, tall = self.width(), screen_size()[1] - 16
        self.canvas.set_size_request(width, tall)
        self.set_size_request(width, tall)
        self.resize(width, tall)
        self.x = self.away() if self.tucked and not self.peeking else self.home()
        self.move(self.x, 8)
        self.canvas.queue_draw()

    def shape(self):
        """Cuts the window to the bar's rounded ends. Without this the corners, which are painted as a
        copy of the wallpaper, show as square patches wherever a window lies beneath the bar. The cut is
        a pixel inside the soft edge, so no light fringe is left; the ends are a little less smooth."""
        if not self.get_realized() or self.alpha:
            return
        width, tall = self.width(), self.get_allocated_height()
        if self.shaped == (width, tall) or tall < width:
            return
        self.shaped = (width, tall)
        radius = width / 2
        region = cairo.Region()
        for y in range(tall):
            if y < radius:
                beyond = radius - (y + 0.5)
            elif y >= tall - radius:
                beyond = (y + 0.5) - (tall - radius)
            else:
                beyond = 0
            if beyond > 0:
                half = math.sqrt(max(0.0, radius * radius - beyond * beyond))
                left, right = math.ceil(radius - half + 0.6), math.floor(radius + half - 0.6)
            else:
                left, right = 0, width
            if right > left:
                region.union(cairo.RectangleInt(left, y, right - left, 1))
        self.shape_combine_region(region)

    def reserve(self):
        """Tells the window manager how much room to keep free for this bar."""
        window = self.get_window()
        if window is None:
            return
        ident = str(window.get_xid())
        if self.tucked:
            system.start(["xprop", "-id", ident, "-remove", "_NET_WM_STRUT_PARTIAL"])
            return
        room, tall = BAR_GAP + self.width() + 4, screen_size()[1] - 1
        values = [room, 0, 0, 0, 0, tall, 0, 0, 0, 0, 0, 0] if self.side == "left" else [0, room, 0, 0, 0, 0, 0, tall, 0, 0, 0, 0]
        system.start(["xprop", "-id", ident, "-f", "_NET_WM_STRUT_PARTIAL", "32c", "-set", "_NET_WM_STRUT_PARTIAL",
                      ",".join(map(str, values))])

    def slide(self, to):
        start = self.x

        def update(t):
            self.x = round(start + (to - start) * anim.back(t))
            self.move(self.x, 8)
            self.canvas.queue_draw()

        anim.run(("bar", self.side), 260, update)

    def tuck(self, hidden):
        if hidden != self.tucked:
            self.tucked, self.peeking = hidden, False
            self.reserve()
            self.slide(self.away() if hidden else self.home())

    def peek(self, shown):
        """Shows a hidden bar over the window for a while, without moving the window."""
        if self.tucked and shown != self.peeking:
            self.peeking = shown
            if shown and not self.alpha:
                width, tall = self.width(), screen_size()[1] - 16
                self.over = behind(self.canvas, self.home(), 8, width, tall, width)
            self.slide(self.home() if shown else self.away())

    def draw(self, ctx):
        c = self.shell.settings.colours
        width, tall = self.width(), self.canvas.get_allocated_height()
        # What lies behind the bar, then the rounded bar itself.
        desk = self.shell.desk
        if self.alpha:
            clear(ctx)
        else:
            if self.tucked and self.over:
                ctx.set_source_surface(self.over, self.home() - self.x, 0)
            elif desk.back:
                ctx.set_source_surface(desk.kept_back or desk.back, -self.x, -8)
            else:
                source(ctx, c["soft"])
            ctx.paint()
        rounded(ctx, 0, 0, width, tall, width / 2)
        source(ctx, c["bar"])
        ctx.fill()
        # The contents are laid out for the usual width and enlarged or shrunk as a whole.
        scale = width / self.usual
        self.size = (self.usual, tall / scale)
        ctx.save()
        ctx.scale(scale, scale)
        self.paint(self, ctx, c)
        ctx.restore()
        self.canvas.hits = [(x * scale, y * scale, w * scale, h * scale, press, drag)
                            for x, y, w, h, press, drag in self.canvas.hits]
        self.canvas.middles = [(x * scale, y * scale, w * scale, h * scale, press) for x, y, w, h, press in self.canvas.middles]
        self.canvas.tips = [(x * scale, y * scale, w * scale, h * scale, words) for x, y, w, h, words in self.canvas.tips]
        self.canvas.rights = [(x * scale, y * scale, w * scale, h * scale, press) for x, y, w, h, press in self.canvas.rights]

    def glide(self, to):
        start = self.place if self.place is not None else to

        def update(t):
            self.place = start + (to - start) * anim.back(t)
            self.canvas.queue_draw()

        anim.run("workspace", 300, update)

    def bounce(self, index):
        def update(t):
            self.hop = (index, t)
            self.canvas.queue_draw()

        anim.run("hop", 900, update)

    def round(self, ctx, c, y, symbol, press, fill=None, size=18):
        x = (self.size[0] - 30) / 2
        rounded(ctx, x, y, 30, 30, 15)
        source(ctx, fill or c["paper"], 1 if fill else 0.12)
        ctx.fill()
        light = "#fff3fa"
        icon(ctx, symbol, x + (30 - size) / 2, y + (30 - size) / 2, size, c["bar"] if fill else light)
        self.canvas.hit(x, y, 30, 30, press)


def left_bar(bar, ctx, c):
    width, tall = bar.size
    bar.round(ctx, c, 6, "emblem-favorite-symbolic", lambda: bar.shell.panel("apps"), c["accent"])
    current, count = bar.shell.workspace()
    y = tall / 2 - count * 11
    at = bar.place if bar.place is not None else current
    for i in range(count):
        near = max(0.0, 1 - abs(i - at))
        height = 9 + 13 * near
        rounded(ctx, width / 2 - 4.5, y, 9, height, 4.5)
        source(ctx, c["accent"] if near > 0.5 else "#ffffff", 1 if near > 0.5 else 0.35)
        ctx.fill()
        bar.canvas.hit(4, y - 3, width - 8, height + 6, lambda i=i: bar.shell.go(i))
        y += height + 9
    now = dt.datetime.now()
    hours = bar.shell.settings.hour(now)
    text(ctx, width / 2, tall - 188, f"{hours:02d}", 15, "#fff3fa", 900, "center")
    text(ctx, width / 2, tall - 170, now.strftime("%M"), 15, c["accent"], 900, "center")
    if not bar.shell.settings["clock24"]:
        text(ctx, width / 2, tall - 154, "PM" if now.hour >= 12 else "AM", 8.5, "#fff3fa", 800, "center")
    radio, network = bar.shell.network
    bar.round(ctx, c, tall - 142, "network-wireless-signal-excellent-symbolic" if network else
              "network-wireless-offline-symbolic", lambda: bar.shell.panel("quick"), size=16)
    level, muted = bar.shell.sound
    bar.round(ctx, c, tall - 108, "audio-volume-muted-symbolic" if muted else "audio-volume-high-symbolic",
              lambda: bar.shell.panel("quick"), size=16)
    power = system.battery()
    if power:
        icon(ctx, "battery-good-charging-symbolic" if power[1] else "battery-good-symbolic", width / 2 - 8, tall - 70, 16, "#fff3fa")
        text(ctx, width / 2, tall - 52, f"{power[0]}%", 10, "#fff3fa", 800, "center")
    bar.round(ctx, c, tall - 36, "view-more-symbolic", lambda: bar.shell.panel("quick"))


def right_dock(bar, ctx, c):
    """The taskbar: all apps, the pinned ones, a line, then anything else that is open."""
    width, tall = bar.size
    pinned, others = bar.shell.tasks.entries()
    entries = pinned + others
    line = 14 if others else 0
    room = tall - 84  # the two buttons at the bottom
    step = min(44, (room - line - 12) / (len(entries) + 1))
    total = (len(entries) + 1) * step + line
    top = max(10, min((tall - total) / 2 - 20, room - total))
    size = min(30, step - 8)
    active = bar.shell.screen.get_active_window() if bar.shell.screen else None
    bar.round(ctx, c, top, "system-search-symbolic", lambda: bar.shell.panel("apps"))
    bar.canvas.tip(2, top - 4, width - 4, step - 4, "All apps")
    for i, entry in enumerate(entries):
        y = top + (i + 1) * step + (line if i >= len(pinned) else 0)
        if others and i == len(pinned):
            rounded(ctx, width / 2 - 10, y - line / 2 - 5, 20, 3, 1.5)
            source(ctx, "#ffffff", 0.35)
            ctx.fill()
        focused = active is not None and active in entry.windows
        if focused:
            rounded(ctx, 3, y - 5, width - 6, size + 10, 12)
            source(ctx, c["accent"], 0.4)
            ctx.fill()
        index, t = bar.hop
        lift = abs(math.sin(t * math.pi * 3)) * 9 * (1 - t) if index == entry.id and anim.motion == "full" else 0
        away = entry.windows and all(w.is_minimized() for w in entry.windows)
        ctx.push_group()
        if isinstance(entry.symbol, GdkPixbuf.Pixbuf):
            picture = entry.symbol.scale_simple(int(size), int(size), GdkPixbuf.InterpType.BILINEAR)
            Gdk.cairo_set_source_pixbuf(ctx, picture, width / 2 - size / 2, y - lift)
            ctx.paint()
        else:
            icon(ctx, entry.symbol or "application-x-executable", width / 2 - size / 2, y - lift, int(size))
        ctx.pop_group_to_source()
        ctx.paint_with_alpha(0.45 if away else 1.0)
        # A mark for each open window, up to three, along the screen's edge.
        marks = min(3, len(entry.windows))
        long = 12 if focused and marks == 1 else 5
        high = marks * long + (marks - 1) * 3
        for k in range(marks):
            rounded(ctx, width - 5, y + size / 2 - high / 2 + k * (long + 3), 3.5, long, 1.75)
            source(ctx, c["accent"] if focused else "#ffffff", 1.0 if focused else 0.7)
            ctx.fill()
        title = entry.windows[0].get_name() if len(entry.windows) == 1 else entry.name
        if len(entry.windows) > 1:
            title = f"{entry.name}: {len(entry.windows)} windows"
        area = (2, y - 4, width - 4, step - 4)
        bar.canvas.tip(*area, title)
        bar.canvas.right(*area, lambda event, e=entry: bar.shell.tasks.menu(e, event))
        if entry.windows:
            bar.canvas.hit(*area, lambda e=entry: bar.shell.tasks.press(e))
            bar.canvas.middle(*area, lambda e=entry: bar.shell.tasks.another(e))
        else:
            bar.canvas.hit(*area, lambda e=entry: bar.shell.launch(e.app))
    bar.round(ctx, c, tall - 74, "preferences-system-symbolic", lambda: bar.shell.panel("settings", "Look"))
    bar.round(ctx, c, tall - 38, "system-shutdown-symbolic", lambda: bar.shell.panel("quick"), c["accent"], 16)


class Phone(Gtk.Window):
    """A pop-up shaped like a phone that slides up from the bottom edge."""

    def __init__(self, shell, width, height):
        super().__init__(title="Sticker panel")
        self.shell, self.settings = shell, shell.settings
        self.w, self.h = width, height
        wide, tall = screen_size()
        self.x, self.rest = (wide - width) // 2, tall - height - 14
        self.set_decorated(False)
        self.set_type_hint(Gdk.WindowTypeHint.UTILITY)
        self.alpha = see_through(self)
        self.set_keep_above(True)
        self.set_skip_taskbar_hint(True)
        self.set_default_size(width, height)
        self.fixed = Gtk.Fixed()
        self.canvas = Canvas(self.show_drawing)
        self.canvas.changed = self.forget
        self.drawing = None  # the panel as drawn once: whole, without its buttons, and where they are
        self.canvas.set_size_request(width, height)
        self.fixed.put(self.canvas, 0, 0)
        self.add(self.fixed)
        self.back = None
        try:
            self.back = cover(self.settings["wallpaper"], width - 20, height - 20)
        except GLib.Error:
            pass
        self.connect("key-press-event", self.key)
        self.connect("focus-out-event", self.left)
        self.born = GLib.get_monotonic_time()
        self.arrived, self.leaving, self.bare = 1.0, False, False
        self.squishing = 1.0
        self.canvas.connect("button-press-event", lambda *_: self.squish())
        self.behind, self.top, self.y = None, 0, tall
        self.bursts = anim.Burst(self.canvas, self.settings, ("panel", id(self)))
        self.canvas.tapped = lambda x, y: self.bursts.at(x, y, self.settings["effects"])
        self.move(self.x, tall)

    def open(self):
        self.arrived = 0.0 if anim.motion != "off" else 1.0
        self.realize()
        tall = screen_size()[1]
        self.top = max(0, self.rest - 90)  # the spring carries the panel a little above its resting place
        self.behind = None if self.alpha else behind(self.canvas, self.x, self.top, self.w, tall - self.top, 36)
        self.make_drawing()
        self.show_all()
        self.present()
        anim.run(("slide", id(self)), 330, lambda t: self.slide(round(tall + (self.rest - tall) * anim.back(t))))

        def appear(t):
            self.arrived = t
            self.canvas.queue_draw()

        anim.run(("appear", id(self)), 480, appear, delay=200)

    def leave(self):
        """Slides away and is then gone."""
        self.leaving = True
        tall, start = screen_size()[1], self.y
        anim.run(("slide", id(self)), 170, lambda t: self.slide(round(start + (tall - start) * t * t)), self.destroy)

    def slide(self, y):
        self.y = y
        self.move(self.x, y)
        self.canvas.queue_draw()

    def squish(self):
        def update(t):
            self.squishing = t
            self.canvas.queue_draw()

        if self.canvas.pressed:
            anim.run(("squish", id(self)), 220, update)
        return False

    def popping(self, ctx, x, y, w, h):
        """Notes where a button is, so that it can arrive in its turn and squish when pressed.
        False while the panel is being drawn without its buttons."""
        self.items.append((x, y, w, h))
        ctx.save()
        return not self.bare

    def forget(self):
        """Something on the panel has changed: it is drawn afresh at the next frame."""
        self.drawing = None
        self.canvas.queue_draw()

    def make_drawing(self):
        """Draws the panel once with its buttons and once without. Movement afterwards only copies
        pieces of these about."""
        surfaces = []
        outer = self.canvas.hits
        for bare in (False, True):
            surface = cairo.ImageSurface(cairo.FORMAT_ARGB32, self.w, self.h)
            self.items, self.bare, self.canvas.hits, self.canvas.rights = [], bare, [], []
            self.draw(cairo.Context(surface))
            surfaces.append(kept(self.canvas, surface))
        self.drawing = (*surfaces, self.items, self.canvas.hits, self.canvas.rights)
        self.canvas.hits = outer

    def show_drawing(self, ctx):
        if self.drawing is None:
            self.make_drawing()
        whole, bare, items, hits, rights = self.drawing
        self.canvas.hits, self.canvas.rights = list(hits), list(rights)
        if self.alpha:
            clear(ctx)
        elif self.behind:
            corners(ctx, self.behind, self.top - self.y, self.w, self.h, 36)
        pressed = self.canvas.pressed if self.squishing < 1 else None
        if self.arrived >= 1 and pressed is None:
            ctx.set_source_surface(whole, 0, 0)
            ctx.paint()
            self.bursts.paint(ctx, self.settings.colours, source)
            return
        ctx.set_source_surface(bare, 0, 0)
        ctx.paint()
        for order, (x, y, w, h) in enumerate(items):
            t = max(0.0, min(1.0, self.arrived * 1.8 - order * 0.045))
            if t <= 0:
                continue
            scale = 1.0 if t >= 1 else 0.4 + 0.6 * anim.back(t)
            if pressed == (x, y, w, h):
                scale *= 0.88 + 0.12 * anim.back(self.squishing)
            ctx.save()
            ctx.translate(x + w / 2, y + h / 2)
            ctx.scale(max(0.01, scale), max(0.01, scale))
            ctx.translate(-(x + w / 2), -(y + h / 2))
            ctx.rectangle(x - 2, y - 2, w + 4, h + 7)
            ctx.set_source_surface(whole, 0, 0)
            if scale != 1:
                ctx.get_source().set_filter(cairo.FILTER_FAST)
            ctx.fill()
            ctx.restore()
        self.bursts.paint(ctx, self.settings.colours, source)

    def left(self, *_):
        """Closes once the focus has really gone. A key binding borrows the keyboard for a moment,
        and closing at once would let the button that asked for this pop-up open it all over again."""
        def check():
            # The window manager can also move the focus once while the panel is still arriving.
            if (not self.leaving and self.shell.open_panel is self and not self.is_active() and not self.shell.open_menu
                    and GLib.get_monotonic_time() - self.born > 500000):
                self.shell.close_panel()
            return False

        GLib.timeout_add(450, check)
        return False

    def key(self, _widget, event):
        if event.keyval == Gdk.KEY_Escape:
            self.shell.close_panel()
            return True
        return False

    def frame(self, ctx, see_through=0.82):
        c = self.settings.colours
        rounded(ctx, 0, 0, self.w, self.h, 34)
        source(ctx, c["bar"])
        ctx.fill()
        ctx.save()
        rounded(ctx, 10, 10, self.w - 20, self.h - 20, 26)
        ctx.clip()
        if self.back:
            ctx.set_source_surface(self.back, 10, 10)
            ctx.paint()
        source(ctx, c["paper"], see_through)
        ctx.paint()
        ctx.restore()
        rounded(ctx, self.w / 2 - 52, 2, 104, 24, 12)
        source(ctx, c["bar"])
        ctx.fill()
        now = dt.datetime.now()
        text(ctx, 34, 17, self.settings.time(now), 13, c["ink"], 900)
        power = system.battery()
        text(ctx, self.w - 34, 17, f"{power[0]}%" if power else now.strftime("%a %-d"), 13, c["ink"], 900, "right")
        return c

    def chip(self, ctx, c, x, y, w, h, label, press, on=False, symbol=None, size=12):
        if self.popping(ctx, x, y, w, h):
            sticker(ctx, c, x, y, w, h, c["accent"] if on else c["paper"], r=h / 2, lift=3, line=2)
            if symbol:
                icon(ctx, symbol, x + 12, y + (h - 16) / 2, 16, c["ink"])
                text(ctx, x + 36, y + (h - size * 1.4) / 2, label, size, c["ink"], 800, width=w - 44)
            else:
                text(ctx, x + w / 2, y + (h - size * 1.4) / 2, label, size, c["ink"], 800, "center", width=w - 10)
        ctx.restore()
        self.canvas.hit(x, y, w, h, press)


_installed = []


def installed():
    """The programs in the menu, read once and again only when something is installed or removed.

    A copy each time: the saved list is emptied when programs change, which happens now and then
    while the app list is open, and must not empty what that list is showing."""
    if not _installed:
        found = [a for a in Gio.AppInfo.get_all() if a.should_show()]
        _installed.extend(sorted(found, key=lambda a: a.get_display_name().lower()))
    return list(_installed)


_monitor = Gio.AppInfoMonitor.get()
_monitor.connect("changed", lambda *_: _installed.clear())


def prepare(settings):
    """Loads in advance what the pop-ups need, so that the first one opens as quickly as the rest."""
    ctx = cairo.Context(cairo.ImageSurface(cairo.FORMAT_ARGB32, 64, 64))
    for app in installed()[:Apps.COLUMNS * Apps.ROWS]:
        icon(ctx, app.get_icon() or "application-x-executable", 0, 0, 42)
    sizes = [(settings["wallpaper"], width - 20, height - 20) for width, height in ((380, 640), (380, 600), (720, 520))]
    sizes += [(str(path), 90, 68) for path in papers()[:6]]
    for path, width, height in sizes:
        try:
            cover(path, width, height)
        except GLib.Error:
            pass
    for number in range(len(material.seeds(settings["wallpaper"]))):
        material.colours(settings["wallpaper"], number, settings["variant"], settings["dark"])
    return False


class Apps(Phone):
    """Every installed program, with a search box; sums typed into it are worked out."""
    COLUMNS, ROWS = 4, 4
    TOP, STEP = 108, 126  # where the rows start, and how far apart they are

    def __init__(self, shell):
        super().__init__(shell, 380, 640)
        self.all = installed()
        self.shown = self.all
        self.row, self.wheel = 0, 0.0  # the first row in view, and wheel movement not yet used
        self.entry = Gtk.Entry(placeholder_text="Search apps", has_frame=False)
        self.entry.get_style_context().add_class("sticker")
        self.entry.set_size_request(self.w - 100, 30)
        self.entry.connect("changed", self.search)
        self.entry.connect("activate", lambda *_: self.shown and self.launch(self.shown[0]))
        self.fixed.put(self.entry, 62, 54)
        self.canvas.connect("scroll-event", self.scroll)

    def open(self):
        super().open()
        self.entry.grab_focus()

    def search(self, entry):
        wanted = entry.get_text().strip().lower()
        self.shown = [a for a in self.all if wanted in a.get_display_name().lower() or wanted in (a.get_executable() or "").lower()]
        self.row = 0
        self.forget()

    def last(self):
        """The furthest the list can be scrolled, in rows."""
        return max(0, -(-len(self.shown) // self.COLUMNS) - self.ROWS)

    def to(self, row):
        row = min(self.last(), max(0, row))
        if row != self.row:
            self.row = row
            self.forget()

    def scroll(self, _widget, event):
        if event.direction == Gdk.ScrollDirection.SMOOTH:
            self.wheel += event.delta_y
            rows = int(self.wheel)
            self.wheel -= rows
        else:
            rows = {Gdk.ScrollDirection.DOWN: 1, Gdk.ScrollDirection.UP: -1}.get(event.direction, 0)
        self.to(self.row + rows)
        return True

    def key(self, widget, event):
        steps = {Gdk.KEY_Down: 1, Gdk.KEY_Up: -1, Gdk.KEY_Page_Down: self.ROWS, Gdk.KEY_Page_Up: -self.ROWS}
        if event.keyval in steps:
            self.to(self.row + steps[event.keyval])
            return True
        return super().key(widget, event)

    def scroll_bar(self, ctx, c):
        x, y, height = self.w - 30, self.TOP, self.ROWS * self.STEP - 6
        rows = self.last() + self.ROWS
        thumb = max(44, height * self.ROWS / rows)
        at = y + (height - thumb) * self.row / self.last()
        rounded(ctx, x + 2, y, 8, height, 4)
        source(ctx, c["ink"], 0.18)
        ctx.fill()
        rounded(ctx, x, at, 12, thumb, 6)
        source(ctx, c["accent"])
        ctx.fill_preserve()
        source(ctx, c["ink"])
        ctx.set_line_width(2)
        ctx.stroke()

        def pull(fraction):
            # The middle of the thumb follows the pointer.
            self.to(round((fraction * height - thumb / 2) / max(1, height - thumb) * self.last()))

        self.canvas.hit(x - 8, y, 26, height, pull, drag="y")

    def launch(self, app):
        self.shell.close_panel()
        self.shell.launch(app)

    def draw(self, ctx):
        c = self.frame(ctx)
        sticker(ctx, c, 28, 48, self.w - 56, 42, "#ffffff" if self.settings["palette"] != "Night" else c["soft"], r=21)
        icon(ctx, "system-search-symbolic", 42, 61, 16, c["ink"])
        first = self.row * self.COLUMNS
        cell = (self.w - 56) / self.COLUMNS
        for i, app in enumerate(self.shown[first:first + self.COLUMNS * self.ROWS]):
            x, y = 18 + (i % self.COLUMNS) * cell, self.TOP + (i // self.COLUMNS) * self.STEP
            if self.popping(ctx, x, y, cell, 96):
                sticker(ctx, c, x + (cell - 62) / 2, y, 62, 62, r=18)
                symbol = app.get_icon() or "application-x-executable"
                icon(ctx, symbol, x + (cell - 42) / 2, y + 10, 42)
                text(ctx, x + cell / 2, y + 70, app.get_display_name(), 11, c["ink"], 800, "center", width=cell - 6)
            ctx.restore()
            self.canvas.hit(x, y, cell, 96, lambda a=app: self.launch(a))
            self.canvas.right(x, y, cell, 96, lambda event, a=app: self.menu(a, event))
        if not self.shown:
            wanted = self.entry.get_text()
            text(ctx, self.w / 2, 200, "Nothing by that name", 16, c["ink"], 900, "center")
            self.chip(ctx, c, 70, 244, self.w - 140, 38, "Search the web", lambda: self.web(wanted), True)
        if self.last():
            self.scroll_bar(ctx, c)

    def menu(self, app, event):
        items = [(app.get_display_name(), None), None] + self.shell.app_items(app, "Open", self.shell.close_panel)
        self.shell.menu(items, event)

    def web(self, words):
        system.start(["python3", str(Path(__file__).resolve().parent / "browser.py"), words])
        self.shell.close_panel()


class Quick(Phone):
    """Wi-Fi, sound, brightness and the power buttons."""

    def __init__(self, shell):
        super().__init__(shell, 380, 600)
        self.level, self.muted = shell.sound
        self.light = system.brightness()
        self.radio, self.network = shell.network
        self.asking = None

    def slider(self, ctx, c, y, symbol, value, change):
        x, w = 28, self.w - 56
        sticker(ctx, c, x, y, w, 38, r=14)
        rounded(ctx, x + 4, y + 4, max(30, (w - 8) * value), 30, 11)
        source(ctx, c["accent"])
        ctx.fill_preserve()
        source(ctx, c["ink"])
        ctx.set_line_width(1.8)
        ctx.stroke()
        icon(ctx, symbol, x + 11, y + 11, 16, c["ink"])
        self.canvas.hit(x, y, w, 38, change, drag=True)

    def set_level(self, value):
        self.level, self.muted = value, False
        system.set_volume(value)

    def set_light(self, value):
        self.light = max(0.05, value)
        system.set_brightness(self.light)

    def update(self, sound, network):
        (self.level, self.muted), (self.radio, self.network) = sound, network
        self.forget()

    def mute(self):
        system.toggle_mute()
        self.level, self.muted = self.shell.sound = system.volume()
        self.shell.bar.canvas.queue_draw()

    def wireless(self):
        self.radio = not self.radio
        system.set_wifi(self.radio)
        self.network = ""

    def power(self, command, name):
        # Ending the session is asked twice, so that a stray tap does nothing.
        if self.asking == name:
            self.shell.close_panel()
            if command.startswith("systemctl"):
                system.power(command)
            else:
                system.start(command)
        else:
            self.asking = name

    def then(self, action):
        self.shell.close_panel()
        action()

    def draw(self, ctx):
        c = self.frame(ctx)
        sticker(ctx, c, 28, 48, self.w - 56, 66, c["soft"], r=18)
        now = dt.datetime.now()
        text(ctx, 46, 56, now.strftime("%A"), 22, c["ink"], 900)
        text(ctx, 46, 86, now.strftime("%-d %B") + f"  ·  up {system.uptime()}", 12, c["ink"], 700)
        half = (self.w - 68) / 2
        self.chip(ctx, c, 28, 132, half, 40, self.network or ("Wi-Fi on" if self.radio else "Wi-Fi off"), self.wireless,
                  self.radio, "network-wireless-signal-excellent-symbolic")
        self.chip(ctx, c, 40 + half, 132, half, 40, "Muted" if self.muted else "Sound on", self.mute, not self.muted,
                  "audio-volume-muted-symbolic" if self.muted else "audio-volume-high-symbolic")
        self.chip(ctx, c, 28, 182, half, 40, "Networks", lambda: self.then(lambda: system.start("xfce4-terminal -T Networks -e nmtui")),
                  False, "network-wireless-symbolic")
        self.chip(ctx, c, 40 + half, 182, half, 40, "Screenshot",
                  lambda: self.then(lambda: GLib.timeout_add(400, self.shell.screenshot)), False, "camera-photo-symbolic")
        text(ctx, 32, 238, "VOLUME", 10, c["ink"], 900)
        self.slider(ctx, c, 256, "audio-volume-high-symbolic", self.level, self.set_level)
        text(ctx, 32, 308, "BRIGHTNESS", 10, c["ink"], 900)
        if self.light is None:
            text(ctx, 32, 330, "This screen offers no control here; Fn+Home and Fn+End set it.", 11, c["ink"], 700, width=self.w - 64, wrap=True)
        else:
            self.slider(ctx, c, 326, "display-brightness-symbolic", self.light, self.set_light)
        buttons = [("Sleep", "systemctl suspend", "weather-clear-night-symbolic"),
                   ("Restart", "systemctl reboot", "view-refresh-symbolic"),
                   ("Power off", "systemctl poweroff", "system-shutdown-symbolic"),
                   ("Log out", "openbox --exit", "system-log-out-symbolic")]
        for i, (name, command, symbol) in enumerate(buttons):
            label = "Tap again" if self.asking == name else name
            self.chip(ctx, c, 28 + (i % 2) * (half + 12), 392 + (i // 2) * 52, half, 40, label,
                      lambda cmd=command, n=name: self.power(cmd, n), self.asking == name, symbol)
        self.chip(ctx, c, 28, 510, self.w - 56, 42, "Settings", lambda: self.shell.panel("settings", "Look"), True,
                  "preferences-system-symbolic", 13)


ACTIONS = [("apps", "App list"), ("quick", "Quick panel"), ("browser", "Browser"), ("terminal", "Terminal"),
           ("files", "Files"), ("settings", "Settings"), ("command", "My command"), ("nothing", "Nothing")]


class Preferences(Phone):
    """The settings, held sideways."""
    TABS = ["Look", "Cards", "Buttons", "General"]

    def __init__(self, shell, tab="Look"):
        super().__init__(shell, 720, 520)
        self.tab = tab
        self.entries = {}
        for key, hint, y in (("name", "Your name", 150), ("city", "City for the weather", 230), ("access_command", "Command to run", 382)):
            entry = Gtk.Entry(placeholder_text=hint, has_frame=False, text=self.settings[key])
            entry.get_style_context().add_class("sticker")
            entry.set_size_request(360, 28)
            entry.connect("activate", lambda e, k=key: self.keep(k, e.get_text().strip()))
            entry.connect("focus-out-event", lambda e, _ev, k=key: self.keep(k, e.get_text().strip()))
            self.fixed.put(entry, 54, y + 6)
            self.entries[key] = (entry, y)

    def open(self):
        super().open()
        self.show_entries()

    def keep(self, key, value):
        if self.settings[key] != value:
            self.settings.set(key, value)
        return False

    def show_entries(self):
        for key, (entry, _) in self.entries.items():
            entry.set_visible(self.tab == ("Buttons" if key == "access_command" else "General"))

    def choose(self, tab):
        self.tab = tab
        self.show_entries()

    def toggle(self, name):
        self.settings["widgets"][name] = not self.settings["widgets"][name]
        self.settings.save()

    def dress(self, styles):
        self.settings.set("styles", styles)

    def rearrange(self):
        self.shell.close_panel()
        self.shell.desk.arrange.start()

    def colour(self, **chosen):
        self.settings.update(chosen)
        self.settings.save()

    def wallpaper(self):
        path = self.shell.choose_picture("Choose a wallpaper", self)
        if path:
            self.paper(path)

    def paper(self, path):
        self.back = cover(path, self.w - 20, self.h - 20)
        self.settings.set("wallpaper", path)

    def draw(self, ctx):
        c = self.frame(ctx, 0.9)
        for i, tab in enumerate(self.TABS):
            self.chip(ctx, c, 36 + i * 112, 48, 102, 34, tab, lambda t=tab: self.choose(t), tab == self.tab, size=13)
        self.chip(ctx, c, 36 + len(self.TABS) * 112, 48, 102, 34, "Hardware", lambda: self.shell.panel("hardware"), size=13)
        self.chip(ctx, c, self.w - 78, 48, 42, 34, "✕", self.shell.close_panel, size=13)
        sticker(ctx, c, 30, 102, self.w - 60, self.h - 130, r=18)

        def heading(label, y):
            text(ctx, 52, y, label, 11, c["ink"], 900)

        if self.tab == "Look":
            heading("MATERIAL YOU, FROM THE WALLPAPER", 118)
            found = material.seeds(self.settings["wallpaper"])
            wall = self.settings["palette"] == "Wallpaper"
            for i, _seed in enumerate(found):
                x, chosen = 52 + i * 46, wall and self.settings["seed"] == i
                p = material.colours(self.settings["wallpaper"], i, self.settings["variant"], self.settings["dark"])
                if self.popping(ctx, x, 136, 38, 38):
                    sticker(ctx, c, x, 136, 38, 38, p["accent"], r=19 if not chosen else 11, lift=3)
                    ctx.arc(x + 19, 155, 8, 0, 6.29)
                    source(ctx, p["bar"])
                    ctx.fill()
                ctx.restore()
                self.canvas.hit(x, 136, 38, 38, lambda n=i: self.colour(palette="Wallpaper", seed=n))
            if not found:
                text(ctx, 52, 146, "The colour library is missing.", 12, c["ink"], 700)
            for i, name in enumerate(material.VARIANTS):
                self.chip(ctx, c, 244 + i * 112, 139, 102, 32, name, lambda n=name: self.colour(palette="Wallpaper", variant=n),
                          wall and self.settings["variant"] == name)
            self.chip(ctx, c, 586, 139, 82, 32, "Dark", lambda: self.colour(palette="Wallpaper", dark=not self.settings["dark"]),
                      wall and self.settings["dark"])
            heading("FIXED COLOURS", 188)
            for i, name in enumerate(PALETTES):
                self.chip(ctx, c, 52 + i * 124, 208, 114, 32, name, lambda n=name: self.colour(palette=n), self.settings["palette"] == name)
            heading("WALLPAPER", 258)
            if not hasattr(self, "thumbs"):
                self.thumbs = {}
            for i, path in enumerate(papers()[:6]):
                x = 52 + i * 104
                if path not in self.thumbs:
                    self.thumbs[path] = cover(str(path), 90, 68)
                if self.popping(ctx, x, 280, 96, 74):
                    sticker(ctx, c, x, 280, 96, 74, c["accent"] if self.settings["wallpaper"] == str(path) else None, r=10)
                    ctx.set_source_surface(self.thumbs[path], x + 3, 283)
                    rounded(ctx, x + 3, 283, 90, 68, 7)
                    ctx.fill()
                ctx.restore()
                text(ctx, x + 48, 362, path.stem.replace("wallpaper-", "").title(), 11, c["ink"], 800, "center", width=100)
                self.canvas.hit(x, 280, 96, 74, lambda p=str(path): self.paper(p))
            self.chip(ctx, c, 52, 430, 220, 34, "Choose another picture", self.wallpaper)
        elif self.tab == "Cards":
            heading("ON THE DESKTOP", 120)
            names = dict(weather="Weather", calendar="Calendar", palette="Palette", profile="Greeting", clock="Clock",
                         todo="To-do", note="Sticky note", picture="Picture sticker", playing="Now playing")
            for i, (key, label) in enumerate(names.items()):
                on = self.settings["widgets"][key]
                self.chip(ctx, c, 52 + (i % 3) * 204, 138 + (i // 3) * 44, 190, 34, label, lambda k=key: self.toggle(k), on)
            text(ctx, 52, 272, "Hold a card on the desktop to move, resize, tilt and decorate it.", 12, c["ink"], 700)
            self.chip(ctx, c, 52, 458, 320, 30, "Hide the side bars for maximized windows",
                      lambda: self.settings.set("bar_hide", not self.settings["bar_hide"]), self.settings["bar_hide"], size=11)
            text(ctx, 386, 465, "Their widths: drag their dots while arranging.", 11, c["ink"], 700)
            self.chip(ctx, c, 52, 292, 220, 32, "Arrange and decorate", self.rearrange, True)
            self.chip(ctx, c, 284, 292, 120, 32, "Scrapbook", lambda: self.dress({}))
            self.chip(ctx, c, 416, 292, 100, 32, "Simple", lambda: self.dress({n: dict(decor.PLAIN) for n in decor.SCRAPBOOK}))
            self.chip(ctx, c, 528, 292, 140, 32, "Put cards back", self.shell.desk.arrange.reset)
            heading("MOVEMENT", 338)
            for i, (key, name) in enumerate((("full", "Bouncy"), ("calm", "Calm"), ("off", "Off"))):
                self.chip(ctx, c, 52 + i * 112, 356, 102, 32, name, lambda k=key: self.settings.set("motion", k), self.settings["motion"] == key)
            heading("CLICKING", 402)
            kinds = (("hearts", "Hearts"), ("sparkles", "Sparkles"), ("stars", "Stars"), ("bubbles", "Bubbles"),
                     ("confetti", "Confetti"), ("none", "Nothing"))
            for i, (key, name) in enumerate(kinds):
                self.chip(ctx, c, 52 + i * 104, 420, 96, 32, name, lambda k=key: self.settings.set("effects", k), self.settings["effects"] == key)
        elif self.tab == "Buttons":
            for row, (key, label) in enumerate((("access", "ACCESS IBM BUTTON"), ("zoom", "FN + SPACE"))):
                heading(label, 118 + row * 122)
                for i, (action, name) in enumerate(ACTIONS):
                    self.chip(ctx, c, 52 + (i % 4) * 154, 140 + row * 122 + (i // 4) * 44, 142, 32, name,
                              lambda k=key, a=action: self.settings.set(k, a), self.settings[key] == action)
            heading("MY COMMAND", 362)
            sticker(ctx, c, 46, 382, 380, 40, c["soft"], r=12, lift=0)
            text(ctx, 52, 440, "Volume, mute, brightness, ThinkLight and sleep are handled by the laptop itself.", 11, c["ink"], 700)
        else:
            heading("YOUR NAME", 128)
            sticker(ctx, c, 46, 150, 380, 40, c["soft"], r=12, lift=0)
            heading("WEATHER CITY", 208)
            sticker(ctx, c, 46, 230, 380, 40, c["soft"], r=12, lift=0)
            text(ctx, 52, 282, "The forecast comes from Open-Meteo, which receives only this name.", 11, c["ink"], 700)
            heading("CLOCK", 318)
            for i, (day, name) in enumerate(((False, "12-hour"), (True, "24-hour"))):
                self.chip(ctx, c, 52 + i * 112, 336, 102, 32, name, lambda d=day: self.settings.set("clock24", d),
                          self.settings["clock24"] == day)


class Opening(Gtk.Window):
    """Says that a program is on its way, until its window appears."""

    def __init__(self, shell):
        super().__init__(type=Gtk.WindowType.POPUP)
        self.shell = shell
        self.alpha = see_through(self)
        wide, tall = screen_size()
        self.x, self.y, self.timer, self.app, self.late = (wide - 320) // 2, tall - 86, 0, None, False
        self.set_default_size(320, 62)
        self.move(self.x, self.y)
        self.behind = None
        self.canvas = Canvas(self.draw)
        self.add(self.canvas)

    def display(self, app):
        self.app, self.late = app, False
        if not self.get_visible():
            self.realize()
            self.behind = None if self.alpha else behind(self.canvas, self.x, self.y, 320, 62, 24)
        self.show_all()
        self.canvas.queue_draw()
        self.wait(45)

    def wait(self, seconds):
        if self.timer:
            GLib.source_remove(self.timer)
        self.timer = GLib.timeout_add_seconds(seconds, self.overdue)

    def overdue(self):
        self.timer = 0
        if not self.late:
            self.late = True
            self.canvas.queue_draw()
            self.wait(8)
        else:
            self.away()
        return False

    def away(self):
        if self.timer:
            GLib.source_remove(self.timer)
            self.timer = 0
        self.hide()

    def draw(self, ctx):
        c = self.shell.settings.colours
        if self.alpha:
            clear(ctx)
        elif self.behind:
            corners(ctx, self.behind, 0, 320, 62, 24)
        rounded(ctx, 0, 0, 320, 62, 22)
        source(ctx, c["bar"])
        ctx.fill()
        sticker(ctx, c, 5, 5, 310, 52, r=18, lift=0)
        if self.app:
            icon(ctx, self.app.get_icon() or "application-x-executable", 18, 15, 32)
            name = self.app.get_display_name()
            text(ctx, 62, 13, f"{name} has no window yet" if self.late else f"Opening {name}...", 13, c["ink"], 900, width=240)
            text(ctx, 62, 33, "It may have failed to start" if self.late else "This can take a little while", 11, c["ink"], 700,
                 width=240, alpha=0.7)


class CardStyle(Phone):
    """One card's trimmings, chosen while arranging."""

    def __init__(self, shell, name):
        super().__init__(shell, 640, 430)
        self.name = name

    def leave(self):
        super().leave()

    def pick(self, key, value):
        styles = dict(self.settings["styles"])
        styles[self.name] = {**self.shell.desk.style(self.name), key: value}
        self.settings["styles"] = styles
        self.settings.save(tell=False)
        self.shell.desk.touch(self.name)
        self.shell.desk.canvas.queue_draw()

    def draw(self, ctx):
        c = self.frame(ctx, 0.9)
        style = self.shell.desk.style(self.name)
        text(ctx, 38, 46, f"Dress up: {self.name}", 18, c["ink"], 900)
        self.chip(ctx, c, self.w - 78, 44, 42, 32, "✕", self.shell.close_panel, size=13)
        rows = (("edge", "EDGE"), ("line", "OUTLINE"), ("fill", "PATTERN"), ("tape", "TAPE"), ("charm", "CHARM"))
        for row, (key, label) in enumerate(rows):
            y = 90 + row * 56
            text(ctx, 40, y, label, 10, c["ink"], 900)
            for i, value in enumerate(decor.CHOICES[key]):
                self.chip(ctx, c, 38 + i * 94, y + 16, 88, 30, value, lambda k=key, v=value: self.pick(k, v), style[key] == value, size=11)
        self.chip(ctx, c, 38, 376, 180, 32, "Stand it straight", lambda: self.pick("tilt", 0.0))


class Meter(Gtk.Window):
    """A short-lived bar showing the volume or brightness after a button."""

    def __init__(self, shell):
        super().__init__(type=Gtk.WindowType.POPUP)
        self.shell = shell
        self.alpha = see_through(self)
        wide, tall = screen_size()
        self.set_default_size(300, 62)
        self.move((wide - 300) // 2, tall - 110)
        self.value, self.symbol, self.label, self.timer = 0, "", "", 0
        self.canvas = Canvas(self.draw)
        self.add(self.canvas)
        self.behind, self.top, self.y = None, tall - 132, tall - 62

    def display(self, symbol, value, label):
        start, shown = self.value, self.get_visible()
        self.symbol, self.label = symbol, label
        wide, tall = screen_size()
        if not shown:
            self.realize()
            self.behind = None if self.alpha else behind(self.canvas, (wide - 300) // 2, self.top, 300, tall - self.top, 24)

            def rise(t):
                self.y = round(tall - 62 - 48 * anim.back(t))
                self.move((wide - 300) // 2, self.y)
                self.canvas.queue_draw()

            anim.run("meter-in", 320, rise)
        self.show_all()

        def fill(t):
            self.value = start + (value - start) * anim.ease(t)
            self.canvas.queue_draw()

        anim.run("meter", 200, fill)
        if self.timer:
            GLib.source_remove(self.timer)
        self.timer = GLib.timeout_add(1600, self.away)

    def away(self):
        self.timer = 0
        self.hide()
        return False

    def draw(self, ctx):
        c = self.shell.settings.colours
        if self.alpha:
            clear(ctx)
        elif self.behind:
            corners(ctx, self.behind, self.top - self.y, 300, 62, 24)
        rounded(ctx, 0, 0, 300, 62, 22)
        source(ctx, c["bar"])
        ctx.fill()
        sticker(ctx, c, 5, 5, 290, 52, r=18, lift=0)
        icon(ctx, self.symbol, 20, 21, 20, c["ink"])
        rounded(ctx, 52, 22, 180, 18, 9)
        source(ctx, c["soft"])
        ctx.fill_preserve()
        source(ctx, c["ink"])
        ctx.set_line_width(2)
        ctx.stroke()
        if self.value > 0:
            rounded(ctx, 52, 22, max(18, 180 * self.value), 18, 9)
            source(ctx, c["accent"])
            ctx.fill_preserve()
            source(ctx, c["ink"])
            ctx.stroke()
        text(ctx, 282, 22, self.label, 13, c["ink"], 900, "right")
