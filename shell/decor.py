"""The scrapbook trimmings, matching the phone launcher's: shaped and patterned cards, washi tape,
charms, die-cut stickers and a little tilt."""
import math

import cairo

import anim
from look import rounded, source

CHOICES = dict(
    edge=["Rounded", "Scalloped", "Wavy", "Cloud"],
    line=["Solid", "Dotted", "Dashed"],
    fill=["Plain", "Dots", "Stripes", "Grid", "Hearts", "Lines"],
    tape=["None", "Top", "Corners"],
    charm=["None", "Heart", "Star", "Sparkle"],
)
PLAIN = dict(edge="Rounded", line="Solid", fill="Plain", tape="None", charm="None", tilt=0.0)


def _style(**chosen):
    return {**PLAIN, **chosen}


# The look each card starts with.
SCRAPBOOK = dict(
    profile=_style(edge="Scalloped", fill="Dots", tape="Top", charm="Sparkle", tilt=1.5),
    clock=_style(tape="Corners", tilt=-1.5),
    weather=_style(edge="Cloud", tilt=-2.0),
    calendar=_style(fill="Grid", tape="Top", tilt=1.5),
    palette=_style(edge="Wavy", charm="Star", tilt=-1.5),
    todo=_style(fill="Lines", tape="Top", charm="Heart", tilt=1.0),
    note=_style(fill="Lines", tape="Top", tilt=-3.5),
    picture=_style(tape="Corners", tilt=-4.0),
    playing=_style(line="Dashed", fill="Hearts", charm="Heart", tilt=0.5),
)
MOST_TILT = 15.0

STICKERS = ["heart", "star", "sparkle", "flower", "clover", "bow", "cloud"]
FIRST_STICKERS = [
    dict(id="a", kind="heart", x=318, y=46, size=50, angle=-14, colour="accent"),
    dict(id="b", kind="sparkle", x=700, y=58, size=44, angle=8, colour="warm"),
    dict(id="c", kind="clover", x=316, y=494, size=46, angle=18, colour="soft"),
    dict(id="d", kind="flower", x=708, y=700, size=54, angle=-8, colour="accent"),
]


def mix(first, second, share):
    a = [int(first[i:i + 2], 16) for i in (1, 3, 5)]
    b = [int(second[i:i + 2], 16) for i in (1, 3, 5)]
    return "#%02x%02x%02x" % tuple(round(x + (y - x) * share) for x, y in zip(a, b))


def dark_of(c):
    """The darker of the palette's line and bar colours, for the solid edge under a card."""
    return c["ink"] if sum(int(c["ink"][i:i + 2], 16) for i in (1, 3, 5)) < 384 else c["bar"]


def outline(ctx, x, y, w, h, radius, edge):
    """A card's outline: rounded, or with scallops, waves or cloud bumps along a rounded run."""
    if edge == "Rounded":
        rounded(ctx, x, y, w, h, radius)
        return
    reach, period = {"Scalloped": (3, 15), "Cloud": (5, 34)}.get(edge, (3, 24))
    x0, y0, x1, y1 = x + reach, y + reach, x + w - reach, y + h - reach
    r = max(0, min(radius, (x1 - x0) / 2, (y1 - y0) / 2))
    across, down, arc = max(0, x1 - x0 - 2 * r), max(0, y1 - y0 - 2 * r), math.pi / 2 * r
    total = 2 * across + 2 * down + 4 * arc
    period = total / max(4, round(total / period))  # a whole number of bumps, so the outline meets itself

    def corner(cx, cy, start, s):
        t = start + (s / r if r else 0)
        return cx + r * math.cos(t), cy + r * math.sin(t), math.cos(t), math.sin(t)

    def at(s):
        runs = [(across, lambda s: (x0 + r + s, y0, 0, -1)), (arc, lambda s: corner(x1 - r, y0 + r, -math.pi / 2, s)),
                (down, lambda s: (x1, y0 + r + s, 1, 0)), (arc, lambda s: corner(x1 - r, y1 - r, 0, s)),
                (across, lambda s: (x1 - r - s, y1, 0, 1)), (arc, lambda s: corner(x0 + r, y1 - r, math.pi / 2, s)),
                (down, lambda s: (x0, y1 - r - s, -1, 0)), (arc, lambda s: corner(x0 + r, y0 + r, math.pi, s))]
        for length, point in runs:
            if s <= length:
                return point(s)
            s -= length
        return runs[-1][1](arc)

    ctx.new_sub_path()
    s = 0.0
    while s <= total:
        px, py, nx, ny = at(s)
        wave = math.sin(2 * math.pi * s / period) if edge == "Wavy" else 2 * abs(math.sin(math.pi * s / period)) - 1
        ctx.line_to(px + nx * reach * wave, py + ny * reach * wave)
        s += 1.5
    ctx.close_path()


