"""Material You: the desktop's colours taken from the wallpaper, with Google's own colour algorithm."""
import json
import os
from pathlib import Path

import gi

gi.require_version("GdkPixbuf", "2.0")
from gi.repository import GdkPixbuf, GLib  # noqa: E402

try:
    from materialyoucolor.hct import Hct
    from materialyoucolor.quantize import QuantizeCelebi
    from materialyoucolor.scheme.scheme_expressive import SchemeExpressive
    from materialyoucolor.scheme.scheme_tonal_spot import SchemeTonalSpot
    from materialyoucolor.scheme.scheme_vibrant import SchemeVibrant
    from materialyoucolor.score.score import Score
    available = True
except ImportError:
    available = False

VARIANTS = ["Tonal", "Vibrant", "Expressive"]
CACHE = Path(GLib.get_user_cache_dir()) / "sticker-desk" / "material.json"
_known = None


def _load():
    global _known
    if _known is None:
        try:
            _known = json.loads(CACHE.read_text())
        except (OSError, ValueError):
            _known = {}
    return _known


def _store():
    CACHE.parent.mkdir(parents=True, exist_ok=True)
    CACHE.write_text(json.dumps(_known))


def seeds(wallpaper):
    """Up to four source colours of a picture, the most fitting first, as 0xAARRGGBB numbers."""
    if not available:
        return []
    try:
        key = f"seeds|{wallpaper}|{int(os.path.getmtime(wallpaper))}"
        known = _load()
        if key not in known:
            picture = GdkPixbuf.Pixbuf.new_from_file_at_scale(wallpaper, 112, 112, False)
            data, step, row = picture.get_pixels(), picture.get_n_channels(), picture.get_rowstride()
            pixels = []
            for y in range(picture.get_height()):
                for x in range(picture.get_width()):
                    at = y * row + x * step
                    pixels.append([data[at], data[at + 1], data[at + 2], 255])
            known[key] = Score.score(QuantizeCelebi(pixels, 128))[:4]
            _store()
        return known[key]
    except (OSError, GLib.Error):
        return []


def colours(wallpaper, choice=0, variant="Tonal", dark=False):
    """The desktop's six colours for one of the wallpaper's source colours, or None without the library."""
    found = seeds(wallpaper)
    if not found:
        return None
    seed = found[choice % len(found)]
    key = f"scheme|{seed}|{variant}|{int(dark)}"
    known = _load()
    if key not in known:
        kind = {"Vibrant": SchemeVibrant, "Expressive": SchemeExpressive}.get(variant, SchemeTonalSpot)
        scheme = kind(Hct.from_int(seed), dark, 0.0)

        def tone(palette, value):
            return "#%06x" % (getattr(scheme, palette + "_palette").tone(value) & 0xFFFFFF)

        if dark:
            roles = dict(paper=("neutral_variant", 16), ink=("primary", 92), accent=("primary", 38),
                         soft=("secondary", 28), warm=("tertiary", 32), bar=("neutral_variant", 7))
        else:
            roles = dict(paper=("primary", 97), ink=("primary", 15), accent=("primary", 82),
                         soft=("secondary", 90), warm=("tertiary", 88), bar=("primary", 18))
        known[key] = {name: tone(*role) for name, role in roles.items()}
        _store()
    return known[key]
