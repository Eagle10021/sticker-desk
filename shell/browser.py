#!/usr/bin/env python3
"""Sticker Browser: a small web browser on WebKitGTK, with separate profiles.

Each profile has its own cookies, history, saved pages, search engine and, if wanted, proxy. A profile
runs as its own program, so one cannot see into another. WebKit draws in software, as this laptop's
graphics chip requires, and keeps its sandbox around web pages.

Usage: browser.py [--profile ID] [address ...]
"""
import html
import json
import os
import re
import subprocess
import sys
import urllib.parse
from pathlib import Path

# Set before WebKit starts: its use of the graphics chip hangs on the Intel 855GM.
for key in ("LIBGL_ALWAYS_SOFTWARE", "WEBKIT_DISABLE_COMPOSITING_MODE", "WEBKIT_DISABLE_DMABUF_RENDERER"):
    os.environ.setdefault(key, "1")

import gi

gi.require_version("Gtk", "3.0")
gi.require_version("Gdk", "3.0")
gi.require_version("WebKit2", "4.1")
from gi.repository import Gdk, Gio, GLib, Gtk, Pango, WebKit2  # noqa: E402

import look  # noqa: E402

CONFIG = Path(GLib.get_user_config_dir()) / "sticker-browser"
PROFILES = CONFIG / "profiles.json"
DEFAULT_SEARCH = "https://duckduckgo.com/?q={}"
DEFAULTS = {
    "default": "direct",
    "profiles": [
        {"id": "direct", "name": "Direct", "search": DEFAULT_SEARCH, "proxy": ""},
        {"id": "home", "name": "Home server", "search": DEFAULT_SEARCH, "proxy": ""},
    ],
}
# Common advertising and tracking hosts. A short list, far smaller than a full ad blocker's.
BLOCKED = """doubleclick.net googlesyndication.com googleadservices.com google-analytics.com googletagmanager.com
googletagservices.com adservice.google.com amazon-adsystem.com adnxs.com adsrvr.org criteo.com criteo.net
taboola.com outbrain.com scorecardresearch.com quantserve.com chartbeat.com hotjar.com mixpanel.com
segment.io facebook.net connect.facebook.net ads-twitter.com analytics.twitter.com rubiconproject.com
pubmatic.com openx.net casalemedia.com moatads.com adform.net bidswitch.net smartadserver.com
yieldmo.com sharethrough.com indexww.com 3lift.com teads.tv clarity.ms newrelic.com nr-data.net""".split()


def profiles():
    try:
        saved = json.loads(PROFILES.read_text())
        if saved["profiles"]:
            return saved
    except (OSError, ValueError, KeyError, TypeError):
        pass
    save_profiles(DEFAULTS)
    return json.loads(json.dumps(DEFAULTS))


def save_profiles(data):
    CONFIG.mkdir(parents=True, exist_ok=True)
    part = PROFILES.with_suffix(".tmp")
    part.write_text(json.dumps(data, indent=1))
    os.replace(part, PROFILES)


def address(words, search):
    """What typed words mean: an address if they look like one, otherwise a search."""
    words = words.strip()
    if re.match(r"^(https?|file|about|data):", words):
        return words
    if " " not in words and re.match(r"^([\w-]+\.)+[a-zA-Z]{2,}(:\d+)?(/.*)?$|^(localhost|\d{1,3}(\.\d{1,3}){3})(:\d+)?(/.*)?$|^[\w-]+:\d+(/.*)?$", words):
        local = re.match(r"^(localhost|\d{1,3}(\.\d{1,3}){3}|[\w-]+:\d+)", words)
        return ("http://" if local else "https://") + words
    return (search if "{}" in search else DEFAULT_SEARCH).replace("{}", urllib.parse.quote_plus(words))


