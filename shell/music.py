#!/usr/bin/env python3
"""Sticker Music: a small player for a Navidrome or other Subsonic server.

Albums, artists, playlists, search and a queue, in the desktop's colours. The sound is played by mpv,
which is told what to do over its control socket. Speaks MPRIS, so the desktop's "playing" card and
anything else that follows media players can show and control it.
"""
import concurrent.futures
import hashlib
import json
import os
import random
import secrets
import socket
import subprocess
import sys
import urllib.parse
import urllib.request
from pathlib import Path

import gi

gi.require_version("Gtk", "3.0")
gi.require_version("Gdk", "3.0")
from gi.repository import Gdk, GdkPixbuf, Gio, GLib, Gtk, Pango  # noqa: E402

import look  # noqa: E402

CONFIG = Path(GLib.get_user_config_dir()) / "sticker-music" / "server.json"
COVERS = Path(GLib.get_user_cache_dir()) / "sticker-music" / "covers"
PAGE = 60  # albums shown at a time
SECTIONS = [("newest", "Recently added"), ("recent", "Recently played"), ("frequent", "Most played"), ("random", "Random"),
            ("alphabeticalByName", "All albums"), ("artists", "Artists"), ("playlists", "Playlists"), ("queue", "Queue")]


class Server:
    """Requests to the server. The password is not kept: only the salted token made from it."""

    def __init__(self, url, user, token, salt):
        self.url, self.user, self.token, self.salt = url.rstrip("/"), user, token, salt

    @classmethod
    def from_password(cls, url, user, password):
        salt = secrets.token_hex(8)
        if "://" not in url:
            url = "http://" + url
        return cls(url, user, hashlib.md5((password + salt).encode()).hexdigest(), salt)

    @classmethod
    def saved(cls):
        try:
            return cls(**json.loads(CONFIG.read_text()))
        except (OSError, ValueError, TypeError):
            return None

    def save(self):
        CONFIG.parent.mkdir(parents=True, exist_ok=True)
        handle = os.open(CONFIG, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(handle, "w") as out:
            json.dump(dict(url=self.url, user=self.user, token=self.token, salt=self.salt), out)

    def address(self, method, **params):
        query = dict(u=self.user, t=self.token, s=self.salt, v="1.16.1", c="sticker-music", f="json", **params)
        return f"{self.url}/rest/{method}.view?{urllib.parse.urlencode(query)}"

    def ask(self, method, **params):
        with urllib.request.urlopen(self.address(method, **params), timeout=30) as answer:
            body = json.load(answer)["subsonic-response"]
        if body.get("status") != "ok":
            raise RuntimeError(body.get("error", {}).get("message", "the server refused"))
        return body

    def cover(self, ident, size):
        """The file holding a cover, fetched once."""
        path = COVERS / f"{hashlib.sha1(str(ident).encode()).hexdigest()}-{size}"
        if not path.exists():
            with urllib.request.urlopen(self.address("getCoverArt", id=ident, size=size), timeout=30) as answer:
                data = answer.read()
            COVERS.mkdir(parents=True, exist_ok=True)
            part = path.with_suffix(".part")
            part.write_bytes(data)
            os.replace(part, path)
        return str(path)


class Engine:
    """mpv, running without a window, holding the queue and doing the playing."""

    def __init__(self, told):
        self.told, self.process, self.link, self.buffer = told, None, None, b""
        self.path = os.path.join(GLib.get_user_runtime_dir(), f"sticker-music-{os.getpid()}.sock")

    def start(self):
        if self.process and self.process.poll() is None and self.link:
            return True
        try:
            self.process = subprocess.Popen(
                ["mpv", "--idle=yes", "--no-video", "--no-terminal", "--no-config", "--load-scripts=no", "--ytdl=no",
                 "--gapless-audio=yes", "--audio-display=no", "--cache=yes", f"--input-ipc-server={self.path}"],
                stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        except OSError:
            return False
        for _ in range(100):
            try:
                self.link = socket.socket(socket.AF_UNIX)
                self.link.connect(self.path)
                break
            except OSError:
                self.link.close()
                self.link = None
                GLib.usleep(100_000)
        if not self.link:
            return False
        self.buffer = b""
        GLib.io_add_watch(self.link.fileno(), GLib.PRIORITY_DEFAULT, GLib.IOCondition.IN | GLib.IOCondition.HUP, self.read)
        for number, name in enumerate(("playlist-pos", "time-pos", "duration", "pause"), 1):
            self.send("observe_property", number, name)
        return True

    def send(self, *command):
        if self.link:
            try:
                self.link.sendall(json.dumps({"command": list(command)}).encode() + b"\n")
            except OSError:
                self.link = None

    def read(self, _handle, condition):
        try:
            data = self.link.recv(65536) if self.link else b""
        except OSError:
            data = b""
        if not data:
            self.link = None
            self.told("stopped", None)
            return False
        *lines, self.buffer = (self.buffer + data).split(b"\n")
        for line in lines:
            try:
                message = json.loads(line)
            except ValueError:
                continue
            if message.get("event") == "property-change":
                self.told(message["name"], message.get("data"))
        return True

    def stop(self):
        self.send("quit")
        if self.process:
            try:
                self.process.wait(timeout=3)
            except subprocess.TimeoutExpired:
                self.process.kill()
        Path(self.path).unlink(missing_ok=True)


MPRIS = """<node>
 <interface name="org.mpris.MediaPlayer2">
  <method name="Raise"/><method name="Quit"/>
  <property name="CanQuit" type="b" access="read"/><property name="CanRaise" type="b" access="read"/>
  <property name="HasTrackList" type="b" access="read"/><property name="Identity" type="s" access="read"/>
  <property name="SupportedUriSchemes" type="as" access="read"/><property name="SupportedMimeTypes" type="as" access="read"/>
 </interface>
 <interface name="org.mpris.MediaPlayer2.Player">
  <method name="Next"/><method name="Previous"/><method name="Pause"/><method name="PlayPause"/><method name="Play"/><method name="Stop"/>
  <property name="PlaybackStatus" type="s" access="read"/><property name="Metadata" type="a{sv}" access="read"/>
  <property name="CanGoNext" type="b" access="read"/><property name="CanGoPrevious" type="b" access="read"/>
  <property name="CanPlay" type="b" access="read"/><property name="CanPause" type="b" access="read"/>
  <property name="CanControl" type="b" access="read"/>
 </interface>
</node>"""


class Remote:
    """The MPRIS face of the player."""

    def __init__(self, app):
        self.app, self.bus = app, None
        Gio.bus_own_name(Gio.BusType.SESSION, "org.mpris.MediaPlayer2.stickermusic", Gio.BusNameOwnerFlags.NONE,
                         self.arrived, None, None)

    def arrived(self, bus, _name):
        self.bus = bus
        for interface in Gio.DBusNodeInfo.new_for_xml(MPRIS).interfaces:
            bus.register_object("/org/mpris/MediaPlayer2", interface, self.called, self.value, None)

    def called(self, _bus, _sender, _path, _interface, method, _args, invocation):
        app = self.app
        actions = dict(Next=lambda: app.skip(1), Previous=lambda: app.skip(-1), PlayPause=app.toggle,
                       Play=lambda: app.pause(False), Pause=lambda: app.pause(True), Stop=lambda: app.pause(True),
                       Raise=app.window.present, Quit=app.window.destroy)
        actions[method]()
        invocation.return_value(None)

    def value(self, _bus, _sender, _path, _interface, name):
        song = self.app.song()
        if name == "PlaybackStatus":
            return GLib.Variant("s", "Stopped" if not song else "Paused" if self.app.paused else "Playing")
        if name == "Metadata":
            data = {}
            if song:
                data = {"mpris:trackid": GLib.Variant("o", f"/org/stickermusic/track/{max(0, self.app.at)}"),
                        "xesam:title": GLib.Variant("s", song.get("title", "")),
                        "xesam:artist": GLib.Variant("as", [song.get("artist", "")]),
                        "xesam:album": GLib.Variant("s", song.get("album", ""))}
            return GLib.Variant("a{sv}", data)
        if name == "Identity":
            return GLib.Variant("s", "Sticker Music")
        if name in ("SupportedUriSchemes", "SupportedMimeTypes"):
            return GLib.Variant("as", [])
        return GLib.Variant("b", name != "HasTrackList")

    def changed(self):
        if self.bus:
            values = {name: self.value(None, None, None, None, name) for name in ("PlaybackStatus", "Metadata")}
            self.bus.emit_signal(None, "/org/mpris/MediaPlayer2", "org.freedesktop.DBus.Properties", "PropertiesChanged",
                                 GLib.Variant("(sa{sv}as)", ("org.mpris.MediaPlayer2.Player", values, [])))


def style(colours):
    c = colours
    css = f"""
.side {{ background: {c['bar']}; padding: 10px 8px; }}
.side button {{ background: transparent; color: #fff3fa; border: 2px solid transparent; box-shadow: none; border-radius: 14px; padding: 7px 12px; font-weight: bold; }}
.side button label {{ color: #fff3fa; }}
.side button.here {{ background: {c['accent']}; }}
.side button.here label {{ color: {c['ink']}; }}
.side entry {{ background: {c['paper']}; color: {c['ink']}; border-radius: 14px; margin-bottom: 8px; }}
.player {{ background: {c['soft']}; border-top: 3px solid {c['ink']}; padding: 8px 12px; }}
.player button {{ border-radius: 20px; min-width: 28px; min-height: 28px; }}
.title {{ font-size: 17px; font-weight: 900; }}
.strong {{ font-weight: 800; }}
.faint {{ opacity: 0.7; font-size: 12px; }}
button.album {{ padding: 6px; border-radius: 16px; border-width: 3px; box-shadow: 0 4px {c['ink']}; }}
list {{ background: transparent; }}
list row {{ background: {c['paper']}; border: 2px solid {c['ink']}; border-radius: 14px; margin: 3px 2px; padding: 6px 10px; }}
list row.now, list row:selected {{ background: {c['accent']}; }}
scale trough {{ background: {c['paper']}; border: 2px solid {c['ink']}; border-radius: 6px; min-height: 6px; }}
scale highlight {{ background: {c['accent']}; border-radius: 6px; }}
scale slider {{ background: {c['paper']}; border: 2px solid {c['ink']}; border-radius: 10px; min-width: 14px; min-height: 14px; }}
"""
    provider = Gtk.CssProvider()
    provider.load_from_data(css.encode())
    Gtk.StyleContext.add_provider_for_screen(Gdk.Screen.get_default(), provider, Gtk.STYLE_PROVIDER_PRIORITY_USER + 1)


def label(words, *classes, lines=1, width=0):
    item = Gtk.Label(label=words, xalign=0)
    item.set_ellipsize(Pango.EllipsizeMode.END)
    item.set_lines(lines)
    if width:
        item.set_width_chars(width)
        item.set_max_width_chars(width)
    for name in classes:
        item.get_style_context().add_class(name)
    return item


def several(count, word):
    return f"{count} {word}{'' if count == 1 else 's'}"


def clock(seconds):
    seconds = int(seconds or 0)
    return f"{seconds // 60}:{seconds % 60:02d}"


class Music:
    def __init__(self):
        self.server = Server.saved()
        self.queue, self.at, self.paused, self.position, self.length = [], -1, False, 0, 0
        self.section, self.shown, self.history = "newest", 0, []
        self.scrobbled = False
        self.pool = concurrent.futures.ThreadPoolExecutor(max_workers=2)
        self.engine = Engine(self.told)
        style(look.Settings().colours)
        self.window = Gtk.Window(title="Sticker Music")
        self.window.set_default_size(900, 660)
        self.window.set_icon_name("multimedia-audio-player")
        self.window.connect("destroy", lambda *_: self.leave())
        self.window.connect("key-press-event", self.key)
        self.remote = Remote(self)
        if self.server:
            self.build()
            self.open(self.section)
        else:
            self.sign_in()
        self.window.show_all()

    def leave(self):
        self.engine.stop()
        self.pool.shutdown(wait=False, cancel_futures=True)
        Gtk.main_quit()

    def later(self, work, done, failed=None):
        """Runs work away from the window, then hands its result back to it."""
        def finished(future):
            if future.cancelled():
                return
            error = future.exception()
            if error is None:
                GLib.idle_add(lambda: done(future.result()) and False)
            elif failed:
                GLib.idle_add(lambda: failed(error) and False)

        self.pool.submit(work).add_done_callback(finished)

    def picture(self, image, ident, size):
        if not ident:
            image.set_from_icon_name("multimedia-audio-player", Gtk.IconSize.DIALOG)
            image.set_pixel_size(size * 2 // 3)
            return
        image.wanted = ident

        def show(path):
            if getattr(image, "wanted", None) == ident:
                try:
                    image.set_from_pixbuf(GdkPixbuf.Pixbuf.new_from_file_at_scale(path, size, size, True))
                except GLib.Error:
                    Path(path).unlink(missing_ok=True)

        server = self.server
        self.later(lambda: server.cover(ident, size), show)

    # Signing in.

    def sign_in(self, message="Where is your music?"):
        for child in self.window.get_children():
            child.destroy()
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=10, halign=Gtk.Align.CENTER, valign=Gtk.Align.CENTER)
        heading = label(message, "title")
        box.add(heading)
        box.add(label("A Navidrome or other Subsonic server. The password itself is not saved.", "faint"))
        fields = []
        for hint in ("Address, such as http://server:4533", "User name", "Password"):
            entry = Gtk.Entry(placeholder_text=hint, width_chars=36)
            box.add(entry)
            fields.append(entry)
        fields[2].set_visibility(False)
        if self.server:
            fields[0].set_text(self.server.url)
            fields[1].set_text(self.server.user)
        connect = Gtk.Button(label="Connect")
        box.add(connect)

        def go(_widget):
            url, user, password = (e.get_text() for e in fields)
            if not (url.strip() and user.strip() and password):
                heading.set_text("Fill in all three.")
                return
            server = Server.from_password(url.strip(), user.strip(), password)
            connect.set_sensitive(False)
            heading.set_text("Connecting...")

            def done(_body):
                server.save()
                self.server = server
                box.destroy()
                self.build()
                self.open(self.section)
                self.window.show_all()

            def failed(error):
                connect.set_sensitive(True)
                heading.set_text(f"Not connected: {str(error)[:70]}")

            self.later(lambda: server.ask("ping"), done, failed)

        connect.connect("clicked", go)
        for entry in fields:
            entry.connect("activate", go)
        self.window.add(box)
        self.window.show_all()

    # The window.

    def build(self):
        outer = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        middle = Gtk.Box()
        side = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=3)
        side.get_style_context().add_class("side")
        self.search = Gtk.SearchEntry(placeholder_text="Search", width_chars=14)
        self.search.connect("activate", lambda e: e.get_text().strip() and self.open("search", e.get_text().strip()))
        side.add(self.search)
        self.buttons = {}
        for key, name in SECTIONS:
            button = Gtk.Button()
            button.add(label(name))
            button.connect("clicked", lambda _b, key=key: self.open(key, fresh=True))
            side.add(button)
            self.buttons[key] = button
        leave = Gtk.Button()
        leave.add(label("Change server"))
        leave.connect("clicked", lambda *_: self.sign_in("Connect to a server"))
        side.pack_end(leave, False, False, 0)
        middle.pack_start(side, False, False, 0)

        main = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6, margin=10)
        top = Gtk.Box(spacing=10)
        self.back = Gtk.Button.new_from_icon_name("go-previous-symbolic", Gtk.IconSize.BUTTON)
        self.back.set_no_show_all(True)
        self.back.connect("clicked", lambda *_: self.go_back())
        top.add(self.back)
        self.heading = label("", "title")
        top.pack_start(self.heading, True, True, 0)
        self.actions = Gtk.Box(spacing=8)
        top.pack_end(self.actions, False, False, 0)
        main.add(top)
        self.scroll = Gtk.ScrolledWindow()
        self.scroll.set_policy(Gtk.PolicyType.NEVER, Gtk.PolicyType.AUTOMATIC)
        main.pack_start(self.scroll, True, True, 0)
        middle.pack_start(main, True, True, 0)
        outer.pack_start(middle, True, True, 0)
        outer.pack_start(self.player_bar(), False, False, 0)
        self.window.add(outer)
        self.now_changed()

    def player_bar(self):
        bar = Gtk.Box(spacing=10)
        bar.get_style_context().add_class("player")
        self.art = Gtk.Image()
        self.art.set_size_request(56, 56)
        bar.add(self.art)
        words = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, valign=Gtk.Align.CENTER)
        self.now_title = label("Nothing playing", "strong", width=22)
        self.now_artist = label("", "faint", width=24)
        words.add(self.now_title)
        words.add(self.now_artist)
        bar.add(words)
        for symbol, action in (("media-skip-backward-symbolic", lambda: self.skip(-1)), ("media-playback-start-symbolic", self.toggle),
                               ("media-skip-forward-symbolic", lambda: self.skip(1))):
            button = Gtk.Button.new_from_icon_name(symbol, Gtk.IconSize.BUTTON)
            button.set_valign(Gtk.Align.CENTER)
            button.connect("clicked", lambda _b, action=action: action())
            bar.add(button)
            if "start" in symbol:
                self.play_button = button
        self.seek = Gtk.Scale.new_with_range(Gtk.Orientation.HORIZONTAL, 0, 1000, 1)
        self.seek.set_draw_value(False)
        self.seek.connect("change-value", self.seeking)
        bar.pack_start(self.seek, True, True, 0)
        self.times = label("0:00 / 0:00", "faint", width=11)
        bar.add(self.times)
        mix = Gtk.Button.new_from_icon_name("media-playlist-shuffle-symbolic", Gtk.IconSize.BUTTON)
        mix.set_valign(Gtk.Align.CENTER)
        mix.set_tooltip_text("Shuffle what comes next")
        mix.connect("clicked", lambda *_: self.shuffle())
        bar.add(mix)
        return bar

    # Views.

    def open(self, kind, ident=None, name="", fresh=False, offset=0):
        if not hasattr(self, "scroll"):
            return
        if fresh:
            self.history = []
        place = (kind, ident, name, offset)
        if kind in dict(SECTIONS) or kind == "search":
            self.history = [place]
            self.section = kind if kind in dict(SECTIONS) else self.section
        elif not self.history or self.history[-1] != place:
            self.history.append(place)
        self.back.set_visible(len(self.history) > 1)
        for key, button in self.buttons.items():
            context = button.get_style_context()
            (context.add_class if self.history[0][0] == key else context.remove_class)("here")
        self.shown += 1
        ticket = self.shown
        self.heading.set_text(name or dict(SECTIONS).get(kind, "Search"))
        self.fill(self.actions, [])
        if kind == "queue":
            self.show_songs(self.queue, queued=True)
            return
        self.put(label("Loading...", "faint"))
        server = self.server

        def fetch():
            if kind in ("newest", "recent", "frequent", "random", "alphabeticalByName"):
                return server.ask("getAlbumList2", type=kind, size=PAGE, offset=offset)["albumList2"].get("album", [])
            if kind == "artists":
                return [a for letter in server.ask("getArtists")["artists"].get("index", []) for a in letter.get("artist", [])]
            if kind == "playlists":
                return server.ask("getPlaylists")["playlists"].get("playlist", [])
            if kind == "album":
                return server.ask("getAlbum", id=ident)["album"].get("song", [])
            if kind == "artist":
                return server.ask("getArtist", id=ident)["artist"].get("album", [])
            if kind == "playlist":
                return server.ask("getPlaylist", id=ident)["playlist"].get("entry", [])
            return server.ask("search3", query=ident, artistCount=8, albumCount=24, songCount=60)["searchResult3"]

        def done(found):
            if ticket != self.shown:
                return
            if kind in ("album", "playlist"):
                self.show_songs(found)
            elif kind == "artists":
                self.show_rows([(a["name"], several(a.get('albumCount', 0), "album"),
                                 lambda a=a: self.open("artist", a["id"], a["name"])) for a in found])
            elif kind == "playlists":
                self.show_rows([(p["name"], several(p.get('songCount', 0), "song"),
                                 lambda p=p: self.open("playlist", p["id"], p["name"])) for p in found])
            elif kind == "search":
                self.show_search(found)
            else:
                more = len(found) == PAGE and kind != "artist"
                self.put(self.grid(found))
                buttons = []
                if offset:
                    buttons.append(("Earlier", lambda: self.again(kind, offset - PAGE)))
                if more and kind != "random":
                    buttons.append(("More", lambda: self.again(kind, offset + PAGE)))
                if kind == "random":
                    buttons.append(("Shuffle all songs", self.random_songs))
                self.fill(self.actions, buttons)

        def failed(error):
            if ticket == self.shown:
                self.put(label(f"The server did not answer: {str(error)[:90]}", "faint"))
                self.fill(self.actions, [("Try again", lambda: self.open(kind, ident, name, offset=offset))])

        self.later(fetch, done, failed)

    def again(self, kind, offset):
        self.open(kind, offset=offset)

    def go_back(self):
        if len(self.history) > 1:
            self.history.pop()
            kind, ident, name, offset = self.history.pop() if len(self.history) > 1 else self.history[0]
            self.open(kind, ident, name, offset=offset)

    def put(self, widget):
        child = self.scroll.get_child()
        if child:
            child.destroy()
        self.scroll.add(widget)
        self.scroll.get_vadjustment().set_value(0)
        self.scroll.show_all()

    def fill(self, box, buttons):
        for child in box.get_children():
            child.destroy()
        for words, action in buttons:
            button = Gtk.Button(label=words)
            button.connect("clicked", lambda _b, action=action: action())
            box.add(button)
        box.show_all()

    def grid(self, albums):
        if not albums:
            return label("No albums here yet.", "faint")
        flow = Gtk.FlowBox(selection_mode=Gtk.SelectionMode.NONE, homogeneous=True, column_spacing=10, row_spacing=12,
                           max_children_per_line=8, valign=Gtk.Align.START, margin=4)
        for album in albums:
            button = Gtk.Button(halign=Gtk.Align.CENTER)
            button.get_style_context().add_class("album")
            box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=2)
            image = Gtk.Image()
            image.set_size_request(120, 120)
            self.picture(image, album.get("coverArt"), 120)
            box.add(image)
            box.add(label(album.get("name") or album.get("title", ""), "strong", width=14))
            box.add(label(album.get("artist", ""), "faint", width=15))
            button.add(box)
            button.set_tooltip_text(f"{album.get('name', '')}\n{album.get('artist', '')}")
            button.connect("clicked", lambda _b, a=album: self.open("album", a["id"], a.get("name") or a.get("title", "")))
            flow.add(button)
        return flow

    def rows(self, entries):
        """A list of (title, small print, action, current)."""
        box = Gtk.ListBox(selection_mode=Gtk.SelectionMode.NONE, valign=Gtk.Align.START)
        actions = []
        for title, small, action, *current in entries:
            row = Gtk.ListBoxRow()
            line = Gtk.Box(spacing=12)
            line.pack_start(label(title, "strong"), True, True, 0)
            line.pack_end(label(small, "faint"), False, False, 0)
            row.add(line)
            if current and current[0]:
                row.get_style_context().add_class("now")
            box.add(row)
            actions.append(action)
        box.connect("row-activated", lambda _box, row: actions[row.get_index()]())
        return box

    def show_rows(self, entries):
        self.put(self.rows(entries) if entries else label("Nothing here yet.", "faint"))

    def song_rows(self, songs, queued=False):
        entries = []
        for i, song in enumerate(songs):
            number = f"{i + 1}." if queued else f"{song.get('track', i + 1)}."
            play = (lambda i=i: self.jump(i)) if queued else (lambda i=i, songs=songs: self.play(songs, i))
            current = queued and i == self.at
            entries.append((f"{number}  {song.get('title', '')}", f"{song.get('artist', '')}    {clock(song.get('duration'))}", play, current))
        box = self.rows(entries)
        if not queued:
            box.connect("button-press-event", self.song_menu, songs)
        return box

    def song_menu(self, box, event, songs):
        row = box.get_row_at_y(int(event.y))
        if event.button != 3 or not row:
            return False
        song = songs[row.get_index()]
        menu = Gtk.Menu()
        for words, action in (("Play next", lambda: self.add([song], True)), ("Add to queue", lambda: self.add([song]))):
            item = Gtk.MenuItem(label=words)
            item.connect("activate", lambda _i, action=action: action())
            menu.append(item)
        menu.show_all()
        menu.popup_at_pointer(event)
        self.menu = menu
        return True

    def show_songs(self, songs, queued=False):
        if not songs:
            self.put(label("The queue is empty. Choose an album and press a song." if queued else "No songs here.", "faint"))
            return
        self.put(self.song_rows(songs, queued))
        if not queued:
            self.fill(self.actions, [("Play", lambda: self.play(songs, 0)),
                                     ("Shuffle", lambda: self.play(random.sample(songs, len(songs)), 0)),
                                     ("Add to queue", lambda: self.add(songs))])

    def show_search(self, found):
        page = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        artists = found.get("artist", [])
        if artists:
            page.add(label("Artists", "title"))
            page.add(self.rows([(a["name"], "", lambda a=a: self.open("artist", a["id"], a["name"])) for a in artists]))
        if found.get("album"):
            page.add(label("Albums", "title"))
            page.add(self.grid(found["album"]))
        if found.get("song"):
            page.add(label("Songs", "title"))
            page.add(self.song_rows(found["song"]))
        self.put(page if page.get_children() else label("Nothing by that name.", "faint"))

    # Playing.

    def song(self):
        return self.queue[self.at] if 0 <= self.at < len(self.queue) else None

    def load(self, songs, how):
        for song in songs:
            self.engine.send("loadfile", self.server.address("stream", id=song["id"], format="raw"), how)

    def play(self, songs, start):
        if not self.engine.start():
            self.heading.set_text("The player (mpv) did not start")
            return
        self.queue, self.at = list(songs), -1
        self.engine.send("stop")
        self.load(self.queue, "append")
        self.engine.send("set_property", "pause", False)
        self.engine.send("playlist-play-index", start)

    def add(self, songs, next_one=False):
        if not self.queue or not self.engine.link:
            self.play(songs, 0)
            return
        for offset, song in enumerate(songs):
            end = len(self.queue)
            self.load([song], "append")
            if next_one:
                target = self.at + 1 + offset
                self.engine.send("playlist-move", end, target)
                self.queue.insert(target, song)
            else:
                self.queue.append(song)
        self.refresh_queue()

    def random_songs(self):
        server = self.server
        self.later(lambda: server.ask("getRandomSongs", size=100)["randomSongs"].get("song", []),
                   lambda songs: songs and self.play(songs, 0))

    def shuffle(self):
        """Mixes up the songs after the one playing."""
        if self.at < 0 or len(self.queue) - self.at < 3:
            return
        rest = self.queue[self.at + 1:]
        random.shuffle(rest)
        for _ in rest:
            self.engine.send("playlist-remove", self.at + 1)
        self.queue[self.at + 1:] = rest
        self.load(rest, "append")
        self.refresh_queue()

    def jump(self, index):
        if self.engine.start() and self.engine.link:
            self.engine.send("set_property", "pause", False)
            self.engine.send("playlist-play-index", index)

    def skip(self, step):
        if step < 0 and self.position > 4:
            self.engine.send("seek", 0, "absolute")
        elif 0 <= self.at + step < len(self.queue):
            self.jump(self.at + step)

    def pause(self, paused):
        if self.at < 0 and self.queue and not paused:
            self.play(self.queue, 0)
        else:
            self.engine.send("set_property", "pause", paused)

    def toggle(self):
        self.pause(self.at >= 0 and not self.paused)

    def seeking(self, _scale, _kind, value):
        if self.length:
            self.engine.send("seek", max(0, min(1000, value)) / 1000 * self.length, "absolute")
        return False

    def told(self, name, value):
        if name == "playlist-pos":
            index = value if isinstance(value, int) else -1
            if index != self.at:
                self.at, self.position, self.length, self.scrobbled = index, 0, 0, False
                self.now_changed()
                if self.song():
                    self.report(False)
        elif name == "pause":
            self.paused = bool(value)
            symbol = "media-playback-start-symbolic" if self.paused or self.at < 0 else "media-playback-pause-symbolic"
            self.play_button.set_image(Gtk.Image.new_from_icon_name(symbol, Gtk.IconSize.BUTTON))
            self.remote.changed()
        elif name == "duration":
            self.length = value or 0
        elif name == "time-pos":
            # Told many times a second; the window is redrawn once for each second.
            if int(value or 0) == int(self.position) and value:
                return
            self.position = value or 0
            self.times.set_text(f"{clock(self.position)} / {clock(self.length)}")
            self.seek.set_value(1000 * self.position / self.length if self.length else 0)
            if not self.scrobbled and self.length and self.position > min(240, self.length / 2):
                self.scrobbled = True
                self.report(True)
        elif name == "stopped":
            self.at = -1
            self.now_changed()

    def report(self, finished):
        """Tells the server what is playing, and later that it was played, so that play counts stay right."""
        song, server = self.song(), self.server
        if song:
            self.later(lambda: server.ask("scrobble", id=song["id"], submission=str(finished).lower()), lambda _: None)

    def now_changed(self):
        song = self.song()
        self.now_title.set_text(song.get("title", "") if song else "Nothing playing")
        self.now_artist.set_text(song.get("artist", "") if song else "")
        self.picture(self.art, song.get("coverArt") if song else None, 56)
        if not song:
            self.times.set_text("0:00 / 0:00")
            self.seek.set_value(0)
        symbol = "media-playback-start-symbolic" if self.paused or not song else "media-playback-pause-symbolic"
        self.play_button.set_image(Gtk.Image.new_from_icon_name(symbol, Gtk.IconSize.BUTTON))
        self.window.set_title(f"{song.get('title', '')} - Sticker Music" if song else "Sticker Music")
        self.remote.changed()
        self.refresh_queue()

    def refresh_queue(self):
        if self.history and self.history[-1][0] == "queue":
            place = self.scroll.get_vadjustment().get_value()
            self.show_songs(self.queue, queued=True)
            GLib.idle_add(lambda: self.scroll.get_vadjustment().set_value(place))

    def key(self, window, event):
        if isinstance(window.get_focus(), Gtk.Entry):
            return False
        name = Gdk.keyval_name(event.keyval)
        actions = {"space": self.toggle, "XF86AudioPlay": self.toggle, "XF86AudioNext": lambda: self.skip(1),
                   "XF86AudioPrev": lambda: self.skip(-1)}
        if name in actions and hasattr(self, "scroll"):
            actions[name]()
            return True
        if name == "Escape" and getattr(self, "history", None):
            self.go_back()
            return True
        return False


def main():
    GLib.set_prgname("sticker-music")
    # Only one player at a time: a second start brings the first forward.
    bus = Gio.bus_get_sync(Gio.BusType.SESSION)
    running = bus.call_sync("org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus", "NameHasOwner",
                            GLib.Variant("(s)", ("org.mpris.MediaPlayer2.stickermusic",)), None, Gio.DBusCallFlags.NONE, 2000, None)[0]
    if running:
        bus.call_sync("org.mpris.MediaPlayer2.stickermusic", "/org/mpris/MediaPlayer2", "org.mpris.MediaPlayer2", "Raise",
                      None, None, Gio.DBusCallFlags.NONE, 5000, None)
        return 0
    Music()
    Gtk.main()
    return 0


if __name__ == "__main__":
    sys.exit(main())
