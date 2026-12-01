"""Writes the window borders and notifications in the desktop's colours."""
import subprocess
from pathlib import Path

from gi.repository import GLib

BUTTONS = dict(
    close=["x.....x", ".x...x.", "..x.x..", "...x...", "..x.x..", ".x...x.", "x.....x"],
    max=["xxxxxxx", "xxxxxxx", "x.....x", "x.....x", "x.....x", "x.....x", "xxxxxxx"],
    iconify=[".......", ".......", ".......", ".......", ".......", "xxxxxxx", "xxxxxxx"],
)


def xbm(rows):
    width = len(rows[0])
    data = [sum(1 << i for i, mark in enumerate(row) if mark == "x") for row in rows]
    return (f"#define b_width {width}\n#define b_height {len(rows)}\n"
            f"static char b_bits[] = {{{', '.join(hex(v) for v in data)}}};\n")


def stylesheet(c):
    """The look of ordinary windows, menus and buttons, as GTK style rules."""
    ink, paper, accent, soft = c["ink"], c["paper"], c["accent"], c["soft"]
    return f"""
window, dialog, .background {{ background-color: {paper}; color: {ink}; }}
headerbar, menubar, toolbar, notebook > header, statusbar, .sidebar, placessidebar list {{ background: {soft}; color: {ink}; }}
menu, popover, .context-menu {{ background: {paper}; color: {ink}; border: 2px solid {ink}; }}
menuitem:hover, row:selected, *:selected {{ background-color: {accent}; color: {ink}; }}
/* GTK keeps a menu's entries inside its padding but not inside its border, which the highlight of an
   entry would otherwise cover. */
menu, .context-menu {{ padding: 5px; }}
menu menuitem {{ padding: 6px 12px; border-radius: 8px; font-weight: bold; }}
menu menuitem:disabled, menu menuitem:disabled label {{ color: alpha({ink}, 0.6); }}
menu separator {{ background: alpha({ink}, 0.35); min-height: 2px; margin: 3px 8px; }}
button {{ background: {paper}; color: {ink}; border: 2px solid {ink}; border-radius: 10px; box-shadow: 0 2px {ink}; text-shadow: none; }}
button:hover {{ background: {soft}; }}
button:active, button:checked {{ background: {accent}; box-shadow: none; }}
headerbar button.titlebutton, toolbar button, notebook tab button {{ box-shadow: none; }}
entry {{ border: 2px solid {ink}; border-radius: 10px; }}
/* Square: nothing blends window edges here, so rounded ones show black at the corners. */
tooltip, tooltip.background, tooltip decoration {{ background: {paper}; border: 2px solid {ink}; border-radius: 0; box-shadow: none; }}
tooltip *, tooltip label {{ background: transparent; color: {ink}; text-shadow: none; font-weight: bold; }}
"""


def applications(c):
    """Colours ordinary programs, and the terminals."""
    accent = c["accent"]
    folder = Path(GLib.get_user_config_dir()) / "gtk-3.0"
    folder.mkdir(parents=True, exist_ok=True)
    (folder / "gtk.css").write_text(stylesheet(c))
    shades = ["#3b3048", "#ff8fa3", "#a9e5b0", "#ffe29a", "#a8c7fa", "#f5a9d0", "#9fe3e3", "#f3e9f5",
              "#6d6080", "#ffb3c1", "#c5f2ca", "#ffefc2", "#c9dcff", "#ffcbe5", "#c6f3f3", "#ffffff"]
    kitty(c, shades)
    for key, value in (("color-background", c["bar"]), ("color-foreground", "#fdeef6"), ("color-cursor", accent),
                       ("color-palette", ";".join(shades))):
        subprocess.run(["xfconf-query", "-c", "xfce4-terminal", "-p", "/" + key, "-n", "-t", "string", "-s", value],
                       check=False, capture_output=True)
    subprocess.run(["xfconf-query", "-c", "xfce4-terminal", "-p", "/font-name", "-n", "-t", "string", "-s", "Noto Sans Mono 10"],
                   check=False, capture_output=True)


def kitty(c, shades):
    """The same colours for kitty, which reads them from its own file."""
    lines = [f"background {c['bar']}", "foreground #fdeef6", f"cursor {c['accent']}"]
    lines += [f"color{i} {shade}" for i, shade in enumerate(shades)]
    folder = Path(GLib.get_user_config_dir()) / "kitty"
    folder.mkdir(parents=True, exist_ok=True)
    (folder / "theme.conf").write_text("\n".join(lines) + "\n")


def write(c):
    folder = Path.home() / ".themes" / "Sticker" / "openbox-3"
    folder.mkdir(parents=True, exist_ok=True)
    for name, rows in BUTTONS.items():
        (folder / f"{name}.xbm").write_text(xbm(rows))
    ink, paper, accent, soft = c["ink"], c["paper"], c["accent"], c["soft"]
    lines = {
        "border.width": 3, "border.color": ink, "padding.width": 9, "padding.height": 6,
        "window.client.padding.width": 0, "window.handle.width": 0, "window.label.text.justify": "center",
        "window.active.title.bg": "flat solid", "window.active.title.bg.color": accent,
        "window.inactive.title.bg": "flat solid", "window.inactive.title.bg.color": soft,
        "window.active.title.separator.color": ink, "window.inactive.title.separator.color": ink,
        "window.active.label.bg": "parentrelative", "window.inactive.label.bg": "parentrelative",
        "window.active.label.text.color": ink, "window.inactive.label.text.color": ink,
        "window.active.button.unpressed.bg": "flat solid border", "window.active.button.unpressed.bg.color": paper,
        "window.active.button.unpressed.bg.border.color": ink, "window.active.button.unpressed.image.color": ink,
        "window.active.button.hover.bg": "flat solid border", "window.active.button.hover.bg.color": soft,
        "window.active.button.hover.bg.border.color": ink, "window.active.button.hover.image.color": ink,
        "window.active.button.pressed.bg": "flat solid border", "window.active.button.pressed.bg.color": ink,
        "window.active.button.pressed.bg.border.color": ink, "window.active.button.pressed.image.color": paper,
        "window.inactive.button.unpressed.bg": "parentrelative", "window.inactive.button.unpressed.image.color": ink,
        "menu.border.width": 3, "menu.border.color": ink, "menu.items.bg": "flat solid", "menu.items.bg.color": paper,
        "menu.items.text.color": ink, "menu.items.active.bg": "flat solid", "menu.items.active.bg.color": accent,
        "menu.items.active.text.color": ink, "menu.title.bg": "flat solid", "menu.title.bg.color": accent,
        "menu.title.text.color": ink, "osd.bg": "flat solid", "osd.bg.color": paper, "osd.label.text.color": ink,
        "osd.border.width": 3, "osd.border.color": ink,
    }
    (folder / "themerc").write_text("".join(f"{key}: {value}\n" for key, value in lines.items()))
    applications(c)
    dunst = Path(GLib.get_user_config_dir()) / "dunst"
    dunst.mkdir(parents=True, exist_ok=True)
    (dunst / "dunstrc").write_text(
        f'[global]\nfont = Nunito Bold 10\norigin = top-right\noffset = 60x12\nwidth = 300\nframe_width = 3\n'
        f'frame_color = "{ink}"\ncorner_radius = 0\npadding = 12\nhorizontal_padding = 14\nicon_theme = Papirus\n'
        f'enable_recursive_icon_lookup = true\n'
        + "".join(f'[urgency_{u}]\nbackground = "{paper}"\nforeground = "{ink}"\n' for u in ("low", "normal", "critical")))
