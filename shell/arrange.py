"""Moving, resizing, tilting and decorating the desktop: hold an empty spot or a card, then drag."""
import math
import random

import anim
import decor
from look import rounded, source, sticker, text

# These cards lay their contents out again at any width and height; the others grow in proportion.
FREE = dict(todo=((180, 160), (420, 620)), note=((120, 96), (440, 440)), picture=((90, 90), (440, 440)))
SCALE = (0.65, 1.8)
STICKER_SIZE = (24, 230)
SNAP = 8
EDGE = 6
BAR_WIDTHS = (28, 64)
DOT = 13


def turned(point, centre, degrees):
    a = math.radians(degrees)
    dx, dy = point[0] - centre[0], point[1] - centre[1]
    return centre[0] + dx * math.cos(a) - dy * math.sin(a), centre[1] + dx * math.sin(a) + dy * math.cos(a)


class Arrange:
    def __init__(self, desk):
        self.desk, self.settings = desk, desk.settings
        self.active = False
        self.tray = False    # whether the stickers to add are laid out
        self.drag = None     # (card name or ("sticker", id), what is done, pointer at start, state at start)
        self.now = None      # a dragged card's rectangle
        self.angle = 0.0     # a dragged card's tilt
        self.moving = None   # a dragged sticker as it is just now

    def start(self):
        if not self.active:
            self.active = True
            self.desk.end_editing()
            self.desk.apply_visibility()
            self.desk.redraw()

    def finish(self):
        if self.active:
            self.active, self.tray, self.drag, self.moving = False, False, None, None
            self.desk.place_boxes()
            self.desk.apply_visibility()
            self.desk.redraw()
            self.desk.arrive()

    def reset(self):
        """Every card back to its first place, size and tilt."""
        self.settings["layout"] = {}
        self.settings["styles"] = {name: {k: v for k, v in style.items() if k != "tilt"}
                                   for name, style in self.settings["styles"].items()}
        self.settings.save(tell=False)
        self.desk.place_boxes()
        self.desk.redraw()

    def shown(self):
        return [n for n, on in self.settings["widgets"].items() if on and n in self.desk.places]

    def sticker(self, key):
        """The sticker being dragged, if it is this one."""
        return self.moving if self.moving and self.moving["id"] == key else None

    # Where things and their dots are.

    def rectangle(self, name):
        """Where a card is just now: under the pointer while it is being dragged."""
        dragged = self.drag and self.drag[0] == name and self.drag[1] != "tilt"
        return self.now if dragged else self.desk.place(name)

    def tilt(self, name):
        dragged = self.drag and self.drag[0] == name and self.drag[1] == "tilt"
        return self.angle if dragged else self.desk.style(name)["tilt"]

    def card_dots(self, name):
        x, y, w, h = self.rectangle(name)
        centre = (x + w / 2, y + h / 2)
        corners = dict(size=(x + w - 4, y + h - 4), tilt=(x + w - 4, y + 4), style=(x + 4, y + 4))
        return {what: turned(p, centre, self.tilt(name)) for what, p in corners.items()}

    def sticker_dots(self, item):
        centre = (item["x"], item["y"])
        reach = item["size"] * 0.58
        return dict(grow=turned((item["x"] + reach, item["y"] + reach), centre, item["angle"]),
                    remove=turned((item["x"] - reach, item["y"] - reach), centre, item["angle"]))

    def bar_dot(self, side):
        left, right = self.desk.edges()
        return (left + 11 if side == "left" else self.desk.wide - right - 11), self.desk.tall - 112

    # The pointer.

    def press(self, event):
        """Takes hold of what is under the pointer; False leaves the press to the buttons."""
        for x, y, w, h, *_ in self.desk.canvas.hits:
            if x <= event.x <= x + w and y <= event.y <= y + h:
                return False
        point = (event.x, event.y)

        def near(dot):
            return math.hypot(point[0] - dot[0], point[1] - dot[1]) <= DOT + 7

        for side in ("left", "right"):
            if near(self.bar_dot(side)):
                self.drag = (("bar", side), "widen", point, self.desk.shell.bars[side].width())
                return True
        stickers = list(reversed(self.settings["stickers"]))
        for item in stickers:
            dots = self.sticker_dots(item)
            if near(dots["remove"]):
                self.settings["stickers"] = [s for s in self.settings["stickers"] if s["id"] != item["id"]]
                self.settings.save(tell=False)
                self.desk.bursts.at(item["x"], item["y"], "sparkles")
                self.desk.canvas.queue_draw()
                return True
            if near(dots["grow"]):
                return self.take(("sticker", item["id"]), "grow", point, item)
        # Dots before bodies, so that one lying over a neighbouring card still works for its own.
        for name in reversed(self.shown()):
            for what, dot in self.card_dots(name).items():
                if near(dot):
                    if what == "style":
                        self.desk.shell.panel("style", name)
                        return True
                    self.angle = self.desk.style(name)["tilt"]
                    self.now = self.desk.place(name)
                    return self.take(name, what, point, (self.now, self.angle))
        for item in stickers:
            if math.hypot(point[0] - item["x"], point[1] - item["y"]) <= item["size"] * 0.6:
                return self.take(("sticker", item["id"]), "move", point, item)
        for name in reversed(self.shown()):
            x, y, w, h = self.desk.place(name)
            ux, uy = turned(point, (x + w / 2, y + h / 2), -self.desk.style(name)["tilt"])
            if x <= ux <= x + w and y <= uy <= y + h:
                self.angle = self.desk.style(name)["tilt"]
                self.now = (x, y, w, h)
                return self.take(name, "move", point, (self.now, self.angle))
        return True

    def take(self, name, what, point, state):
        if isinstance(name, tuple):
            state = dict(state)
            self.moving = dict(state)
        self.drag = (name, what, point, state)
        self.desk.canvas.queue_draw()
        return True

    def motion(self, event):
        if not self.drag:
            return
        name, what, (px, py), state = self.drag
        dx, dy = event.x - px, event.y - py
        wide, tall = self.desk.wide, self.desk.tall
        left, right = self.desk.edges()

        def snap(value):
            return round(value / SNAP) * SNAP

        if what == "widen":
            side = name[1]
            width = round(max(BAR_WIDTHS[0], min(BAR_WIDTHS[1], state + (dx if side == "left" else -dx))) / 2) * 2
            if width != self.desk.shell.bars[side].width():
                self.settings["bars"] = {**self.settings["bars"], side: width}
                self.desk.shell.bars[side].fit()
                self.desk.redraw()
            return
        if isinstance(name, tuple):
            if what == "move":
                self.moving = {**state, "x": round(min(max(state["x"] + dx, 0), wide)), "y": round(min(max(state["y"] + dy, 0), tall))}
            else:
                # One dot both sizes and turns a sticker, like two fingers on a phone.
                before = (px - state["x"], py - state["y"])
                after = (event.x - state["x"], event.y - state["y"])
                grown = math.hypot(*after) / max(1.0, math.hypot(*before))
                turn = math.degrees(math.atan2(after[1], after[0]) - math.atan2(before[1], before[0]))
                self.moving = {**state, "size": round(min(max(state["size"] * grown, STICKER_SIZE[0]), STICKER_SIZE[1])),
                               "angle": round((state["angle"] + turn + 180) % 360 - 180)}
        else:
            (x, y, w, h), angle = state
            if what == "move":
                self.now = (min(max(snap(x + dx), left), wide - right - w), min(max(snap(y + dy), EDGE), tall - EDGE - h), w, h)
            elif what == "tilt":
                centre = (x + w / 2, y + h / 2)
                turn = math.degrees(math.atan2(event.y - centre[1], event.x - centre[0]) - math.atan2(py - centre[1], px - centre[0]))
                turn = (turn + 180) % 360 - 180
                new = max(-decor.MOST_TILT, min(decor.MOST_TILT, round((angle + turn) * 2) / 2))
                self.angle = 0.0 if abs(new) <= 1 else new  # settles upright when nearly there
            else:
                # The drag is measured along the card's own sides.
                dx, dy = turned((dx, dy), (0, 0), -angle)
                if name in FREE:
                    (least_w, least_h), (most_w, most_h) = FREE[name]
                    self.now = (x, y, min(max(snap(w + dx), least_w), most_w, wide - right - x),
                                min(max(snap(h + dy), least_h), most_h, tall - EDGE - y))
                else:
                    base_w, base_h = self.desk.places[name][2:]
                    scale = max((w + dx) / base_w, (h + dy) / base_h)
                    room = min((wide - right - x) / base_w, (tall - EDGE - y) / base_h)
                    scale = max(SCALE[0], min(round(scale * 20) / 20, SCALE[1], room))
                    self.now = (x, y, round(base_w * scale), round(base_h * scale))
        self.desk.canvas.queue_draw()

    def release(self):
        if not self.drag:
            return
        name, what, _, state = self.drag
        self.drag = None
        if what == "widen":
            self.settings.save(tell=False)
            self.desk.shell.bars[name[1]].reserve()
            self.desk.place_boxes()
        elif isinstance(name, tuple):
            moved, self.moving = self.moving, None
            self.settings["stickers"] = [moved if s["id"] == moved["id"] else s for s in self.settings["stickers"]]
            self.settings.save(tell=False)
            self.desk.stuck.pop(moved["id"], None)
        else:
            before, angle = state
            if what == "tilt" and self.angle != angle:
                styles = dict(self.settings["styles"])
                styles[name] = {**self.desk.style(name), "tilt": self.angle}
                self.settings["styles"] = styles
                self.settings.save(tell=False)
            elif what != "tilt" and self.now != before:
                self.settings["layout"] = {**self.settings["layout"], name: list(self.now)}
                self.settings.save(tell=False)
            self.desk.place_boxes()
            self.desk.touch(name)
            self.desk.squish(name)
        self.desk.canvas.queue_draw()

    # Adding stickers.

    def add(self, kind, path=""):
        colour = ("accent", "warm", "soft")[len(self.settings["stickers"]) % 3]
        item = dict(id="%x" % random.getrandbits(32), kind=kind, path=path, colour=colour,
                    x=self.desk.wide // 2 + random.randint(-90, 90), y=self.desk.tall // 2 + random.randint(-60, 60),
                    size=130 if kind == "picture" else 60, angle=random.randint(-18, 18))
        self.settings["stickers"] = self.settings["stickers"] + [item]
        self.settings.save(tell=False)
        self.desk.bursts.at(item["x"], item["y"], "sparkles")
        self.desk.canvas.queue_draw()

    def add_picture(self):
        path = self.desk.shell.choose_picture("Choose a picture for a sticker")
        if path:
            self.add("picture", path)

    def toggle_tray(self):
        self.tray = not self.tray
        self.desk.canvas.queue_draw()

    # Drawing.

    def dot(self, ctx, c, x, y, mark, big=False):
        r = DOT * (1.25 if big else 1)
        ctx.new_sub_path()
        ctx.arc(x, y, r, 0, 2 * math.pi)
        source(ctx, c["accent"])
        ctx.fill_preserve()
        source(ctx, c["ink"])
        ctx.set_line_width(2.4)
        ctx.stroke()
        if mark == "size":
            ctx.move_to(x - 5, y - 5)
            ctx.line_to(x + 5, y + 5)
            for px, py, a in ((x - 5, y - 5, 1), (x + 5, y + 5, -1)):
                ctx.move_to(px + 5 * a, py)
                ctx.line_to(px, py)
                ctx.line_to(px, py + 5 * a)
        elif mark == "tilt":
            ctx.arc(x, y, 5.5, -0.3, 4.4)
            ctx.stroke()
            ctx.move_to(x + 2, y - 8)
            ctx.line_to(x + 6, y - 2)
            ctx.line_to(x - 0.5, y - 1)
        elif mark == "remove":
            for a in (1, -1):
                ctx.move_to(x - 4.5, y - 4.5 * a)
                ctx.line_to(x + 4.5, y + 4.5 * a)
        elif mark == "widen":
            ctx.move_to(x - 7, y)
            ctx.line_to(x + 7, y)
            for end, a in ((x - 7, 1), (x + 7, -1)):
                ctx.move_to(end + 4 * a, y - 4)
                ctx.line_to(end, y)
                ctx.line_to(end + 4 * a, y + 4)
        else:
            anim.star(ctx, x, y, 5, -math.pi / 2)
        ctx.stroke()

    def paint(self, ctx, c):
        """Outlines and dots over the cards and stickers, and the buttons."""
        def dashed(x, y, w, h, degrees):
            ctx.save()
            ctx.translate(x + w / 2, y + h / 2)
            ctx.rotate(math.radians(degrees))
            rounded(ctx, -w / 2 - 5, -h / 2 - 5, w + 10, h + 14, 18)
            source(ctx, c["ink"])
            ctx.set_line_width(2)
            ctx.set_dash([7, 6])
            ctx.stroke()
            ctx.restore()

        for name in self.shown():
            x, y, w, h = self.rectangle(name)
            dashed(x, y, w, h, self.tilt(name))
            for what, (px, py) in self.card_dots(name).items():
                self.dot(ctx, c, px, py, what, bool(self.drag and self.drag[:2] == (name, what)))
        for item in self.settings["stickers"]:
            item = self.sticker(item["id"]) or item
            dots = self.sticker_dots(item)
            self.dot(ctx, c, *dots["grow"], "size", bool(self.sticker(item["id"])))
            self.dot(ctx, c, *dots["remove"], "remove")
        for side in ("left", "right"):
            x, y = self.bar_dot(side)
            self.dot(ctx, c, x, y, "widen", bool(self.drag and self.drag[0] == ("bar", side)))
        middle = self.desk.wide / 2

        def button(x, y, w, label, press, fill):
            sticker(ctx, c, x, y, w, 30, fill, r=15, lift=2)
            text(ctx, x + w / 2, y + 6, label, 12, c["ink"], 900, "center")
            self.desk.canvas.hit(x, y, w, 30, press)

        sticker(ctx, c, middle - 205, 14, 410, 74, r=20)
        text(ctx, middle, 22, "Drag to move.  Dots resize, tilt, decorate and widen.", 12, c["ink"], 800, "center")
        button(middle - 191, 48, 122, "Put all back", self.reset, c["paper"])
        button(middle - 61, 48, 122, "Stickers", self.toggle_tray, c["soft"] if self.tray else c["paper"])
        button(middle + 69, 48, 122, "Done", self.finish, c["accent"])
        if self.tray:
            sticker(ctx, c, middle - 205, 98, 410, 62, r=20)
            for i, kind in enumerate(decor.STICKERS):
                x = middle - 178 + i * 46
                ctx.save()
                ctx.translate(x, 129)
                decor.sticker_shape(ctx, c, kind, 32, ("accent", "warm", "soft")[i % 3])
                ctx.restore()
                self.desk.canvas.hit(x - 22, 106, 44, 46, lambda k=kind: self.add(k))
            button(middle + 132, 114, 62, "Photo", self.add_picture, c["accent"])
