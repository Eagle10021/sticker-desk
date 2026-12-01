#!/usr/bin/env python3
"""Draws the boot menu's theme in the desktop's colours: run inside the installed system.

Usage: grub-theme.py WALLPAPER FOLDER [CONFIG.json]
"""
import json
import subprocess
import sys
from pathlib import Path

sys.path.insert(0, "/usr/local/share/sticker-desk")
from PIL import Image, ImageDraw, ImageFont, ImageOps

import look
import material

wallpaper, folder = sys.argv[1], Path(sys.argv[2])
chosen = dict(look.DEFAULTS)
if len(sys.argv) > 3 and Path(sys.argv[3]).exists():
    chosen.update(json.loads(Path(sys.argv[3]).read_text()))
if chosen["wallpaper"] and Path(chosen["wallpaper"]).exists():
    wallpaper = chosen["wallpaper"]
colours = None
if chosen["palette"] == "Wallpaper":
    colours = material.colours(wallpaper, chosen["seed"], chosen["variant"], chosen["dark"])
c = colours or look.PALETTES.get(chosen["palette"], look.PALETTES["Blossom"])
folder.mkdir(parents=True, exist_ok=True)
BIG = 4  # drawn four times as large and shrunk, for smooth edges


def font(size):
    face = ImageFont.truetype("/usr/local/share/fonts/nunito.ttf", size * BIG)
    face.set_variation_by_name("Black")
    return face


def box(draw, area, radius, fill, line, width=3, lift=5):
    """A sticker: a solid edge below, then paper with an inked outline."""
    x0, y0, x1, y1 = (v * BIG for v in area)
    draw.rounded_rectangle((x0, y0 + lift * BIG, x1, y1 + lift * BIG), radius * BIG, fill=line)
    draw.rounded_rectangle((x0, y0, x1, y1), radius * BIG, fill=fill, outline=line, width=width * BIG)


back = ImageOps.fit(Image.open(wallpaper).convert("RGB"), (1024, 768), centering=(0.5, 0.25)).resize((1024 * BIG, 768 * BIG))
draw = ImageDraw.Draw(back)
box(draw, (212, 150, 812, 618), 44, c["paper"], c["ink"], 4, 8)
box(draw, (252, 180, 772, 262), 26, c["accent"], c["ink"], 3, 0)
draw.text((512 * BIG, 221 * BIG), "Where to today?", font=font(38), fill=c["ink"], anchor="mm")
draw.text((512 * BIG, 590 * BIG), "arrows to choose  ·  enter to start", font=font(17), fill=c["ink"], anchor="mm")
back.resize((1024, 768), Image.LANCZOS).save(folder / "background.png")

# The two kinds of menu row, each cut into the nine pieces GRUB stretches between.
CORNER = 20
for name, fill, line in (("item", c["soft"], c["ink"]), ("chosen", c["accent"], c["ink"])):
    row = Image.new("RGBA", (96 * BIG, 54 * BIG), (0, 0, 0, 0))
    box(ImageDraw.Draw(row), (1, 1, 95, 48), CORNER - 2, fill, line, 3 if name == "chosen" else 2, 5 if name == "chosen" else 3)
    row = row.resize((96, 54), Image.LANCZOS)
    xs, ys = (0, CORNER, 96 - CORNER, 96), (0, CORNER, 54 - CORNER, 54)
    for j, down in enumerate(("n", "c", "s")):
        for i, across in enumerate(("w", "c", "e")):
            piece = {"nw": "nw", "nc": "n", "ne": "ne", "cw": "w", "cc": "c", "ce": "e", "sw": "sw", "sc": "s", "se": "se"}[down + across]
            row.crop((xs[i], ys[j], xs[i + 1], ys[j + 1])).save(folder / f"{name}_{piece}.png")

for size in (14, 18):
    subprocess.run(["grub-mkfont", "-s", str(size), "-o", str(folder / f"noto-bold-{size}.pf2"),
                    "/usr/share/fonts/truetype/noto/NotoSans-Bold.ttf"], check=True)

(folder / "theme.txt").write_text(f'''title-text: ""
desktop-image: "background.png"
terminal-font: "Noto Sans Bold 14"

+ boot_menu {{
  left = 272
  top = 288
  width = 480
  height = 236
  item_font = "Noto Sans Bold 18"
  item_color = "{c['ink']}"
  selected_item_color = "{c['ink']}"
  item_height = 30
  item_padding = 18
  item_spacing = 40
  icon_width = 0
  item_icon_space = 0
  item_pixmap_style = "item_*.png"
  selected_item_pixmap_style = "chosen_*.png"
}}

+ label {{
  id = "__timeout__"
  left = 212
  top = 540
  width = 600
  align = "center"
  color = "{c['ink']}"
  font = "Noto Sans Bold 14"
  text = "Starting by itself in %d seconds"
}}
''')
print("boot menu theme written to", folder)