def pattern(ctx, fill, x, y, w, h):
    """A faint pattern; the colour and the clip are already set."""
    if fill == "Dots":
        row, py = 0, y + 7
        while py < y + h:
            px = x + (7 if row % 2 == 0 else 14)
            while px < x + w:
                ctx.new_sub_path()
                ctx.arc(px, py, 1.8, 0, 2 * math.pi)
                px += 14
            py, row = py + 14, row + 1
        ctx.fill()
    elif fill == "Stripes":
        ctx.set_line_width(3)
        px = x - h
        while px < x + w:
            ctx.move_to(px, y + h)
            ctx.line_to(px + h, y)
            px += 13
        ctx.stroke()
    elif fill in ("Grid", "Lines"):
        ctx.set_line_width(1 if fill == "Grid" else 1.4)
        step = 16 if fill == "Grid" else 22
        if fill == "Grid":
            px = x + step
            while px < x + w:
                ctx.move_to(px, y)
                ctx.line_to(px, y + h)
                px += step
        py = y + (step if fill == "Grid" else step * 1.6)
        while py < y + h:
            ctx.move_to(x, py)
            ctx.line_to(x + w, py)
            py += step
        ctx.stroke()
    elif fill == "Hearts":
        row, py = 0, y + 15
        while py < y + h + 30:
            px = x + (15 if row % 2 == 0 else 30)
            while px < x + w + 30:
                anim.heart(ctx, px, py, 4.5)
                px += 30
            py, row = py + 30, row + 1
        ctx.fill()


def card(ctx, c, x, y, w, h, style, fill=None, radius=16, lift=4):
    """A card's body: solid edge below, paper, pattern and outline."""
    outline(ctx, x, y + lift, w, h, radius, style["edge"])
    source(ctx, dark_of(c))
    ctx.fill()
    outline(ctx, x, y, w, h, radius, style["edge"])
    source(ctx, fill or c["paper"])
    ctx.fill()
    if style["fill"] != "Plain":
        ctx.save()
        outline(ctx, x, y, w, h, radius, style["edge"])
        ctx.clip()
        source(ctx, c["ink"], 0.11)
        pattern(ctx, style["fill"], x, y, w, h)
        ctx.restore()
    outline(ctx, x, y, w, h, radius, style["edge"])
    source(ctx, c["ink"])
    ctx.save()
    if style["line"] == "Dotted":
        ctx.set_line_cap(cairo.LINE_CAP_ROUND)
        ctx.set_dash([0.1, 7])
        ctx.set_line_width(4)
    elif style["line"] == "Dashed":
        ctx.set_dash([9, 6])
        ctx.set_line_width(2.6)
    else:
        ctx.set_line_width(2.3)
    ctx.stroke()
    ctx.restore()


def tape(ctx, c, cx, cy, length, thick, degrees, colour):
    """Washi tape: a striped strip with torn ends."""
    ctx.save()
    ctx.translate(cx, cy)
    ctx.rotate(math.radians(degrees))
    left, right, top, bottom = -length / 2, length / 2, -thick / 2, thick / 2
    teeth, depth = 4, 3
    tooth = thick / teeth

    def strip():
        ctx.new_sub_path()
        ctx.move_to(left, top)
        ctx.line_to(right, top)
        for i in range(teeth):
            ctx.line_to(right - depth, top + tooth * (i + 0.5))
            ctx.line_to(right, top + tooth * (i + 1))
        ctx.line_to(left, bottom)
        for i in reversed(range(teeth)):
            ctx.line_to(left + depth, top + tooth * (i + 0.5))
            ctx.line_to(left, top + tooth * i)
        ctx.close_path()

    strip()
    source(ctx, mix(colour, c["ink"], 0.16), 0.93)
    ctx.fill()
    ctx.save()
    strip()
    ctx.clip()
    ctx.set_source_rgba(1, 1, 1, 0.45)
    ctx.set_line_width(3)
    px = left - thick
    while px < right:
        ctx.move_to(px, bottom)
        ctx.line_to(px + thick, top)
        px += 9
    ctx.stroke()
    ctx.restore()
    strip()
    source(ctx, c["ink"], 0.35)
    ctx.set_line_width(1.2)
    ctx.stroke()
    ctx.restore()


