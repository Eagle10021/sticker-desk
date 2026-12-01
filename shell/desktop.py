"""The wallpaper and the sticker cards on it."""
import calendar
import datetime as dt
import math
import os
from types import SimpleNamespace

import cairo
from gi.repository import Gdk, GdkPixbuf, GLib, Gtk

import anim
import arrange
import decor
import system
from look import Canvas, cover, icon, kept, rounded, source, sticker, text

# Where each card sits on a 1024 x 768 screen: x, y, width, height. Cards on the right and below move
# with the screen's edges on other sizes.
LEFT, COLUMN = 56, 222
PLACES = dict(
    weather=(LEFT, 18, COLUMN, 168), calendar=(LEFT, 204, COLUMN, 214), palette=(LEFT, 436, COLUMN, 132),
    profile=(-286, 18, COLUMN, 150), clock=(-286, 186, COLUMN, 178), todo=(-286, 382, COLUMN, 268),
    picture=(292, -176, 150, 150), note=(-480, -170, 176, 144), playing=(292, -262, 440, 70),
)
SKY = {0: "weather-clear", 1: "weather-few-clouds", 2: "weather-few-clouds", 3: "weather-overcast", 45: "weather-fog", 48: "weather-fog"}


def words(code):
    """A short name for an Open-Meteo weather code."""
    for codes, name in (((0,), "Clear"), ((1, 2), "Partly cloudy"), ((3,), "Cloudy"), ((45, 48), "Foggy"),
                        ((51, 53, 55, 56, 57), "Drizzle"), ((61, 63, 65, 66, 67, 80, 81, 82), "Rain"),
                        ((71, 73, 75, 77, 85, 86), "Snow"), ((95, 96, 99), "Storms")):
        if code in codes:
            return name
    return ""


def sky(code):
    if code in SKY:
        return SKY[code] + "-symbolic"
    if code >= 95:
        return "weather-storm-symbolic"
    if code in (71, 73, 75, 77, 85, 86):
        return "weather-snow-symbolic"
    return "weather-showers-symbolic"


