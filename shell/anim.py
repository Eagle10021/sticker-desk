"""A small animation clock. Nothing runs, and nothing is redrawn, unless something is moving."""
import math
import random
from pathlib import Path

from gi.repository import GLib

FRAME = 16  # milliseconds: sixty frames a second; the R51 keeps up with pop-ups (measured 2026-12-07)

motion = "full"  # "full", "calm" or "off"
_running = {}
_timer = 0


def back(t):
    """Runs past the end and settles back, the bounce of a sticker being pressed down."""
    if motion != "full":
        return ease(t)
    t -= 1
    return 1 + t * t * (2.9 * t + 1.9)


def ease(t):
    return 1 - (1 - t) ** 3


def run(key, millis, update, done=None, delay=0):
    """Calls update with 0...1 over the given time; a new run under the same key replaces the old one."""
    global _timer
    if motion == "off":
        _running.pop(key, None)
        update(1.0)
        if done:
            done()
        return
    if motion == "calm":
        millis, delay = millis * 0.7, delay * 0.4
    _running[key] = [GLib.get_monotonic_time() + delay * 1000, millis * 1000, update, done]
    update(0.0)
    if not _timer:
        _timer = GLib.timeout_add(FRAME, _step)


# With ~/.cache/sticker-desk/anim-debug present, each finished movement's frame rate is written to
# anim.log beside it.
_LOG = Path(GLib.get_user_cache_dir()) / "sticker-desk"
_frames = {}


def _measured(key, now, finished):
    if not (_LOG / "anim-debug").exists():
        return
    first, count = _frames.setdefault(key, [now, 0])
    _frames[key][1] = count + 1
    if finished:
        del _frames[key]
        seconds = (now - first) / 1e6
        with open(_LOG / "anim.log", "a") as log:
            log.write(f"{key}: {count + 1} frames in {seconds * 1000:.0f} ms = {(count + 1) / max(seconds, 1e-3):.1f} fps\n")


def _step():
    global _timer
    now = GLib.get_monotonic_time()
    for key, item in list(_running.items()):
        start, length, update, done = item
        if now < start:
            continue
        t = min(1.0, (now - start) / length)
        try:
            update(t)
            _measured(key, now, t >= 1)
            if t >= 1 and _running.get(key) is item:
                del _running[key]
                if done:
                    done()
        except Exception as error:  # a panel closed mid-movement must not stop the others
            print("animation", key, error)
            _running.pop(key, None)
    if _running:
        return True
    _timer = 0
    return False


def heart(ctx, x, y, size):
    ctx.new_sub_path()
    ctx.move_to(x, y + size * 0.9)
    ctx.curve_to(x - size * 1.5, y - size * 0.1, x - size * 0.7, y - size * 1.2, x, y - size * 0.35)
    ctx.curve_to(x + size * 0.7, y - size * 1.2, x + size * 1.5, y - size * 0.1, x, y + size * 0.9)
    ctx.close_path()


def star(ctx, x, y, size, turn=0.0):
    """A four-pointed sparkle."""
    ctx.new_sub_path()
    for i in range(8):
        angle = turn + i * math.pi / 4
        reach = size * 1.25 if i % 2 == 0 else size * 0.42
        point = (x + math.cos(angle) * reach, y + math.sin(angle) * reach)
        if i == 0:
            ctx.move_to(*point)
        else:
            ctx.line_to(*point)
    ctx.close_path()


class Burst:
    """A handful of hearts or sparkles flying up from a point, redrawing only the patch they cross."""
    REACH = 74

    def __init__(self, widget, effects, key):
        self.widget, self.effects, self.key = widget, effects, key
        self.live = []

    def at(self, x, y, kind, count=7):
        if motion != "full" or kind == "none":
            return
        bits = []
        for i in range(count):
            angle = -math.pi / 2 + (i - (count - 1) / 2) * 0.42 + random.uniform(-0.15, 0.15)
            bits.append((angle, random.uniform(34, 58), random.uniform(4.5, 7.5), random.randrange(3)))
        entry = [x, y, kind, bits, 0.0]
        self.live.append(entry)

        def update(t):
            entry[4] = t
            self.widget.queue_draw_area(int(x - self.REACH), int(y - self.REACH), self.REACH * 2, self.REACH * 2)

        def done():
            if entry in self.live:
                self.live.remove(entry)
            update(1.0)

        run((self.key, id(entry)), 650, update, done)

    def paint(self, ctx, colours, source):
        for x, y, kind, bits, t in self.live:
            for number, (angle, distance, size, shade) in enumerate(bits):
                far = distance * ease(t)
                px, py = x + math.cos(angle) * far, y + math.sin(angle) * far + 26 * t * t
                scale = size * (min(1, t * 4) if t < 0.7 else max(0, (1 - t) / 0.3))
                if scale < 0.5:
                    continue
                shape = ("hearts", "sparkles", "stars", "bubbles")[number % 4] if kind == "confetti" else kind
                if shape == "sparkles":
                    star(ctx, px, py, scale, angle + t * 2)
                elif shape == "stars":
                    ctx.new_sub_path()
                    for i in range(10):
                        turn = t * 3 + i * math.pi / 5
                        reach = scale * (1.25 if i % 2 == 0 else 0.6)
                        ctx.line_to(px + math.cos(turn) * reach, py + math.sin(turn) * reach)
                    ctx.close_path()
                elif shape == "bubbles":
                    ctx.new_sub_path()
                    ctx.arc(px, py, scale, 0, 2 * math.pi)
                else:
                    heart(ctx, px, py, scale)
                source(ctx, colours[("accent", "warm", "soft")[shade]], 0.55 if shape == "bubbles" else 1.0)
                ctx.fill_preserve()
                source(ctx, colours["ink"])
                ctx.set_line_width(1.4)
                ctx.stroke()
