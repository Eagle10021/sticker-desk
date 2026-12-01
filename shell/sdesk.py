#!/usr/bin/env python3
"""Sticker Desk: the desktop, its bars and pop-ups, in one small program for a machine without 3D."""
import datetime as dt
import os
import shutil
import socket
import subprocess
import sys
import threading
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import look  # noqa: E402  (chooses the GTK versions first)

look.gi.require_version("GdkX11", "3.0")
from gi.repository import GdkX11  # noqa: E402,F401  (gives windows their X11 numbers)
from gi.repository import Gdk, Gio, GLib, Gtk  # noqa: E402

gi_wnck = True
try:
    look.gi.require_version("Wnck", "3.0")
    from gi.repository import Wnck  # noqa: E402
    # Requests to raise a window are made the way a taskbar's are, so that they are honoured.
    Wnck.set_client_type(Wnck.ClientType.PAGER)
except (ValueError, ImportError):
    gi_wnck = False

import anim  # noqa: E402
import desktop  # noqa: E402
import devices  # noqa: E402
import hardware  # noqa: E402
import panels  # noqa: E402
import system  # noqa: E402
import tasks  # noqa: E402
import theme  # noqa: E402

SOCKET = os.path.join(GLib.get_user_runtime_dir(), "sticker-desk.sock")


class Player:
    """The track of whatever media player speaks MPRIS, followed through its signals."""

    def __init__(self, changed):
        self.changed, self.track, self.name = changed, None, None
        try:
            self.bus = Gio.bus_get_sync(Gio.BusType.SESSION)
        except GLib.Error:
            self.bus = None
            return
        self.bus.signal_subscribe(None, "org.freedesktop.DBus.Properties", "PropertiesChanged", "/org/mpris/MediaPlayer2",
                                  None, Gio.DBusSignalFlags.NONE, lambda *_: self.look())
        self.bus.signal_subscribe("org.freedesktop.DBus", "org.freedesktop.DBus", "NameOwnerChanged", None,
                                  "org.mpris.MediaPlayer2", Gio.DBusSignalFlags.MATCH_ARG0_NAMESPACE, lambda *_: self.look())
        self.look()

    def call(self, name, path, interface, method, args):
        return self.bus.call_sync(name, path, interface, method, args, None, Gio.DBusCallFlags.NONE, 1000, None)

    def look(self):
        track = None
        try:
            names = self.call("org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus", "ListNames", None)[0]
            for name in names:
                if name.startswith("org.mpris.MediaPlayer2."):
                    values = self.call(name, "/org/mpris/MediaPlayer2", "org.freedesktop.DBus.Properties", "GetAll",
                                       GLib.Variant("(s)", ("org.mpris.MediaPlayer2.Player",)))[0]
                    data = values.get("Metadata", {})
                    if data.get("xesam:title"):
                        self.name = name
                        track = dict(title=data["xesam:title"], artist=", ".join(data.get("xesam:artist", [])),
                                     playing=values.get("PlaybackStatus") == "Playing")
                        break
        except GLib.Error:
            pass
        if track != self.track:
            self.track = track
            self.changed()

    def send(self, action):
        if self.bus and self.name:
            try:
                self.call(self.name, "/org/mpris/MediaPlayer2", "org.mpris.MediaPlayer2.Player", action, None)
            except GLib.Error:
                pass