def five_star(ctx, x, y, size):
    ctx.new_sub_path()
    for i in range(10):
        angle = -math.pi / 2 + i * math.pi / 5
        reach = size if i % 2 == 0 else size * 0.48
        point = (x + math.cos(angle) * reach, y + math.sin(angle) * reach)
        ctx.line_to(*point) if i else ctx.move_to(*point)
    ctx.close_path()


def trim(ctx, c, style, x, y, w, h):
    """Tape and a charm, laid over the card's edge."""
    if style["tape"] == "Top":
        tape(ctx, c, x + w / 2, y + 1, min(86, w * 0.5), 22, -4, c["warm"])
    elif style["tape"] == "Corners":
        tape(ctx, c, x + 11, y + 11, 56, 18, -43, c["accent"])
        tape(ctx, c, x + w - 11, y + 11, 56, 18, 43, c["soft"])
    if style["charm"] != "None":
        ctx.save()
        ctx.translate(x + w - 7, y + 5)
        ctx.rotate(math.radians(12))
        if style["charm"] == "Heart":
            anim.heart(ctx, 0, 0, 11)
        elif style["charm"] == "Star":
            five_star(ctx, 0, 0, 14)
        else:
            anim.star(ctx, 0, 0, 12, -math.pi / 2)
        source(ctx, c["accent"])
        ctx.fill_preserve()
        source(ctx, c["ink"])
        ctx.set_line_width(2)
        ctx.stroke()
        ctx.restore()


def _shape(ctx, kind, r):
    if kind == "heart":
        anim.heart(ctx, 0, 0, r * 0.82)
    elif kind == "star":
        five_star(ctx, 0, r * 0.06, r)
    elif kind == "sparkle":
        anim.star(ctx, 0, 0, r * 0.8, -math.pi / 2)
    elif kind == "flower":
        for i in range(5):
            angle = -math.pi / 2 + i * 2 * math.pi / 5
            ctx.new_sub_path()
            ctx.arc(math.cos(angle) * r * 0.52, math.sin(angle) * r * 0.52, r * 0.46, 0, 2 * math.pi)
    elif kind == "clover":
        for i in range(4):
            ctx.save()
            ctx.rotate(i * math.pi / 2 + math.pi / 4)
            anim.heart(ctx, 0, -r * 0.48, r * 0.42)
            ctx.restore()
    elif kind == "bow":
        for side in (-1, 1):
            ctx.new_sub_path()
            ctx.move_to(0, 0)
            ctx.curve_to(side * r * 0.5, -r * 0.85, side * r * 1.15, -r * 0.65, side * r, 0)
            ctx.curve_to(side * r * 1.15, r * 0.65, side * r * 0.5, r * 0.85, 0, 0)
            ctx.close_path()
    else:  # cloud
        for cx, cy, size in ((-0.48, 0.12, 0.42), (0.02, -0.16, 0.56), (0.52, 0.14, 0.4), (0.02, 0.22, 0.44)):
            ctx.new_sub_path()
            ctx.arc(cx * r, cy * r, size * r, 0, 2 * math.pi)


def sticker_shape(ctx, c, kind, size, colour):
    """A die-cut sticker around the origin: white border, coloured shape, inked edge."""
    r = size / 2
    ctx.save()
    ctx.set_line_join(cairo.LINE_JOIN_ROUND)
    # Border and line are drawn first and half covered by the fill, so overlapping parts merge.
    for width, tint in ((size * 0.2 + 3, "#ffffff"), (4.4, c["ink"])):
        _shape(ctx, kind, r)
        source(ctx, tint)
        ctx.set_line_width(width)
        ctx.stroke()
    _shape(ctx, kind, r)
    source(ctx, c.get(colour, c["accent"]))
    ctx.fill()
    if kind in ("flower", "bow"):
        ctx.arc(0, 0, r * (0.28 if kind == "flower" else 0.22), 0, 2 * math.pi)
        source(ctx, c["warm"] if colour != "warm" else c["soft"])
        ctx.fill_preserve()
        source(ctx, c["ink"])
        ctx.set_line_width(2)
        ctx.stroke()
    ctx.restore()
