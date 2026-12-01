"""The taskbar: the pinned programs and whatever else has a window open, on the right bar."""
import os

from gi.repository import Gdk, Gio, Gtk

try:
    from gi.repository import Wnck
except (ImportError, ValueError):
    Wnck = None

DEFAULT_PINS = ["sticker-browser.desktop", "firefox-esr.desktop", "pcmanfm.desktop", "xfce4-terminal.desktop", "geany.desktop",
                "libreoffice-writer.desktop", "sticker-music.desktop", "mpv.desktop"]
# Programs that only start other programs, whose names say nothing about the windows.
WRAPPERS = {"env", "sh", "bash", "python3"}


def app_info(ident):
    try:
        return Gio.DesktopAppInfo.new(ident)
    except TypeError:  # no such program any more
        return None


def keys(app):
    """The window class names a program's windows may go by."""
    ident = (app.get_id() or "").lower().removesuffix(".desktop")
    wanted = (app.get_startup_wm_class() or "").lower()
    if wanted:
        return {wanted, ident}
    program = os.path.basename(app.get_executable() or "").lower()
    found = {ident, ident.split(".")[-1]}
    if program not in WRAPPERS:
        found.add(program)
    return found


def classes(window):
    return [(name or "").lower() for name in (window.get_class_group_name(), window.get_class_instance_name())]


class Entry:
    """One place on the bar: a pinned program, or a running one, with its open windows."""

    def __init__(self, ident, app, symbol, name, pinned=False):
        self.id, self.app, self.symbol, self.name, self.pinned = ident, app, symbol, name, pinned
        self.windows = []


class Tasks:
    def __init__(self, shell):
        self.shell = shell

    def pins(self):
        saved = self.shell.settings["pins"]
        return list(DEFAULT_PINS if saved is None else saved)

    def is_pinned(self, app):
        return app.get_id() in self.pins()

    def pin(self, app, wanted=True):
        pins = [p for p in self.pins() if p != app.get_id()]
        if wanted:
            pins.append(app.get_id())
        self.shell.settings.set("pins", pins)

    def move(self, ident, step):
        pins = self.pins()
        at = pins.index(ident)
        to = min(len(pins) - 1, max(0, at + step))
        pins.insert(to, pins.pop(at))
        self.shell.settings.set("pins", pins)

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
        pinned = []
        for ident in self.pins():
            app = app_info(ident)
            if app:
                pinned.append(Entry(ident, app, app.get_icon(), app.get_display_name(), True))
        extra = {}
        for window in self.windows():
            names = classes(window)
            for entry in pinned:
                if keys(entry.app).intersection(names):
                    entry.windows.append(window)
                    break
            else:
                key = names[0] or names[1] or window.get_name()
                if key not in extra:
                    extra[key] = self.describe(key, names, window)
                extra[key].windows.append(window)
        return pinned, list(extra.values())

    def describe(self, key, names, window):
        """The icon and name for a program that is not pinned: from its menu entry where there is one."""
        import panels  # here, since panels also draws with this module

        for app in panels.installed():
            if keys(app).intersection(names):
                return Entry(app.get_id() or key, app, app.get_icon() or window.get_icon(), app.get_display_name())
        return Entry(key, None, window.get_icon(), window.get_class_group_name() or window.get_name())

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
        if entry.app:
            self.shell.launch(entry.app)

    def close(self, windows):
        for window in windows:
            window.close(Gtk.get_current_event_time() or Gdk.CURRENT_TIME)

    def menu(self, entry, event):
        """What a right click on the bar offers: its windows, the program's own actions and pinning."""
        items = [(entry.name, None), None]
        for window in entry.windows[:8]:
            title = window.get_name()
            items.append((title if len(title) <= 40 else title[:39] + "…", lambda w=window: self.raise_window(w)))
        if entry.windows:
            items.append(None)
        if entry.app:
            items += self.shell.app_items(entry.app, "New window" if entry.windows else "Open")
        if entry.pinned:
            at = self.pins().index(entry.id)
            if at > 0:
                items.append(("Move up", lambda: self.move(entry.id, -1)))
            if at < len(self.pins()) - 1:
                items.append(("Move down", lambda: self.move(entry.id, 1)))
        if entry.windows:
            many = len(entry.windows) > 1
            items += [None, ("Close all windows" if many else "Close window", lambda: self.close(entry.windows))]
        self.shell.menu(items, event)