class Shell:
    def __init__(self):
        self.settings = look.Settings()
        anim.motion = self.settings["motion"]
        self.open_panel = None
        self.open_name = ""
        self.amp_muted, self.steadying = False, 0
        self.take_amp()
        self.sound = system.volume()
        self.network = system.wifi() or (False, "")
        self.applied = None
        self.style()
        self.player = Player(lambda: hasattr(self, "desk") and self.desk.redraw())
        self.desk = desktop.Desktop(self)
        self.bar = panels.Strip(self, "left", panels.left_bar)
        self.dock = panels.Strip(self, "right", panels.right_dock)
        self.bars = dict(left=self.bar, right=self.dock)
        self.watching = 0
        self.meter = panels.Meter(self)
        self.opening = panels.Opening(self)
        self.open_menu = None
        self.screen = None
        if gi_wnck:
            self.screen = Wnck.Screen.get_default()
            self.screen.connect("active-workspace-changed", lambda *_: self.bar.glide(self.workspace()[0]))
            self.screen.connect("active-workspace-changed", lambda *_: self.check_windows())
            self.screen.connect("window-opened", lambda _screen, window: self.follow(window))
            self.screen.connect("window-opened", lambda _screen, window: self.arrived_window(window))
            self.screen.connect("window-closed", lambda *_: self.check_windows())
            self.screen.connect("showing-desktop-changed", lambda *_: self.check_windows())
            self.screen.connect("active-window-changed", lambda *_: self.check_windows())
            self.screen.force_update()
            for window in self.screen.get_windows():
                self.follow(window)
        self.tasks = tasks.Tasks(self)
        self.arrived = (self.applied, [k for k, v in self.settings["widgets"].items() if v])
        self.settings.listeners.append(self.changed)
        self.listen()
        GLib.timeout_add_seconds(20, self.refresh_status)
        GLib.timeout_add_seconds(4, panels.prepare, self.settings)
        # The chosen pointer, keyboard and screen settings, now and for anything plugged in later.
        self.plugged = 0
        GLib.idle_add(self.equip)
        seat = Gdk.Display.get_default().get_default_seat()
        seat.connect("device-added", lambda *_: self.arrived_device())

    def equip(self):
        self.plugged = 0
        devices.apply_all(self.settings.get("hardware", {}))
        return False

    def arrived_device(self):
        if self.plugged:
            GLib.source_remove(self.plugged)
        self.plugged = GLib.timeout_add(1500, self.equip)

    def take_amp(self):
        """Holds the ThinkPad's amplifier at full, so that the volume is set in one place, finely."""
        if not system.amp_controllable():
            return
        level, self.amp_muted = system.thinkpad_volume()
        saved = self.settings["volume"]
        if saved is not None:
            system.set_volume(saved)
        elif level < 1:
            # About as loud as the amplifier was left, so that taking it over does not startle.
            system.set_volume(max(30, round(level * 100 / system.STEP) * system.STEP) / 100)
        system.set_amp(system.AMP_TOP, self.amp_muted)

    def amp_key(self, key):
        """A volume button. The firmware has already moved or muted the amplifier by itself."""
        if key == "mute":
            self.amp_muted = not self.amp_muted  # a second press brings the sound back
        else:
            self.amp_muted = False
            system.step_volume(1 if key == "up" else -1)
            self.settings["volume"] = system.volume()[0]
            self.settings.save(tell=False)
        self.sound = system.volume()[0], self.amp_muted
        self.show_volume(self.sound)
        self.bar.canvas.queue_draw()

        def steady():
            self.steadying = 0
            system.set_amp(system.AMP_TOP, self.amp_muted)
            return False

        # A moment later, once the firmware has finished with the press.
        if self.steadying:
            GLib.source_remove(self.steadying)
        self.steadying = GLib.timeout_add(120, steady)

    def style(self):
        """Matches window borders, dialogs and notices to the chosen colours."""
        c = self.settings.colours
        look_key = tuple(sorted(c.items()))
        if look_key == self.applied:
            return
        self.applied = look_key
        # The same rules other programs read from gtk.css at their start, loaded here so that the
        # desktop's own menus follow a change at once.
        css = theme.stylesheet(c) + f"""
        entry.sticker {{ background: transparent; border: none; box-shadow: none; color: {c['ink']};
            font-family: Nunito; font-weight: 800; font-size: 13px; padding: 0 4px; min-height: 0; }}
        textview.note, textview.note text {{ background: {c['warm']}; color: {c['ink']}; font-family: Nunito; font-weight: 800; font-size: 13px; }}
        .bare, .bare.background {{ background: transparent; }}
        entry.sticker.floating {{ background: {c['soft']}; border: 2px solid {c['ink']}; border-radius: 10px; }}
        """
        provider = Gtk.CssProvider()
        provider.load_from_data(css.encode())
        if hasattr(self, "css"):
            Gtk.StyleContext.remove_provider_for_screen(Gdk.Screen.get_default(), self.css)
        self.css = provider
        Gtk.StyleContext.add_provider_for_screen(Gdk.Screen.get_default(), provider, Gtk.STYLE_PROVIDER_PRIORITY_USER)
        theme.write(c)
        subprocess.run(["openbox", "--reconfigure"], check=False, capture_output=True)

    def changed(self):
        anim.motion = self.settings["motion"]
        self.style()
        self.desk.refresh()
        self.desk.apply_visibility()
        # New colours or other cards make them drop into place again.
        now = (self.applied, [k for k, v in self.settings["widgets"].items() if v])
        if now != self.arrived:
            self.arrived = now
            self.desk.arrive()
        for bar in self.bars.values():
            bar.fit()
        self.check_windows()
        if self.open_panel:
            self.open_panel.forget()

    def refresh_status(self):
        """Asks about sound and network on the side: the answers can take a moment to come."""
        def ask():
            GLib.idle_add(answered, system.volume(), system.wifi())

        def answered(sound, network):
            network = network or self.network  # no answer this time: keep what is known
            changed = (sound, network) != (self.sound, self.network)
            self.sound, self.network = sound, network
            if changed:
                self.bar.canvas.queue_draw()
                if self.open_name == "quick":
                    self.open_panel.update(sound, network)
            return False

        threading.Thread(target=ask, daemon=True).start()
        return True

    # Making way for maximized windows.

    def follow(self, window):
        window.connect("state-changed", lambda *_: self.check_windows())
        window.connect("workspace-changed", lambda *_: self.check_windows())
        for change in ("name-changed", "icon-changed"):
            window.connect(change, lambda *_: self.dock.canvas.queue_draw())
        self.check_windows()

    def check_windows(self):
        """Hides the bars while a maximized window is in view, if that is wanted."""
        def check():
            self.dock.canvas.queue_draw()
            space = self.screen.get_active_workspace()
            full = any(w.is_maximized() and not w.is_minimized() and w.get_window_type() == Wnck.WindowType.NORMAL
                       and (space is None or w.is_on_workspace(space)) for w in self.screen.get_windows())
            hide = full and self.settings["bar_hide"] and not self.screen.get_showing_desktop()
            for bar in self.bars.values():
                bar.tuck(hide)
            # While hidden, the pointer at a screen edge brings a bar out; it is looked at only then.
            if hide and not self.watching:
                self.watching = GLib.timeout_add(200, self.watch_edges)
            return False

        if self.screen:
            GLib.idle_add(check)

    def watch_edges(self):
        if not any(bar.tucked for bar in self.bars.values()):
            self.watching = 0
            return False
        pointer = Gdk.Display.get_default().get_default_seat().get_pointer()
        x = pointer.get_position()[1]
        wide = panels.screen_size()[0]
        for side, bar in self.bars.items():
            from_edge = x if side == "left" else wide - 1 - x
            if from_edge <= 1:
                bar.peek(True)
            elif from_edge > bar.width() + 40:
                bar.peek(False)
        return True

    def workspace(self):
        if not self.screen:
            return 0, 4
        self.screen.force_update()
        spaces = self.screen.get_workspaces()
        active = self.screen.get_active_workspace()
        return (active.get_number() if active else 0), max(1, len(spaces))

    # Programs and menus.

    def launch(self, app, action=None):
        if app is None:
            return
        if app.get_id() == "sticker-hardware.desktop":
            self.panel("hardware")  # part of the desktop itself, so no window of its own appears
            return
        # Written down, so that a program that does not appear leaves a trace in the log.
        print("launch", app.get_id(), action or "", flush=True)
        try:
            if action:
                app.launch_action(action, None)
            else:
                app.launch([], None)
        except GLib.Error as error:
            print("launch failed:", error.message, flush=True)
            system.run("notify-send", "Could not open " + app.get_display_name(), error.message[:200])
            return
        if not action:
            self.dock.bounce(app.get_id())
            self.awaited = app

            def note():
                # Shown once the app list has left, and only if no window has appeared meanwhile.
                if self.awaited is app:
                    self.opening.display(app)
                return False

            GLib.timeout_add(260, note)

    def arrived_window(self, window):
        if window.get_window_type() in (Wnck.WindowType.NORMAL, Wnck.WindowType.DIALOG) and window.get_pid() != os.getpid():
            self.awaited = None
            self.opening.away()

    def app_items(self, app, open_name, before=None):
        """The menu entries every program has: open it, its own actions, and pinning."""
        def then(run):
            def go():
                if before:
                    before()
                run()
            return go

        items = [(open_name, then(lambda: self.launch(app)))]
        for action in app.list_actions():
            items.append((app.get_action_name(action), then(lambda a=action: self.launch(app, a))))
        items.append(None)
        pinned = self.tasks.is_pinned(app)
        items.append(("Unpin from taskbar" if pinned else "Pin to taskbar", lambda: self.tasks.pin(app, not pinned)))
        return items

    def menu(self, items, event):
        """A menu at the pointer; None draws a line, and an entry without an action is a heading."""
        menu = Gtk.Menu()
        for item in items:
            if item is None:
                menu.append(Gtk.SeparatorMenuItem())
                continue
            label, run = item
            entry = Gtk.MenuItem(label=label)
            if run is None:
                entry.set_sensitive(False)
            else:
                entry.connect("activate", lambda _entry, run=run: run())
            menu.append(entry)

        def closed(_menu):
            self.open_menu = None
            if self.open_panel:
                self.open_panel.born = GLib.get_monotonic_time()
                self.open_panel.present()

        menu.connect("deactivate", closed)
        menu.show_all()
        self.open_menu = menu
        menu.popup_at_pointer(event)

    def go(self, number):
        if self.screen:
            space = self.screen.get_workspace(number)
            if space:
                space.activate(Gtk.get_current_event_time())

    def close_panel(self, at_once=False):
        panel, self.open_panel, self.open_name = self.open_panel, None, ""
        if panel and at_once:
            # Another panel is about to copy the screen behind itself, so this one must be gone first.
            panel.destroy()
            Gdk.Display.get_default().sync()
            while Gtk.events_pending():
                Gtk.main_iteration_do(False)
        elif panel:
            panel.leave()

    def panel(self, name, tab=None):
        if self.open_name == name and tab is None:
            self.close_panel()
            return
        if name != "style":
            self.desk.arrange.finish()
        self.desk.end_editing()
        self.close_panel(at_once=True)
        if name == "style":
            made = panels.CardStyle(self, tab)
        elif name == "hardware":
            made = hardware.Hardware(self, tab or "cursor")
        else:
            made = dict(apps=panels.Apps, quick=panels.Quick)[name](self) if name != "settings" else panels.Preferences(self, tab or "Look")
        self.open_panel, self.open_name = made, name
        made.open()
        if name == "quick":
            self.refresh_status()

    def choose_picture(self, title, parent=None):
        if parent:
            parent.set_keep_above(False)
            parent.born = GLib.get_monotonic_time() + 3600_000_000  # it must not close while the chooser has the focus
        dialog = Gtk.FileChooserDialog(title=title, action=Gtk.FileChooserAction.OPEN)
        dialog.add_buttons("Cancel", Gtk.ResponseType.CANCEL, "Choose", Gtk.ResponseType.ACCEPT)
        pictures = Gtk.FileFilter()
        pictures.add_pixbuf_formats()
        dialog.add_filter(pictures)
        path = dialog.get_filename() if dialog.run() == Gtk.ResponseType.ACCEPT else None
        dialog.destroy()
        if parent:
            parent.set_keep_above(True)
            parent.born = GLib.get_monotonic_time()
        return path

    def screenshot(self):
        folder = Path.home() / "Pictures"
        folder.mkdir(exist_ok=True)
        path = folder / dt.datetime.now().strftime("screenshot-%Y%m%d-%H%M%S.png")
        system.run("maim", str(path))
        system.run("notify-send", "Screenshot saved", path.name)
        return False

    def action(self, name):
        if name in ("apps", "quick"):
            self.panel(name)
        elif name == "settings":
            if self.open_name == "settings":
                self.close_panel()
            else:
                self.panel("settings", "Look")
        elif name == "hardware":
            self.panel("hardware")
        elif name == "browser":
            system.start("firefox-esr")
        elif name == "terminal":
            system.start("xfce4-terminal")
        elif name == "files":
            system.start("thunar" if shutil.which("thunar") else "pcmanfm")
        elif name == "command" and self.settings["access_command"]:
            system.start(self.settings["access_command"])

    def command(self, words):
        """Requests from key bindings."""
        if words[:1] in (["apps"], ["quick"], ["settings"], ["hardware"]):
            self.action(words[0])
        elif words[:1] in (["access"], ["zoom"]):
            self.action(self.settings[words[0]])
        elif words[:1] == ["cursor"] and len(words) == 3 and words[1].isdigit():
            # A pointer theme installed by another program (CursorPort Lite), to be used and kept.
            chosen = self.settings.setdefault("hardware", {}).setdefault("cursor", {})
            chosen.update(size=int(words[1]), theme=words[2])
            self.settings.save(tell=False)
            devices.apply_cursor(chosen)
            if self.open_panel:
                self.open_panel.forget()
        elif words[:1] == ["screenshot"]:
            self.screenshot()
        elif words[:1] == ["restart"]:
            # Restarted from inside, so that it stays part of the session at the laptop: one started
            # over the network is refused network and power requests.
            GLib.idle_add(self.restart)
        elif words[:1] == ["brightness"]:
            value = system.brightness()
            if value is not None:
                self.meter.display("display-brightness-symbolic", value, f"{round(value * 100)}%")
        elif words[:1] == ["volume"] and words[1:] and system.amp_controllable():
            self.amp_key(words[1])
        elif words[:1] == ["volume"]:
            # Without control of a ThinkPad's amplifier its buttons are only shown; elsewhere the
            # keys change the ALSA level here.
            level = system.thinkpad_volume()
            if level is None:
                step = dict(up=1, down=-1).get(words[1] if len(words) > 1 else "")
                if step:
                    system.step_volume(step)
                elif words[1:] == ["mute"]:
                    system.toggle_mute()
                level = system.volume()
                self.refresh_status()
                self.show_volume(level)
            else:
                # The driver notices the change by polling, a moment after the key press.
                GLib.timeout_add(150, lambda: self.show_volume(system.thinkpad_volume()))

    def show_volume(self, level):
        value, muted = level
        self.meter.display("audio-volume-muted-symbolic" if muted else "audio-volume-high-symbolic",
                           0 if muted else value, "Mute" if muted else f"{round(value * 100)}%")
        return False

    def restart(self):
        self.server.close()
        os.execv(sys.executable, [sys.executable, str(Path(__file__).resolve())])

    def listen(self):
        if os.path.exists(SOCKET):
            os.unlink(SOCKET)
        self.server = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        self.server.bind(SOCKET)
        self.server.listen(4)
        GLib.io_add_watch(self.server.fileno(), GLib.PRIORITY_DEFAULT, GLib.IOCondition.IN, self.incoming)

    def incoming(self, *_):
        connection, _address = self.server.accept()
        with connection:
            connection.settimeout(1)
            try:
                message = connection.recv(400).decode(errors="replace").strip()
            except OSError:
                return True
        # A pointer theme's name may hold spaces of its own.
        words = message.split(" ", 2) if message.startswith("cursor ") else message.split()
        try:
            self.command(words)
        except Exception as error:  # a failed request must not stop later ones
            print("command failed:", words, error, file=sys.stderr)
        return True


if __name__ == "__main__":
    shell = Shell()
    Gtk.main()