class Browser(Gtk.Application):
    def __init__(self, profile):
        super().__init__(application_id=f"io.stickerdesk.browser.{profile['id']}", flags=Gio.ApplicationFlags.HANDLES_OPEN)
        self.profile, self.window = profile, None

    # Setting up.

    def prepare(self):
        data = Path(GLib.get_user_data_dir()) / "sticker-browser" / self.profile["id"]
        cache = Path(GLib.get_user_cache_dir()) / "sticker-browser" / self.profile["id"]
        data.mkdir(parents=True, exist_ok=True)
        os.chmod(data, 0o700)
        self.saved_file = data / "saved-pages.json"
        manager = WebKit2.WebsiteDataManager(base_data_directory=str(data), base_cache_directory=str(cache))
        manager.set_itp_enabled(True)
        cookies = manager.get_cookie_manager()
        cookies.set_persistent_storage(str(data / "cookies.sqlite"), WebKit2.CookiePersistentStorage.SQLITE)
        cookies.set_accept_policy(WebKit2.CookieAcceptPolicy.NO_THIRD_PARTY)
        if self.profile.get("proxy"):
            manager.set_network_proxy_settings(WebKit2.NetworkProxyMode.CUSTOM,
                                               WebKit2.NetworkProxySettings.new(self.profile["proxy"], None))
        self.context = WebKit2.WebContext.new_with_website_data_manager(manager)
        self.context.set_sandbox_enabled(True)
        self.context.set_cache_model(WebKit2.CacheModel.WEB_BROWSER)
        self.context.connect("download-started", self.download)
        self.content = WebKit2.UserContentManager()
        rules = [{"trigger": {"url-filter": f"^https?://([^/]*\\.)?{re.escape(host)}[/:]", "load-type": ["third-party"]},
                  "action": {"type": "block"}} for host in BLOCKED]
        store = WebKit2.UserContentFilterStore.new(str(cache / "filters"))

        def ready(_store, result):
            try:
                self.content.add_filter(store.save_finish(result))
            except GLib.Error as error:
                print("content blocking is off:", error.message, flush=True)

        store.save("ads", GLib.Bytes.new(json.dumps(rules).encode()), None, ready)

    def build(self):
        self.prepare()
        c = look.Settings().colours
        # No outlines on the dark bar: a dark edge there leaves pale, broken pixels round the corners.
        css = f"""
.tools {{ background: {c['bar']}; padding: 6px 8px; }}
.tools button, .tools button:hover, .tools button:active, .tools button:disabled {{ border: none; outline-width: 0; box-shadow: none;
    border-radius: 14px; min-height: 28px; min-width: 28px; background-image: none; }}
.tools button {{ background-color: {c['paper']}; }}
.tools button:hover {{ background-color: {c['soft']}; }}
.tools button:active {{ background-color: {c['accent']}; }}
.tools button:disabled {{ background-color: alpha({c['paper']}, 0.45); }}
.tools button.who, .tools button.who:hover {{ background-color: {c['accent']}; font-weight: 900; padding: 0 12px; }}
.tools entry {{ background: {c['paper']}; color: {c['ink']}; border: none; outline-width: 0; box-shadow: none; border-radius: 14px; padding: 0 12px; }}
.tools entry:focus {{ box-shadow: inset 0 0 0 2px {c['accent']}; }}
.tools entry progress {{ border: none; border-bottom: 3px solid {c['accent']}; background: transparent; margin: 0 10px; }}
notebook, notebook > stack {{ border: none; }}
notebook > header, notebook > header.top {{ background: {c['bar']}; border: none; box-shadow: none; margin: 0; padding: 0 6px; }}
notebook > header > tabs {{ margin: 0; }}
notebook > header.top > tabs > tab, notebook > header.top > tabs > tab:hover, notebook > header.top > tabs > tab:checked {{
    border: none; outline-width: 0; box-shadow: none; background-image: none; border-radius: 12px 12px 0 0; margin: 0 2px; padding: 3px 8px; }}
notebook > header.top > tabs > tab {{ background-color: alpha({c['paper']}, 0.55); }}
notebook > header.top > tabs > tab:checked {{ background-color: {c['paper']}; }}
notebook > header tab label {{ color: {c['ink']}; font-weight: bold; }}
notebook > header tab button {{ border: none; outline-width: 0; background: transparent; padding: 0; min-height: 16px; min-width: 16px; box-shadow: none; }}
"""
        provider = Gtk.CssProvider()
        provider.load_from_data(css.encode())
        Gtk.StyleContext.add_provider_for_screen(Gdk.Screen.get_default(), provider, Gtk.STYLE_PROVIDER_PRIORITY_USER + 1)
        self.window = Gtk.ApplicationWindow(application=self, title="Sticker Browser")
        self.window.set_default_size(940, 700)
        self.window.set_icon_name("web-browser")
        self.window.maximize()
        self.window.connect("key-press-event", self.key)
        outer = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        tools = Gtk.Box(spacing=6)
        tools.get_style_context().add_class("tools")

        def button(symbol, tip, action):
            item = Gtk.Button.new_from_icon_name(symbol, Gtk.IconSize.BUTTON)
            item.set_tooltip_text(tip)
            item.connect("clicked", lambda *_: action())
            tools.pack_start(item, False, False, 0)
            return item

        self.back = button("go-previous-symbolic", "Back", lambda: self.view().go_back())
        self.forward = button("go-next-symbolic", "Forward", lambda: self.view().go_forward())
        self.reload = button("view-refresh-symbolic", "Reload", self.reload_or_stop)
        button("go-home-symbolic", "Start page", lambda: self.home(self.view()))
        self.entry = Gtk.Entry(placeholder_text="Search or type an address")
        self.entry.connect("activate", self.entered)
        tools.pack_start(self.entry, True, True, 0)
        self.star = button("non-starred-symbolic", "Save this page (Ctrl+D)", self.keep)
        button("tab-new-symbolic", "New tab (Ctrl+T)", lambda: self.tab())
        who = Gtk.Button(label=self.profile["name"])
        who.get_style_context().add_class("who")
        who.set_tooltip_text("Profiles")
        who.connect("button-release-event", self.profile_menu)
        tools.pack_start(who, False, False, 0)
        outer.pack_start(tools, False, False, 0)
        self.book = Gtk.Notebook(scrollable=True, show_border=False)
        self.book.connect("switch-page", lambda _book, page, _n: GLib.idle_add(self.show_state, page))
        outer.pack_start(self.book, True, True, 0)
        self.finder = Gtk.SearchBar()
        self.find_entry = Gtk.SearchEntry(placeholder_text="Find in this page", width_chars=30)
        self.finder.add(self.find_entry)
        self.find_entry.connect("search-changed", self.find)
        self.find_entry.connect("activate", lambda *_: self.view().get_find_controller().search_next())
        outer.pack_start(self.finder, False, False, 0)
        self.window.add(outer)
        self.window.show_all()

    def do_activate(self):
        if not self.window:
            self.build()
            self.tab()
        self.window.present()

    def do_open(self, files, _count, _hint):
        first = not self.window
        if first:
            self.build()
        for file in files:
            self.tab(file.get_uri())
        self.window.present()

    # Tabs.

    def view(self):
        return self.book.get_nth_page(self.book.get_current_page())

    def tab(self, uri=None, related=None, focus=True):
        if related:
            view = WebKit2.WebView.new_with_related_view(related)
        else:
            view = WebKit2.WebView(web_context=self.context, user_content_manager=self.content)
        settings = view.get_settings()
        settings.set_hardware_acceleration_policy(WebKit2.HardwareAccelerationPolicy.NEVER)
        settings.set_enable_smooth_scrolling(False)
        settings.set_media_playback_requires_user_gesture(True)
        settings.set_default_font_family("Noto Sans")
        title = Gtk.Label(label="New tab", ellipsize=Pango.EllipsizeMode.END, width_chars=14, max_width_chars=18, xalign=0)
        close = Gtk.Button.new_from_icon_name("window-close-symbolic", Gtk.IconSize.MENU)
        close.connect("clicked", lambda *_: self.close(view))
        head = Gtk.Box(spacing=4)
        head.pack_start(title, True, True, 0)
        head.pack_start(close, False, False, 0)
        head.show_all()
        view.connect("notify::title", lambda *_: (title.set_text(view.get_title() or "Page"), self.show_state(view)))
        for change in ("notify::uri", "notify::estimated-load-progress", "notify::is-loading"):
            view.connect(change, lambda *_: self.show_state(view))
        view.connect("create", lambda parent, _action: self.tab(related=parent))
        view.connect("close", lambda *_: self.close(view))
        view.connect("decide-policy", self.decide)
        view.connect("permission-request", lambda _view, request: request.deny() or True)
        view.connect("web-process-terminated", lambda *_: view.load_alternate_html(
            "<body style='font:18px sans-serif;padding:40px'>This page stopped working. Reload to try again.", view.get_uri() or "about:blank", None))
        view.show()
        number = self.book.append_page(view, head)
        self.book.set_tab_reorderable(view, True)
        self.book.set_show_tabs(self.book.get_n_pages() > 1)
        if focus:
            self.book.set_current_page(number)
        if uri:
            view.load_uri(uri)
        elif not related:
            self.home(view)
            self.entry.grab_focus()
        return view

    def close(self, view):
        number = self.book.page_num(view)
        if number < 0:
            return
        self.book.remove_page(number)
        view.destroy()
        if not self.book.get_n_pages():
            self.window.destroy()
            return
        self.book.set_show_tabs(self.book.get_n_pages() > 1)

    def show_state(self, view):
        if not self.window or view is not self.view():
            return False
        uri = view.get_uri() or ""
        if not self.entry.is_focus():
            self.entry.set_text("" if uri in ("", "about:blank", "sticker:start") else uri)
        progress = view.get_estimated_load_progress()
        self.entry.set_progress_fraction(progress if view.is_loading() else 0)
        symbol = "process-stop-symbolic" if view.is_loading() else "view-refresh-symbolic"
        self.reload.set_image(Gtk.Image.new_from_icon_name(symbol, Gtk.IconSize.BUTTON))
        self.back.set_sensitive(view.can_go_back())
        self.forward.set_sensitive(view.can_go_forward())
        saved = any(page["uri"] == uri for page in self.saved())
        self.star.set_image(Gtk.Image.new_from_icon_name("starred-symbolic" if saved else "non-starred-symbolic", Gtk.IconSize.BUTTON))
        self.window.set_title(f"{view.get_title() or 'Sticker Browser'} - {self.profile['name']}")
        return False

    # Pages.

    def saved(self):
        try:
            return json.loads(self.saved_file.read_text())
        except (OSError, ValueError):
            return []

    def keep(self):
        view = self.view()
        uri = view.get_uri() or ""
        if not uri.startswith(("http", "file")):
            return
        pages = self.saved()
        rest = [page for page in pages if page["uri"] != uri]
        if len(rest) == len(pages):
            rest.append({"uri": uri, "title": view.get_title() or uri})
        self.saved_file.write_text(json.dumps(rest, indent=1))
        self.show_state(view)

    def home(self, view):
        c = look.Settings().colours
        links = "".join(f'<a href="{html.escape(p["uri"], True)}">{html.escape(p["title"][:60])}</a>' for p in self.saved())
        search = self.profile.get("search") or DEFAULT_SEARCH
        parts = urllib.parse.urlsplit(search.replace("{}", ""))
        values = urllib.parse.parse_qsl(parts.query, keep_blank_values=True)
        name = next((k for k, v in values if not v), "q")
        fixed = "".join(f'<input type="hidden" name="{html.escape(k, True)}" value="{html.escape(v, True)}">' for k, v in values if v)
        action = html.escape(urllib.parse.urlunsplit((parts.scheme, parts.netloc, parts.path, "", "")), True)
        page = f"""<!doctype html><meta charset="utf-8"><title>Start</title><style>
body{{margin:0;min-height:100vh;display:flex;flex-direction:column;align-items:center;justify-content:center;background:{c['soft']};color:{c['ink']};font:15px Nunito,sans-serif}}
.card{{background:{c['paper']};border:3px solid {c['ink']};border-radius:28px;box-shadow:0 7px 0 {c['ink']};padding:26px 34px;width:520px;text-align:center}}
input{{width:92%;font:inherit;padding:11px 16px;border:3px solid {c['ink']};border-radius:22px;outline:none}}
a{{display:inline-block;margin:6px 4px;padding:7px 14px;background:{c['accent']};color:{c['ink']};border:2px solid {c['ink']};border-radius:16px;text-decoration:none;font-weight:800}}
</style><div class="card"><h1>{html.escape(self.profile['name'])}</h1>
<form action="{action}">{fixed}<input name="{html.escape(name, True)}" placeholder="Search" autofocus></form>
<p>{links or 'Pages saved with the star appear here.'}</p></div>"""
        view.load_html(page, "sticker:start")

    def entered(self, entry):
        if entry.get_text().strip():
            view = self.view()
            view.load_uri(address(entry.get_text(), self.profile.get("search", "")))
            view.grab_focus()

    def reload_or_stop(self):
        view = self.view()
        view.stop_loading() if view.is_loading() else view.reload()

    def decide(self, _view, decision, kind):
        if kind == WebKit2.PolicyDecisionType.RESPONSE and not decision.is_mime_type_supported():
            decision.download()
            return True
        if kind == WebKit2.PolicyDecisionType.NAVIGATION_ACTION:
            action = decision.get_navigation_action()
            # A middle click or Ctrl+click opens a link in a tab of its own, behind this one.
            if action.get_mouse_button() == 2 or (action.get_mouse_button() == 1 and action.get_modifiers() & Gdk.ModifierType.CONTROL_MASK):
                self.tab(action.get_request().get_uri(), focus=False)
                decision.ignore()
                return True
        return False

    def download(self, _context, download):
        def place(download, suggested):
            folder = Path(GLib.get_user_special_dir(GLib.UserDirectory.DIRECTORY_DOWNLOAD) or Path.home() / "Downloads")
            folder.mkdir(parents=True, exist_ok=True)
            name = os.path.basename(suggested or "").lstrip(".") or "download"
            path, count = folder / name, 1
            while path.exists():
                count += 1
                path = folder / f"{Path(name).stem} ({count}){Path(name).suffix}"
            download.set_destination(path.as_uri())
            download.saved_as = path
            return True

        def finished(download):
            path = getattr(download, "saved_as", None)
            if path and path.exists():
                subprocess.Popen(["notify-send", "Downloaded", path.name])

        download.connect("decide-destination", place)
        download.connect("finished", finished)
        download.connect("failed", lambda _d, error: subprocess.Popen(["notify-send", "Download failed", error.message[:200]]))

    # Profiles.

    def profile_menu(self, _button, event):
        menu = Gtk.Menu()
        for other in profiles()["profiles"]:
            if other["id"] != self.profile["id"]:
                item = Gtk.MenuItem(label=f"Open {other['name']}")
                item.connect("activate", lambda _i, ident=other["id"]: subprocess.Popen(
                    [sys.executable, str(Path(__file__).resolve()), "--profile", ident], start_new_session=True))
                menu.append(item)
        item = Gtk.MenuItem(label="Settings for this profile")
        item.connect("activate", lambda *_: self.edit_profile())
        menu.append(item)
        menu.show_all()
        menu.popup_at_pointer(event)
        self.menu = menu
        return True

    def edit_profile(self):
        dialog = Gtk.Dialog(title="Profile", transient_for=self.window, modal=True)
        dialog.add_buttons("Cancel", Gtk.ResponseType.CANCEL, "Save", Gtk.ResponseType.OK)
        grid = Gtk.Grid(column_spacing=10, row_spacing=8, margin=14)
        fields = {}
        for row, (key, words, hint) in enumerate((("name", "Name", ""), ("search", "Search address", "{} stands for the words"),
                                                  ("proxy", "Proxy", "empty for none, or http://host:port"))):
            grid.attach(Gtk.Label(label=words, xalign=0), 0, row, 1, 1)
            fields[key] = Gtk.Entry(text=self.profile.get(key, ""), placeholder_text=hint, width_chars=44, activates_default=True)
            grid.attach(fields[key], 1, row, 1, 1)
        grid.attach(Gtk.Label(label="A changed proxy applies the next time this profile is opened.", xalign=0), 0, 3, 2, 1)
        dialog.get_content_area().add(grid)
        dialog.set_default_response(Gtk.ResponseType.OK)
        dialog.show_all()
        if dialog.run() == Gtk.ResponseType.OK:
            data = profiles()
            for entry in data["profiles"]:
                if entry["id"] == self.profile["id"]:
                    entry.update({key: field.get_text().strip() for key, field in fields.items()})
                    entry["name"] = entry["name"] or self.profile["name"]
                    self.profile = entry
            save_profiles(data)
        dialog.destroy()

    # Keys.

    def find(self, entry):
        controller = self.view().get_find_controller()
        if entry.get_text():
            controller.search(entry.get_text(), WebKit2.FindOptions.CASE_INSENSITIVE | WebKit2.FindOptions.WRAP_AROUND, 200)
        else:
            controller.search_finish()

    def key(self, _window, event):
        name = Gdk.keyval_name(event.keyval)
        control = event.state & Gdk.ModifierType.CONTROL_MASK
        alt = event.state & Gdk.ModifierType.MOD1_MASK
        view = self.view()
        step = {"Tab": 1, "ISO_Left_Tab": -1, "Page_Down": 1, "Page_Up": -1}
        if control and name in step:
            self.book.set_current_page((self.book.get_current_page() + step[name]) % self.book.get_n_pages())
            return True
        actions = {}
        if control:
            actions = {"l": self.entry.grab_focus, "t": self.tab, "w": lambda: self.close(view), "r": view.reload, "d": self.keep,
                       "q": self.window.destroy, "f": lambda: (self.finder.set_search_mode(True), self.find_entry.grab_focus()),
                       "plus": lambda: view.set_zoom_level(min(3, view.get_zoom_level() + 0.1)),
                       "equal": lambda: view.set_zoom_level(min(3, view.get_zoom_level() + 0.1)),
                       "minus": lambda: view.set_zoom_level(max(0.4, view.get_zoom_level() - 0.1)),
                       "0": lambda: view.set_zoom_level(1)}
        elif alt:
            actions = {"Left": view.go_back, "Right": view.go_forward, "Home": lambda: self.home(view)}
        elif name == "F5":
            actions = {"F5": view.reload}
        elif name == "Escape":
            if self.finder.get_search_mode():
                view.get_find_controller().search_finish()
                self.finder.set_search_mode(False)
                return True
            if view.is_loading():
                view.stop_loading()
                return True
        if name in actions:
            actions[name]()
            return True
        return False


def main(arguments):
    data = profiles()
    wanted = data.get("default", "direct")
    if "--profile" in arguments:
        at = arguments.index("--profile")
        wanted = (arguments[at + 1:at + 2] or [wanted])[0]
        del arguments[at:at + 2]
    profile = next((p for p in data["profiles"] if p["id"] == wanted), data["profiles"][0])
    GLib.set_prgname("sticker-browser")
    uris = [a if "://" in a or os.path.exists(a) else address(a, profile.get("search", "")) for a in arguments]
    return Browser(profile).run([sys.argv[0], *uris])


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
