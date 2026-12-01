"""The taskbar: the pinned programs and whatever else has a window open, on the right bar."""
import os

from gi.repository import Gdk, Gtk

try:
    from gi.repository import Wnck
except ImportError:
    Wnck = None

import system

# Symbol, command, the start of the program's window class, and its name.
PINNED = [
    ("system-search-symbolic", "apps", "", "All apps"),
    ("firefox-esr", "firefox-esr", "firefox", "Firefox"),
    ("system-file-manager", "pcmanfm", "pcmanfm", "Files"),
    ("utilities-terminal", "xfce4-terminal", "xfce4-terminal", "Terminal"),
    ("geany", "geany", "geany", "Geany"),
    ("libreoffice-writer", "libreoffice --writer", "libreoffice", "Writer"),
    ("multimedia-video-player", "mpv --player-operation-mode=pseudo-gui", "mpv", "Videos"),
]


class Entry:
    """One place on the bar: a pinned program, or a running one, with its open windows."""

    def __init__(self, ident, symbol, command, name):
        self.id, self.symbol, self.command, self.name = ident, symbol, command, name
        self.windows = []


def classes(window):
    return [(name or "").lower() for name in (window.get_class_group_name(), window.get_class_instance_name())]


class Tasks:
    def __init__(self, shell):
        self.shell = shell

    def windows(self):
        """The open windows that belong on a taskbar, oldest first."""
        screen = self.shell.screen
        if not screen:
            return []
        kinds = (Wnck.WindowType.NORMAL, Wnck.WindowType.DIALOG)
        return [w for w in screen.get_windows()
                if w.get_window_type() in kinds and not w.is_skip_tasklist() and w.get_pid() != os.getpid()]

    def entries(self):
        """The pinned programs, then one entry for each other program that has a window."""
        found = [Entry(command, symbol, command, name) for symbol, command, _, name in PINNED]
        extra = {}
        for window in self.windows():
            names = classes(window)
            for entry, (_, _, start, _) in zip(found, PINNED):
                if start and any(n.startswith(start) for n in names):
                    entry.windows.append(window)
                    break
            else:
                key = names[0] or names[1] or window.get_name()
                if key not in extra:
                    extra[key] = self.describe(key, window)
                extra[key].windows.append(window)
        return found, list(extra.values())

    def describe(self, key, window):
        """The icon and name for a program that is not pinned: from its menu entry where there is one."""
        import panels  # here, since panels also draws with this module

        for app in panels.installed():
            ident = (app.get_id() or "").lower().removesuffix(".desktop")
            wanted = (getattr(app, "get_startup_wm_class", lambda: None)() or "").lower()
            if key in (wanted, ident) or ident.endswith("." + key):
                return Entry(key, app.get_icon() or window.get_icon(), "", app.get_display_name())
        return Entry(key, window.get_icon(), "", window.get_class_group_name() or window.get_name())

    # Clicking.

    def raise_window(self, window):
        when = Gtk.get_current_event_time() or Gdk.CURRENT_TIME
        space = window.get_workspace()
        if space and space != self.shell.screen.get_active_workspace():
            space.activate(when)
        if window.is_minimized():
            window.unminimize(when)
        window.activate(when)

    def press(self, entry):
        """As on a taskbar: bring the program forward; again, its next window, or put it away."""
        screen = self.shell.screen
        screen.force_update()
        active = screen.get_active_window()
        if active in entry.windows:
            if len(entry.windows) > 1:
                self.raise_window(entry.windows[(entry.windows.index(active) + 1) % len(entry.windows)])
            else:
                active.minimize()
            return
        stacked = [w for w in screen.get_windows_stacked() if w in entry.windows]
        self.raise_window(stacked[-1] if stacked else entry.windows[0])

    def another(self, entry):
        """A middle click starts the program again."""
        if entry.command and entry.command != "apps":
            system.start(entry.command)