class Desktop(Gtk.Window):
    def __init__(self, shell):
        super().__init__(title="Sticker desktop")
        self.shell, self.settings = shell, shell.settings
        screen = Gdk.Screen.get_default()
        self.wide, self.tall = screen.get_width(), screen.get_height()
        self.set_type_hint(Gdk.WindowTypeHint.DESKTOP)
        self.set_decorated(False)
        self.set_default_size(self.wide, self.tall)
        self.move(0, 0)
        self.month = None
        self.back = None
        self.weather = system.Weather(self.redraw)

        self.arrange = arrange.Arrange(self)
        self.holding = None
        self.places = PLACES
        fixed = self.fixed = Gtk.Fixed()
        self.canvas = Canvas(self.paint)
        self.canvas.set_size_request(self.wide, self.tall)
        fixed.put(self.canvas, 0, 0)

        # The two text boxes appear only while being typed in: cards can be tilted, text boxes cannot.
        self.editing = None
        self.task = Gtk.Entry(placeholder_text="add a task...", has_frame=False)
        self.task.get_style_context().add_class("sticker")
        self.task.get_style_context().add_class("floating")
        self.task.connect("activate", self.add_task)
        self.task.connect("focus-out-event", lambda *_: self.end_editing())
        self.task.connect("key-press-event", self.escape)
        x, y, w, h = self.place("todo")
        self.task.set_size_request(w - 44, 26)
        fixed.put(self.task, x + 22, y + h - 40)

        self.note = Gtk.TextView(wrap_mode=Gtk.WrapMode.WORD_CHAR, justification=Gtk.Justification.CENTER)
        self.note.get_style_context().add_class("note")
        self.note.get_buffer().set_text(self.settings["note"])
        self.note.get_buffer().connect("changed", self.keep_note)
        self.note.connect("focus-out-event", lambda *_: self.end_editing())
        self.note.connect("key-press-event", self.escape)
        x, y, w, h = self.place("note")
        self.note.set_size_request(w - 24, h - 46)
        fixed.put(self.note, x + 12, y + 32)
        self.add(fixed)
        self.saving = 0
        # Each card is drawn once into its own picture, which animations then only move and scale.
        self.cards = {}
        self.pop = {}
        self.digits = self.clock_digits()
        self.old_digits, self.flip = self.digits, 1.0
        self.arriving = False
        self.bursts = anim.Burst(self.canvas, self.settings, "desk")
        # A tap on nothing throws hearts; holding still there, or on a card, starts arranging.
        self.canvas.tapped = self.tap
        self.canvas.missed = self.hold
        self.canvas.let_go = self.lifted
        self.canvas.arrange = self.arrange
        self.shown_colours = None
        self.stuck = {}  # each sticker's finished picture
        if self.settings["stickers"] is None:
            self.settings["stickers"] = [dict(s) for s in decor.FIRST_STICKERS]
        self.refresh()
        self.show_all()
        self.arrive()
        GLib.timeout_add_seconds(60 - dt.datetime.now().second, self.first_minute)

    def edges(self):
        """The room the side bars take at the left and at the right."""
        widths = self.settings["bars"]
        return 12 + widths.get("left", 38), 12 + widths.get("right", 44)

    def place(self, name):
        saved = self.settings["layout"].get(name)
        if saved:
            x, y, w, h = saved
        else:
            x, y, w, h = PLACES[name]
            x, y = (x if x >= 0 else self.wide + x), (y if y >= 0 else self.tall + y)
        # Kept on screen and clear of the bars, whatever their widths.
        left, right = self.edges()
        return max(left, min(x, self.wide - right - w)), max(0, min(y, self.tall - h)), w, h

    def style(self, name):
        return {**decor.SCRAPBOOK.get(name, decor.PLAIN), **self.settings["styles"].get(name, {})}

    def spot(self, name, x, y):
        """Where a point of an upright card lands once the card is tilted."""
        left, top, w, h = self.place(name)
        a = math.radians(self.style(name)["tilt"])
        dx, dy = x - left - w / 2, y - top - h / 2
        return left + w / 2 + dx * math.cos(a) - dy * math.sin(a), top + h / 2 + dx * math.sin(a) + dy * math.cos(a)

    def place_boxes(self):
        """Moves the two text boxes to where their cards are."""
        x, y, w, h = self.place("todo")
        self.task.set_size_request(w - 44, 26)
        cx, cy = self.spot("todo", x + w / 2, y + h - 27)
        self.fixed.move(self.task, round(cx - (w - 44) / 2), round(cy - 15))
        x, y, w, h = self.place("note")
        self.note.set_size_request(w - 24, h - 46)
        cx, cy = self.spot("note", x + w / 2, y + 32 + (h - 46) / 2)
        self.fixed.move(self.note, round(cx - (w - 24) / 2), round(cy - (h - 46) / 2))

    def edit(self, which):
        self.editing = which
        self.place_boxes()
        self.apply_visibility()
        self.touch(which)
        box = self.task if which == "todo" else self.note
        self.present()
        box.grab_focus()

    def end_editing(self):
        if self.editing:
            which, self.editing = self.editing, None
            self.apply_visibility()
            self.touch(which)
        return False

    def escape(self, _widget, event):
        if event.keyval == Gdk.KEY_Escape:
            self.end_editing()
            return True
        return False

    def tap(self, x, y):
        self.end_editing()
        self.bursts.at(x, y, {"stars": "stars"}.get(self.settings["effects"], self.settings["effects"]))

    def hold(self, x, y):
        def held():
            self.holding = None
            self.arrange.start()
            # The card being held can be dragged straight away, without lifting first.
            self.arrange.press(SimpleNamespace(x=x, y=y))
            return False

        self.holding = (x, y, GLib.timeout_add(550, held))

    def lifted(self, _event):
        if self.holding:
            GLib.source_remove(self.holding[2])
            self.holding = None

    def first_minute(self):
        self.tick()
        GLib.timeout_add_seconds(60, self.tick)
        return False

    def tick(self):
        self.weather.refresh(self.settings["city"])
        self.turn_clock()
        self.redraw()
        if hasattr(self.shell, "bar"):
            self.shell.bar.canvas.queue_draw()  # its clock turns over with this one
        return True

    def clock_digits(self):
        now = dt.datetime.now()
        return f"{self.settings.hour(now):02d}{now.minute:02d}"

    def turn_clock(self):
        """Flips the digits that have changed, on a new minute or the other kind of clock."""
        now = self.clock_digits()
        if now == self.digits:
            return
        self.old_digits, self.digits = self.digits, now

        def turn(t):
            self.flip = t
            self.touch("clock")

        anim.run("flip", 520, turn)

    def redraw(self):
        self.cards.clear()
        self.stuck.clear()
        self.canvas.queue_draw()

    def bounds(self, name):
        """The patch of screen a card can mark: tilted, with its tape and charm around it."""
        x, y, w, h = self.place(name)
        a = math.radians(self.style(name)["tilt"])
        wide = abs(w * math.cos(a)) + abs(h * math.sin(a)) + 56
        tall = abs(w * math.sin(a)) + abs(h * math.cos(a)) + 60
        return int(x + w / 2 - wide / 2), int(y + h / 2 - tall / 2), int(wide) + 2, int(tall) + 2

    def touch(self, name):
        """Draws one card afresh."""
        self.cards.pop(name, None)
        self.canvas.queue_draw_area(*self.bounds(name))

    def arrive(self):
        """The cards drop into place one after another."""
        names = [n for n, shown in self.settings["widgets"].items() if shown and n in PLACES]
        # Drawn before anything moves, so that no frame has to wait for a card.
        for name in names:
            if name not in self.cards:
                self.cards[name] = self.render(name, self.settings.colours)
        self.arriving = anim.motion != "off"
        self.apply_visibility()
        for i, name in enumerate(names):
            def update(t, name=name):
                self.pop[name] = t
                self.canvas.queue_draw_area(*self.bounds(name))

            def done(last=i == len(names) - 1):
                if last:
                    self.arriving = False
                    self.apply_visibility()

            anim.run(("pop", name), 420, update, done, delay=i * 70)

        def stick(t):
            self.pop["stickers"] = t
            self.canvas.queue_draw()

        anim.run(("pop", "stickers"), 380, stick, delay=len(names) * 70 + 150)

    def squish(self, name):
        # Cards that hold a text box stay still: the box would not move with them.
        if name in ("todo", "note"):
            return

        def update(t):
            self.pop[name] = 0.75 + 0.25 * t  # the end of the arrival, replayed
            self.canvas.queue_draw_area(*self.bounds(name))

        anim.run(("pop", name), 240, update)

    def refresh(self):
        """Reloads what depends on the settings."""
        self.turn_clock()
        try:
            self.back = cover(self.settings["wallpaper"], self.wide, self.tall)
        except GLib.Error:
            self.back = None
        self.kept_back = None
        self.weather.refresh(self.settings["city"])
        self.redraw()

    def apply_visibility(self):
        shown = self.settings["widgets"]
        still = not self.arriving and not self.arrange.active
        self.task.set_visible(shown["todo"] and still and self.editing == "todo")
        self.note.set_visible(shown["note"] and still and self.editing == "note")

    def add_task(self, entry):
        value = entry.get_text().strip()
        if value:
            self.settings["todo"] = (self.settings["todo"] + [[value, False]])[-8:]
            self.settings.save(tell=False)
            entry.set_text("")
            self.touch("todo")

    def keep_note(self, buffer):
        self.settings["note"] = buffer.get_text(*buffer.get_bounds(), True)[:400]
        if self.saving:
            GLib.source_remove(self.saving)
        self.saving = GLib.timeout_add_seconds(1, self.save_note)

    def save_note(self):
        self.saving = 0
        self.settings.save(tell=False)
        return False

    # Stickers.

    def sticker_picture(self, item, c):
        """A sticker drawn at its size and angle, with the patch of screen it covers."""
        size = item["size"]
        room = int(size * 1.7) + 8
        surface = cairo.ImageSurface(cairo.FORMAT_ARGB32, room, room)
        ctx = cairo.Context(surface)
        ctx.translate(room / 2, room / 2)
        ctx.rotate(math.radians(item["angle"]))
        if item["kind"] == "picture":
            try:
                art = GdkPixbuf.Pixbuf.new_from_file_at_size(item["path"], int(size), int(size))
                w, h = art.get_width(), art.get_height()
                sticker(ctx, c, -w / 2 - 5, -h / 2 - 5, w + 10, h + 10, "#ffffff", r=8, lift=0, line=1.6)
                Gdk.cairo_set_source_pixbuf(ctx, art, -w / 2, -h / 2)
                ctx.paint()
            except GLib.Error:
                decor.sticker_shape(ctx, c, "heart", size, "soft")
        else:
            decor.sticker_shape(ctx, c, item["kind"], size, item.get("colour", "accent"))
        return surface, item["x"] - room / 2, item["y"] - room / 2, room

    def paint_stickers(self, ctx, c, x1, y1, x2, y2):
        for item in self.settings["stickers"]:
            moving = self.arrange.active and self.arrange.sticker(item["id"])
            if moving:
                surface, x, y, room = self.sticker_picture(moving, c)
            else:
                if item["id"] not in self.stuck:
                    surface, x, y, room = self.sticker_picture(item, c)
                    self.stuck[item["id"]] = (kept(self.canvas, surface), x, y, room)
                surface, x, y, room = self.stuck[item["id"]]
                if x > x2 or y > y2 or x + room < x1 or y + room < y1:
                    continue
            t = self.pop.get("stickers", 1.0)
            if t <= 0:
                continue
            ctx.save()
            if t < 1:
                scale = anim.back(t)
                ctx.translate(item["x"], item["y"])
                ctx.scale(max(0.01, scale), max(0.01, scale))
                ctx.translate(-item["x"], -item["y"])
            ctx.set_source_surface(surface, x, y)
            if t < 1:
                ctx.get_source().set_filter(cairo.FILTER_FAST)
            ctx.paint()
            ctx.restore()

    # Drawing.

    def paint(self, ctx):
        c = self.settings.colours
        if self.back:
            if self.kept_back is None and self.canvas.get_window():
                self.kept_back = kept(self.canvas, self.back)
            ctx.set_source_surface(self.kept_back or self.back, 0, 0)
        else:
            source(ctx, c["soft"])
        ctx.paint()
        x1, y1, x2, y2 = ctx.clip_extents()
        for name, shown in self.settings["widgets"].items():
            if not shown or name not in PLACES:
                continue
            if name not in self.cards:
                self.cards[name] = self.render(name, c)
            picture, hits = self.cards[name]
            if not self.arrange.active:
                self.canvas.hits.extend(hits)
            bx, by, bw, bh = self.bounds(name)
            t = self.pop.get(name, 1.0)
            dragged = self.arrange.active and self.arrange.drag and self.arrange.drag[0] == name
            if not dragged and (bx > x2 or by > y2 or bx + bw < x1 or by + bh < y1 or t <= 0):
                continue
            ctx.save()
            if dragged:
                # While dragged the finished picture is turned or stretched; it is drawn sharp on release.
                nx, ny, nw, nh = self.arrange.now
                x, y, w, h = self.place(name)
                if self.arrange.drag[1] == "tilt":
                    ctx.translate(x + w / 2, y + h / 2)
                    ctx.rotate(math.radians(self.arrange.angle - self.style(name)["tilt"]))
                    ctx.translate(-(x + w / 2), -(y + h / 2))
                else:
                    ctx.translate(nx, ny)
                    ctx.scale(nw / w, nh / h)
                    ctx.translate(-x, -y)
            if t < 1:
                scale = 0.55 + 0.45 * anim.back(t)
                x, y, w, h = self.place(name)
                ctx.translate(x + w / 2, y + h / 2 + 26 * (1 - anim.ease(t)))
                ctx.scale(scale, scale)
                ctx.translate(-(x + w / 2), -(y + h / 2))
            ctx.set_source_surface(picture, bx, by)
            if t < 1 or dragged:
                ctx.get_source().set_filter(cairo.FILTER_FAST)  # smooth scaling is too slow to animate
            if t < 0.45:
                ctx.paint_with_alpha(t * 2.2)
            else:
                ctx.paint()
            ctx.restore()
        self.paint_stickers(ctx, c, x1, y1, x2, y2)
        if self.arrange.active:
            self.arrange.paint(ctx, c)
        self.bursts.paint(ctx, c, source)

    def render(self, name, c):
        """One card on a clear background, with the places on it that answer a click."""
        bx, by, bw, bh = self.bounds(name)
        picture = cairo.ImageSurface(cairo.FORMAT_ARGB32, bw, bh)
        ctx = cairo.Context(picture)
        ctx.translate(-bx, -by)
        outer, self.canvas.hits = self.canvas.hits, []
        x, y, w, h = self.place(name)
        style = self.look = self.style(name)
        centre_x, centre_y = x + w / 2, y + h / 2
        ctx.translate(centre_x, centre_y)
        ctx.rotate(math.radians(style["tilt"]))
        ctx.translate(-centre_x, -centre_y)
        grown = 1.0
        if name not in arrange.FREE:
            # Drawn at the card's usual size through an enlarging lens, which keeps lines and text sharp.
            base_w, base_h = PLACES[name][2:]
            grown = w / base_w
            ctx.translate(x, y)
            ctx.scale(grown, grown)
            ctx.translate(-x, -y)
            w, h = base_w, base_h
        getattr(self, "draw_" + name)(ctx, c, x, y, w, h)
        if name != "playing" or self.shell.player.track or self.arrange.active:
            decor.trim(ctx, c, style, x, y, w, h)
        hits, self.canvas.hits = self.canvas.hits, outer

        def placed(hx, hy, hw, hh):
            hw, hh = hw * grown, hh * grown
            cx, cy = self.spot(name, x + (hx - x) * grown + hw / 2, y + (hy - y) * grown + hh / 2)
            return cx - hw / 2, cy - hh / 2, hw, hh

        hits = [(*placed(hx, hy, hw, hh), press, drag) for hx, hy, hw, hh, press, drag in hits]
        picture = kept(self.canvas, picture)

        def pressed(action, name=name):
            def go(*value):
                action(*value)
                self.touch(name)
                self.squish(name)
            return go

        return picture, [(x, y, w, h, pressed(press), drag) for x, y, w, h, press, drag in hits]

    def body(self, ctx, c, x, y, w, h, fill=None, r=16):
        decor.card(ctx, c, x, y, w, h, self.look, fill, r)

    def header(self, ctx, c, x, y, w, title, fill=None):
        sticker(ctx, c, x + 10, y + 9, w - 20, 28, fill or c["accent"], r=10, lift=0, line=1.8)
        text(ctx, x + 20, y + 13, title, 14, c["ink"], 900)

    def button(self, ctx, c, x, y, w, h, label, press, fill=None, symbol=None):
        sticker(ctx, c, x, y, w, h, fill or c["paper"], r=h / 2.6, lift=2, line=1.8)
        if symbol:
            icon(ctx, symbol, x + (w - 14) / 2, y + (h - 14) / 2, 14, c["ink"])
        else:
            text(ctx, x + w / 2, y + (h - 15) / 2, label, 11, c["ink"], 800, "center")
        self.canvas.hit(x, y, w, h, press)

    def badge(self, ctx, c, cx, cy, r, symbol, size):
        """A symbol on a round sticker."""
        ctx.new_sub_path()
        ctx.arc(cx, cy + 3, r, 0, 2 * math.pi)
        source(ctx, decor.dark_of(c))
        ctx.fill()
        ctx.arc(cx, cy, r, 0, 2 * math.pi)
        source(ctx, c["accent"])
        ctx.fill_preserve()
        source(ctx, c["ink"])
        ctx.set_line_width(2)
        ctx.stroke()
        icon(ctx, symbol, cx - size / 2, cy - size / 2, size, c["ink"])

    def draw_weather(self, ctx, c, x, y, w, h):
        # Everything keeps well inside the edge, which may be bumpy.
        self.body(ctx, c, x, y, w, h, r=26)
        data = self.weather.data
        if not data:
            asked = bool(self.settings["city"])
            self.badge(ctx, c, x + w / 2, y + 47, 29, "weather-few-clouds-symbolic", 34)
            text(ctx, x + w / 2, y + 83, "Looking at the sky..." if asked else "Where are you?", 15, c["ink"], 900, "center")
            text(ctx, x + w / 2, y + 104, f"Asking about {self.settings['city']}" if asked else "Add a city for the forecast",
                 10.5, c["ink"], 700, "center", width=w - 44, alpha=0.7)
            self.button(ctx, c, x + 54, y + 126, w - 108, 25, "Change city" if asked else "Set my city",
                        lambda: self.shell.panel("settings", "General"), c["soft"])
            return
        now, day = data["current"], data["daily"]
        code = now["weather_code"]
        text(ctx, x + 24, y + 13, f"{round(now['temperature_2m'])}°", 36, c["ink"], 900)
        text(ctx, x + 25, y + 57, words(code), 12, c["ink"], 900, width=w - 106)
        text(ctx, x + 25, y + 73, data["place"], 10.5, c["ink"], 700, width=w - 106, alpha=0.7)
        self.badge(ctx, c, x + w - 51, y + 41, 26, sky(code), 31)
        text(ctx, x + w - 51, y + 73, f"{round(day['temperature_2m_max'][0])}° / {round(day['temperature_2m_min'][0])}°",
             10.5, c["ink"], 900, "center")
        # The next hours, three apart, on one soft strip.
        sticker(ctx, c, x + 22, y + 93, w - 44, 56, c["soft"], r=16, lift=0, line=1.7)
        hours, hour = data["hourly"], dt.datetime.now().hour
        step = (w - 50) / 4
        for i in range(4):
            at = hour + 3 * (i + 1)
            if at >= len(hours["temperature_2m"]):
                break
            cx = x + 25 + step * (i + 0.5)
            later = dt.datetime.combine(dt.date.today(), dt.time()) + dt.timedelta(hours=at)
            when = f"{later.hour:02d}:00" if self.settings["clock24"] else f"{self.settings.hour(later)} {'PM' if later.hour >= 12 else 'AM'}"
            text(ctx, cx, y + 97, when, 9, c["ink"], 800, "center", alpha=0.7)
            codes = hours.get("weather_code")
            icon(ctx, sky(codes[at] if codes else code), cx - 9, y + 110, 18, c["ink"])
            text(ctx, cx, y + 130, f"{round(hours['temperature_2m'][at])}°", 12, c["ink"], 900, "center")

    def draw_calendar(self, ctx, c, x, y, w, h):
        self.body(ctx, c, x, y, w, h)
        today = dt.date.today()
        year, month = self.month or (today.year, today.month)

        def step(by):
            m = month - 1 + by
            self.month = (year + m // 12, m % 12 + 1)

        self.header(ctx, c, x, y, w, f"{calendar.month_name[month]} {year}")
        self.button(ctx, c, x + w - 62, y + 14, 20, 18, "‹", lambda: step(-1))
        self.button(ctx, c, x + w - 38, y + 14, 20, 18, "›", lambda: step(1))
        cell = (w - 20) / 7
        for i, name in enumerate(["Su", "Mo", "Tu", "We", "Th", "Fr", "Sa"]):
            text(ctx, x + 10 + cell * (i + 0.5), y + 45, name, 10, c["ink"], 900, "center", alpha=0.6)
        weeks = calendar.Calendar(firstweekday=6).monthdatescalendar(year, month)
        for row, week in enumerate(weeks):
            for i, day in enumerate(week):
                cx, cy = x + 10 + cell * i, y + 64 + row * 24
                if day == today:
                    sticker(ctx, c, cx + 3, cy - 2, cell - 6, 20, c["accent"], r=6, lift=2, line=1.6)
                text(ctx, cx + cell / 2, cy, day.day, 11, c["ink"], 800, "center", alpha=1 if day.month == month else 0.28)

    def draw_palette(self, ctx, c, x, y, w, h):
        self.body(ctx, c, x, y, w, h)
        text(ctx, x + 16, y + 12, "Palette", 15, c["ink"], 900)
        name = self.settings["palette"]
        if name == "Wallpaper":
            name = f"Wallpaper {self.settings['seed'] + 1}"
        text(ctx, x + w - 16, y + 15, name, 11, c["ink"], 800, "right", alpha=0.7)
        for i, key in enumerate(["bar", "accent", "soft", "warm", "paper"]):
            sticker(ctx, c, x + 14 + i * 40, y + 38, 33, 50, c[key], r=8, lift=2, line=1.6)
        self.button(ctx, c, x + 14, y + 98, 112, 24, "Next colours", self.settings.next_colours, c["accent"])
        self.button(ctx, c, x + 134, y + 98, 74, 24, "More", lambda: self.shell.panel("settings", "Look"))

    def draw_profile(self, ctx, c, x, y, w, h):
        self.body(ctx, c, x, y, w, h)
        now = dt.datetime.now()
        greeting = "Good morning" if 4 <= now.hour < 12 else "Good afternoon" if 12 <= now.hour < 18 else "Good evening"
        sticker(ctx, c, x + 10, y + 10, w - 20, 52, c["soft"], r=10, lift=0, line=1.8)
        text(ctx, x + 22, y + 15, greeting, 11, c["ink"], 800, alpha=0.8)
        text(ctx, x + 22, y + 30, self.settings["name"] or os.environ.get("USER", "friend"), 19, c["ink"], 900, width=w - 44)
        power = system.battery()
        boxes = [("UPTIME", system.uptime()), ("BATTERY", f"{power[0]}%" if power else "mains"), ("DESK", "Sticker")]
        for i, (label, value) in enumerate(boxes):
            bx = x + 10 + i * 69
            sticker(ctx, c, bx, y + 72, 63, 40, c["accent"] if i == 1 else None, r=9, lift=2, line=1.6)
            text(ctx, bx + 31, y + 75, label, 8, c["ink"], 800, "center", alpha=0.7)
            text(ctx, bx + 31, y + 88, value, 13, c["ink"], 900, "center", width=60)
        done = (now.hour * 60 + now.minute) / 1440
        text(ctx, x + 14, y + 125, "TODAY", 9, c["ink"], 900, alpha=0.7)
        rounded(ctx, x + 58, y + 128, 108, 9, 4.5)
        source(ctx, c["soft"])
        ctx.fill_preserve()
        source(ctx, c["ink"])
        ctx.set_line_width(1.4)
        ctx.stroke()
        rounded(ctx, x + 58, y + 128, max(9, 108 * done), 9, 4.5)
        source(ctx, c["accent"])
        ctx.fill_preserve()
        source(ctx, c["ink"])
        ctx.stroke()
        text(ctx, x + w - 14, y + 124, f"{round(done * 100)}%", 11, c["ink"], 900, "right")

    def draw_clock(self, ctx, c, x, y, w, h):
        self.body(ctx, c, x, y, w, h)
        now = dt.datetime.now()
        sticker(ctx, c, x + 12, y + 10, 34, 34, c["accent"], r=9, lift=2, line=1.8)
        text(ctx, x + 29, y + 17, now.day, 15, c["ink"], 900, "center")
        text(ctx, x + 56, y + 10, now.strftime("%A"), 16, c["ink"], 900)
        text(ctx, x + 56, y + 30, now.strftime("%B %Y"), 10, c["ink"], 700, alpha=0.7)
        # AM and PM, or 24h: a tap changes between the two kinds of clock.
        half = self.settings["clock24"]
        left = x + w - 70
        sticker(ctx, c, left, y + 16, 56, 21, c["paper"], r=10.5, lift=2, line=1.6)
        if half:
            text(ctx, left + 28, y + 19, "24h", 10, c["ink"], 900, "center")
        else:
            late = now.hour >= 12
            sticker(ctx, c, left + (29 if late else 3), y + 19, 24, 15, c["accent"], r=7.5, lift=0, line=1.4)
            text(ctx, left + 15, y + 20, "AM", 8.5, c["ink"], 900, "center", alpha=0.45 if late else 1)
            text(ctx, left + 41, y + 20, "PM", 8.5, c["ink"], 900, "center", alpha=1 if late else 0.45)
        self.canvas.hit(left, y + 12, 56, 30, lambda: self.settings.set("clock24", not self.settings["clock24"]))
        for i, digit in enumerate(self.digits):
            dx = x + 14 + i * 47 + (10 if i > 1 else 0)
            dark = i < 2
            fill = c["bar"] if dark else c["accent"]
            # A changing digit folds shut on the old number and opens on the new one.
            height = 1.0
            if self.flip < 1 and self.old_digits[i] != digit:
                height = abs(1 - 2 * self.flip) if self.flip < 0.5 else anim.back(2 * self.flip - 1)
                if self.flip < 0.5:
                    digit = self.old_digits[i]
            ctx.save()
            ctx.translate(0, y + 90)
            ctx.scale(1, max(0.04, height))
            ctx.translate(0, -(y + 90))
            sticker(ctx, c, dx, y + 56, 43, 68, fill, r=10, lift=3)
            text(ctx, dx + 21.5, y + 65, digit, 40, "#fff7fb" if dark else c["ink"], 900, "center")
            ctx.restore()
            source(ctx, c["ink"], 0.45)
            ctx.set_line_width(1)
            ctx.move_to(dx + 3, y + 90.5)
            ctx.line_to(dx + 40, y + 90.5)
            ctx.stroke()
        today = (now.weekday() + 1) % 7
        for i, name in enumerate("SMTWTFS"):
            dx = x + 18 + i * 27
            if i == today:
                sticker(ctx, c, dx, y + 140, 23, 23, c["accent"], r=7, lift=2, line=1.6)
            text(ctx, dx + 11.5, y + 144, name, 11, c["ink"], 900, "center", alpha=1 if i == today else 0.55)

    def draw_todo(self, ctx, c, x, y, w, h):
        self.body(ctx, c, x, y, w, h)
        items = self.settings["todo"]
        left = sum(not done for _, done in items)
        text(ctx, x + 16, y + 11, "To-Do", 15, c["ink"], 900)
        text(ctx, x + w - 16, y + 14, f"{left} left" if items else "nothing yet", 11, c["ink"], 700, "right", alpha=0.65)

        def toggle(i):
            self.settings["todo"][i][1] = not self.settings["todo"][i][1]
            self.settings.save(tell=False)
            if self.settings["todo"][i][1]:
                self.bursts.at(x + 24, y + 50 + i * 25, "stars" if self.settings["effects"] == "stars" else self.settings["effects"])

        def remove(i):
            del self.settings["todo"][i]
            self.settings.save(tell=False)

        rows = max(1, int((h - 86) // 25))
        if not items:
            text(ctx, x + w / 2, y + h / 2 - 22, "add your first task below", 11, c["ink"], 700, "center", alpha=0.55)
        for i, (label, done) in enumerate(items[:rows]):
            row = y + 40 + i * 25
            sticker(ctx, c, x + 16, row + 2, 16, 16, c["accent"] if done else c["paper"], r=5, lift=0, line=1.6)
            if done:
                icon(ctx, "object-select-symbolic", x + 18, row + 4, 12, c["ink"])
            text(ctx, x + 40, row + 2, label, 12, c["ink"], 700, width=w - 76, alpha=0.5 if done else 1)
            icon(ctx, "window-close-symbolic", x + w - 28, row + 5, 10, c["ink"])
            self.canvas.hit(x + 12, row, w - 46, 22, lambda i=i: toggle(i))
            self.canvas.hit(x + w - 32, row, 20, 22, lambda i=i: remove(i))
        sticker(ctx, c, x + 12, y + h - 44, w - 24, 34, c["soft"], r=10, lift=0, line=1.8)
        if self.editing != "todo":
            text(ctx, x + 26, y + h - 36, "add a task...", 13, c["ink"], 800, alpha=0.5)
        self.canvas.hit(x + 12, y + h - 44, w - 24, 34, lambda: self.edit("todo"))

    def draw_note(self, ctx, c, x, y, w, h):
        self.body(ctx, c, x, y, w, h, c["warm"], r=8)
        text(ctx, x + w / 2, y + 14, "note", 10, c["ink"], 900, "center", alpha=0.6)
        if self.editing != "note":
            words = self.settings["note"]
            ctx.save()
            ctx.rectangle(x + 8, y + 30, w - 16, h - 38)
            ctx.clip()
            text(ctx, x + w / 2, y + 36, words or "click to write", 13, c["ink"], 800, "center", width=w - 28, wrap=True,
                 alpha=1 if words else 0.45)
            ctx.restore()
        self.canvas.hit(x + 6, y + 6, w - 12, h - 12, lambda: self.edit("note"))

    def draw_picture(self, ctx, c, x, y, w, h):
        inside_w, inside_h = int(w) - 16, int(h) - 16
        path = self.settings["picture"]
        try:
            picture = cover(path if path and os.path.exists(path) else self.settings["wallpaper"], inside_w, inside_h)
        except GLib.Error:
            picture = None
        ctx.save()
        ctx.translate(x + w / 2, y + h / 2)
        self.body(ctx, c, -w / 2, -h / 2, w, h, "#ffffff", r=6)
        if picture:
            ctx.set_source_surface(picture, -inside_w / 2, -inside_h / 2)
            ctx.get_source().set_filter(cairo.FILTER_GOOD)
            rounded(ctx, -inside_w / 2, -inside_h / 2, inside_w, inside_h, 3)
            ctx.fill()
        ctx.restore()
        self.canvas.hit(x, y, w, h, self.choose_picture)

    def choose_picture(self):
        path = self.shell.choose_picture("Choose a picture for the sticker")
        if path:
            self.settings.set("picture", path)

    def draw_playing(self, ctx, c, x, y, w, h):
        track = self.shell.player.track
        if not track:
            if not self.arrange.active:
                return
            # Shown while arranging, so that its place can be chosen before anything plays.
            track = dict(title="Now playing", artist="Music shows here", playing=False)
        self.body(ctx, c, x, y, w, h, r=18)
        sticker(ctx, c, x + 12, y + 12, 46, 46, c["accent"], r=12, lift=0)
        icon(ctx, "audio-x-generic-symbolic", x + 23, y + 23, 24, c["ink"])
        text(ctx, x + 70, y + 13, track["title"], 15, c["ink"], 900, width=w - 210)
        text(ctx, x + 70, y + 37, track["artist"], 12, c["ink"], 700, width=w - 210, alpha=0.75)
        controls = [("media-skip-backward-symbolic", "Previous"),
                    ("media-playback-pause-symbolic" if track["playing"] else "media-playback-start-symbolic", "PlayPause"),
                    ("media-skip-forward-symbolic", "Next")]
        for i, (symbol, action) in enumerate(controls):
            self.button(ctx, c, x + w - 128 + i * 40, y + 19, 32, 30, "", lambda a=action: self.shell.player.send(a),
                        c["accent"] if i == 1 else None, symbol)
