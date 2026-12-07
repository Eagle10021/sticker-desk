#!/usr/bin/env python3
"""Sticker Chat: a language model that runs on the laptop itself, with no network.

The model is run by llama.cpp's server, started when the window opens and stopped when it closes (or
with Unload), so its memory is only taken while the chat is in use. Replies are shown word by word as
they are made, with the speed under each one. The models of a llama.cpp server elsewhere (settings.json
"remote") are offered too; that server is only asked, never started.

Models this small cannot be trusted to call tools, so the chat does the looking up itself and gives
the model what it found: the laptop's own state when a question is about it, and, with Web on, the top
results from a SearXNG server.
"""
import ctypes
import http.client
import json
import os
import signal
import socket
import subprocess
import sys
import threading
import time
import urllib.parse
import urllib.request
from datetime import datetime
from pathlib import Path

import gi

gi.require_version("Gtk", "3.0")
gi.require_version("Gdk", "3.0")
from gi.repository import Gdk, GLib, Gtk, Pango  # noqa: E402

import look  # noqa: E402

HOME = Path(GLib.get_user_data_dir()) / "sticker-chat"
MODELS = [HOME / "models", Path("/usr/local/share/sticker-chat/models")]
SERVER = next((p for p in (HOME / "llama-server", Path("/usr/local/lib/sticker-chat/llama-server")) if p.exists()),
              Path("/usr/local/lib/sticker-chat/llama-server"))
CONFIG = Path(GLib.get_user_config_dir()) / "sticker-chat" / "settings.json"
PORT = 8091
CONTEXT = 2048
REMOTE_BUDGET = 12000  # tokens of conversation sent to a remote model
ASK = "You are a friendly helper living on a 2004 ThinkPad R51. Keep answers short and clear."
SEARCH = "http://phrolova:8080"  # SearXNG; settings.json "search" overrides it
# Which facts a question is about, by the words in it. "all" gives every fact.
TOPICS = {
    "battery": ("battery", "charge", "charging", "charged", "power", "plugged", "mains"),
    "heat": ("temperature", "temp", "hot", "heat", "warm", "fan", "cool"),
    "memory": ("memory", "ram"),
    "disk": ("disk", "storage", "space", "drive", "full"),
    "uptime": ("uptime", "running", "busy", "load"),
    "cpu": ("cpu", "processor", "speed", "mhz", "ghz"),
    "wifi": ("wifi", "wi-fi", "network", "internet", "signal", "connected", "online"),
    "all": ("system", "specs", "kernel", "linux", "this laptop", "this computer", "my laptop", "you running", "status"),
}

# Names for the model files the chat knows; any other .gguf file is shown by its file name.
KNOWN = {
    "SmolLM2-135M-Instruct-Q8_0.gguf": "SmolLM2 135M · quick",
    "SmolLM2-360M-Instruct-Q8_0.gguf": "SmolLM2 360M",
    "Qwen2.5-0.5B-Instruct-Q8_0.gguf": "Qwen2.5 0.5B · smartest, slow",
}


def models():
    found = {}
    for folder in MODELS:
        for path in sorted(folder.glob("*.gguf")) if folder.is_dir() else []:
            found.setdefault(path.name, path)
    order = list(KNOWN)
    return sorted(found.values(), key=lambda p: (order.index(p.name) if p.name in order else len(order), p.name))


def title(path):
    return KNOWN.get(path.name, path.stem)


def settings():
    try:
        return json.loads(CONFIG.read_text())
    except (OSError, ValueError):
        return {}


def save(values):
    """The settings may hold a server key, so the file is readable by its owner only."""
    CONFIG.parent.mkdir(parents=True, exist_ok=True)
    part = CONFIG.with_suffix(".tmp")
    with os.fdopen(os.open(part, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "w") as out:
        json.dump(values, out, indent=1)
    os.replace(part, CONFIG)


def processor():
    try:
        for line in open("/proc/cpuinfo"):
            if line.startswith("model name"):
                return " ".join(line.split(":", 1)[1].replace("(R)", "").replace("(TM)", "").split())
    except OSError:
        pass
    return "this processor"


def read(path, default=""):
    try:
        return Path(path).read_text().strip()
    except OSError:
        return default


def topics(question):
    """The fact groups a question asks about, from its words."""
    words = " " + "".join(ch if ch.isalnum() or ch == "-" else " " for ch in question.lower()) + " "
    found = {topic for topic, keys in TOPICS.items() if any(f" {key} " in words for key in keys)}
    return set(TOPICS) - {"all"} if "all" in found else found


def system_facts(wanted):
    """The laptop's state in short lines, from /proc and /sys (nothing that needs root), only the groups asked for."""
    facts = []
    if "cpu" in wanted or len(wanted) > 3:
        facts.append(f"Laptop: IBM ThinkPad R51, {processor()}, {os.uname().sysname} {os.uname().release}")
    battery = Path("/sys/class/power_supply/BAT0")
    if "battery" in wanted and battery.exists():
        facts.append(f"Battery charge: {read(battery / 'capacity', '?')}%, "
                     + ("plugged in" if read("/sys/class/power_supply/AC/online") == "1" else "running on battery"))
        full, design = read(battery / "energy_full"), read(battery / "energy_full_design")
        if full.isdigit() and design.isdigit() and int(design):
            facts.append(f"Battery health: {int(full) * 100 // int(design)}% of its capacity when new (worn out)"
                         if int(full) * 100 // int(design) < 40 else
                         f"Battery health: {int(full) * 100 // int(design)}% of its capacity when new")
    if "heat" in wanted:
        for hwmon in Path("/sys/class/hwmon").glob("hwmon*"):
            if read(hwmon / "name") == "thinkpad":
                temp, fan = read(hwmon / "temp1_input"), read(hwmon / "fan1_input")
                if temp.lstrip("-").isdigit():
                    facts.append(f"CPU temperature: {int(temp) // 1000} °C" + (f", fan {fan} RPM" if fan.isdigit() else ""))
    if "memory" in wanted:
        info = dict(line.split(":", 1) for line in read("/proc/meminfo").splitlines() if ":" in line)
        total = int(info.get("MemTotal", "0 kB").split()[0]) // 1024
        free = int(info.get("MemAvailable", "0 kB").split()[0]) // 1024
        facts.append(f"Memory: {total - free} MB used of {total} MB")
    if "disk" in wanted:
        disk = os.statvfs(Path.home())
        facts.append(f"Disk: {disk.f_bavail * disk.f_frsize / 1e9:.1f} GB free of {disk.f_blocks * disk.f_frsize / 1e9:.1f} GB")
    if "uptime" in wanted:
        up = float(read("/proc/uptime", "0").split()[0])
        facts.append(f"Uptime: {int(up // 3600)} h {int(up % 3600 // 60)} min, load {read('/proc/loadavg', '0').split()[0]}")
    freq = read("/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq")
    if "cpu" in wanted and freq.isdigit():
        facts.append(f"CPU speed now: {int(freq) // 1000} MHz")
    if "wifi" in wanted:
        try:
            wifi = subprocess.run(["nmcli", "-t", "-f", "active,ssid,signal", "dev", "wifi"], capture_output=True,
                                  text=True, timeout=3).stdout
            for line in wifi.splitlines():
                if line.startswith("yes:") and line.count(":") >= 2:
                    name, strength = line[4:].rsplit(":", 1)
                    facts.append(f"Wi-Fi: connected to {name}, signal {strength}%")
        except (OSError, subprocess.SubprocessError):
            pass
    return facts


def web_search(question, server):
    """The top three results from SearXNG: (title, url, text)."""
    address = server.rstrip("/") + "/search?" + urllib.parse.urlencode({"q": question, "format": "json"})
    with urllib.request.urlopen(urllib.request.Request(address, headers={"User-Agent": "sticker-chat"}), timeout=20) as answer:
        results = json.load(answer).get("results", [])
    found = []
    for result in results:
        text = " ".join((result.get("content") or "").split())
        if text:
            found.append((result.get("title", ""), result.get("url", ""), text[:240]))
        if len(found) == 3:
            break
    return found


def style(c):
    css = f"""
window {{ background: {c['paper']}; }}
.top {{ background: {c['bar']}; padding: 8px 12px; }}
.top label {{ color: #fff3fa; }}
.top .name {{ font-size: 16px; font-weight: 900; }}
.top .faint {{ opacity: 0.75; font-size: 11px; }}
.top combobox button {{ border-radius: 14px; }}
.bubble {{ border: 2px solid {c['ink']}; border-radius: 16px; padding: 8px 12px; box-shadow: 0 3px {c['ink']}; }}
.bubble label {{ color: {c['ink']}; }}
.mine {{ background: {c['accent']}; }}
.theirs {{ background: {c['soft']}; }}
.speed {{ color: {c['ink']}; opacity: 0.65; font-size: 11px; }}
.hello {{ color: {c['ink']}; font-size: 15px; }}
.bottom {{ background: {c['warm']}; border-top: 3px solid {c['ink']}; padding: 8px 10px; }}
.bottom entry {{ background: {c['paper']}; color: {c['ink']}; border: 2px solid {c['ink']}; border-radius: 16px; padding: 6px 12px; }}
.bottom button:checked {{ background: {c['accent']}; }}
.used {{ color: {c['ink']}; font-size: 11px; font-weight: bold; background: {c['warm']}; border: 2px solid {c['ink']}; border-radius: 10px; padding: 1px 8px; }}
.source {{ padding: 0 4px; font-size: 11px; }}
expander title label {{ color: {c['ink']}; font-size: 11px; font-weight: bold; }}
.facts {{ color: {c['ink']}; font-size: 11px; opacity: 0.85; }}
.top button {{ border-radius: 14px; font-weight: bold; padding: 4px 12px; background: {c['paper']}; }}
.top button label {{ color: {c['ink']}; }}
.bottom button {{ border: 2px solid {c['ink']}; border-radius: 16px; background: {c['paper']}; color: {c['ink']}; font-weight: bold; padding: 4px 14px; }}
"""
    provider = Gtk.CssProvider()
    provider.load_from_data(css.encode())
    Gtk.StyleContext.add_provider_for_screen(Gdk.Screen.get_default(), provider, Gtk.STYLE_PROVIDER_PRIORITY_USER + 1)


def label(words, *classes, wrap=False):
    item = Gtk.Label(label=words, xalign=0)
    if wrap:
        item.set_line_wrap(True)
        item.set_line_wrap_mode(Pango.WrapMode.WORD_CHAR)
        item.set_selectable(True)
        item.set_can_focus(False)
    for name in classes:
        item.get_style_context().add_class(name)
    return item


class Engine:
    """Where replies come from: llama-server here, for one model at a time on the loopback address,
    or a llama.cpp server elsewhere (its router loads models when asked)."""

    def __init__(self):
        self.process = None
        self.model = None      # a Path here, or the remote model's name
        self.remote = None     # {"name", "url", "key"} while a remote model is used

    @staticmethod
    def tied():
        """In the new server: end it when the chat that started it ends, however that happens."""
        ctypes.CDLL(None).prctl(1, signal.SIGTERM)  # PR_SET_PDEATHSIG

    def start(self, model):
        self.stop()
        self.remote = None
        # A server left by a chat that was killed would hold the port.
        subprocess.run(["pkill", "-u", str(os.getuid()), "-f", f"^{SERVER} .*--port {PORT}"], check=False)
        self.model = model
        self.process = subprocess.Popen(
            [str(SERVER), "-m", str(model), "--host", "127.0.0.1", "--port", str(PORT), "-c", str(CONTEXT),
             "-t", str(os.cpu_count() or 1), "--jinja", "-np", "1", "--no-webui"],
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True, preexec_fn=self.tied)

    def use(self, remote, model):
        self.stop()
        self.remote, self.model = remote, model

    def link(self, timeout):
        if not self.remote:
            return http.client.HTTPConnection("127.0.0.1", PORT, timeout=timeout)
        where = urllib.parse.urlsplit(self.remote["url"])
        kind = http.client.HTTPSConnection if where.scheme == "https" else http.client.HTTPConnection
        return kind(where.hostname, where.port or (443 if where.scheme == "https" else 80), timeout=timeout)

    def headers(self):
        found = {"Content-Type": "application/json"}
        if self.remote and self.remote.get("key"):
            found["Authorization"] = f"Bearer {self.remote['key']}"
        return found

    def ask(self, method, path, body=None, timeout=5):
        link = self.link(timeout)
        try:
            link.request(method, path, json.dumps(body) if body is not None else None, self.headers())
            answer = link.getresponse()
            return answer.status, answer.read()
        finally:
            link.close()

    def ready(self):
        """True once the model can answer; None if it cannot (server died, or remote unreachable)."""
        if self.remote:
            try:
                return True if self.ask("GET", "/v1/models", timeout=4)[0] == 200 else None
            except OSError:
                return None
        if not self.process or self.process.poll() is not None:
            return None
        try:
            return self.ask("GET", "/health", timeout=2)[0] == 200
        except OSError:
            return False

    def preload(self):
        """Asks a remote router to load the model now rather than on the first question."""
        try:
            self.ask("POST", "/models/load", {"model": self.model}, timeout=10)
        except OSError:
            pass

    def unload(self):
        if self.remote:
            try:
                self.ask("POST", "/models/unload", {"model": self.model}, timeout=10)
            except OSError:
                pass
        else:
            self.stop()

    @property
    def loaded(self):
        return bool(self.remote) or bool(self.process and self.process.poll() is None)

    def stop(self):
        if self.process and self.process.poll() is None:
            os.killpg(self.process.pid, signal.SIGTERM)
            try:
                self.process.wait(5)
            except subprocess.TimeoutExpired:
                os.killpg(self.process.pid, signal.SIGKILL)
        self.process = None

    def reply(self, prepare, word, done, thinking):
        """Streams a reply; prepare() gives the messages (it may look things up first), word(text) is
        told each piece, thinking() while a model reasons before answering, done(tokens, seconds, total,
        error) the end. Returns a function that stops it."""
        stopped = threading.Event()
        holder = {}

        def run():
            tokens, error, began, first = 0, None, time.monotonic(), None
            try:
                messages = prepare()
                if stopped.is_set():
                    raise OSError("stopped")
                link = self.link(600)
                holder["link"] = link
                body = {"messages": messages, "stream": True, "temperature": 0.7, "cache_prompt": True,
                        "max_tokens": 1024 if self.remote else 512}
                if self.remote:
                    body["model"] = self.model
                    body["chat_template_kwargs"] = {"enable_thinking": False}  # Qwen3: answer straight away
                link.request("POST", "/v1/chat/completions", json.dumps(body), self.headers())
                answer = link.getresponse()
                if answer.status != 200:
                    raise OSError(f"the model answered {answer.status}")
                told = False
                for line in answer:
                    if stopped.is_set():
                        break
                    line = line.strip()
                    if not line.startswith(b"data:"):
                        continue
                    data = line[5:].strip()
                    if data == b"[DONE]":
                        break
                    delta = json.loads(data)["choices"][0].get("delta", {})
                    piece = delta.get("content") or ""
                    if delta.get("reasoning_content") and not told:
                        told = True
                        GLib.idle_add(thinking)
                    if piece:
                        if first is None:
                            first = time.monotonic()
                        tokens += 1
                        GLib.idle_add(word, piece)
            except (OSError, ValueError, KeyError, IndexError) as problem:
                if not stopped.is_set():
                    error = str(problem)
            finally:
                if "link" in holder:
                    holder["link"].close()
            # Speed counts from the first word: the wait before it is the model reading the question.
            spent = time.monotonic() - (first or began)
            GLib.idle_add(done, tokens, spent, time.monotonic() - began, error)

        def stop():
            stopped.set()
            link = holder.get("link")
            if link and link.sock:
                try:
                    link.sock.shutdown(socket.SHUT_RDWR)
                except OSError:
                    pass

        threading.Thread(target=run, daemon=True).start()
        return stop


class Chat:
    def __init__(self):
        self.engine = Engine()
        self.history = []
        self.stop = None
        self.found = models()
        self.saved = settings()
        self.remote = self.saved.get("remote")
        self.search = self.saved.get("search", SEARCH)
        style(look.Settings().colours)
        self.window = Gtk.Window(title="Sticker Chat")
        self.window.set_default_size(580, 640)
        self.window.set_icon_name("user-available")
        self.window.connect("destroy", self.leave)

        page = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        top = Gtk.Box(spacing=8)
        top.get_style_context().add_class("top")
        words = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        words.pack_start(label("Sticker Chat", "name"), False, False, 0)
        self.status = label("", "faint")
        self.status.set_ellipsize(Pango.EllipsizeMode.END)
        words.pack_start(self.status, False, False, 0)
        top.pack_start(words, True, True, 0)
        self.load = Gtk.Button(label="Unload")
        self.load.set_tooltip_text("Free the model's memory, or load it again")
        self.load.connect("clicked", self.toggle_load)
        top.pack_end(self.load, False, False, 0)
        self.choice = Gtk.ComboBoxText()
        for path in self.found:
            self.choice.append(f"local:{path}", title(path))
        self.choice.connect("changed", self.chosen)
        top.pack_end(self.choice, False, False, 0)
        page.pack_start(top, False, False, 0)

        self.scroller = Gtk.ScrolledWindow(hscrollbar_policy=Gtk.PolicyType.NEVER)
        self.list = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=10, margin=12)
        self.scroller.add(self.list)
        self.list.connect("size-allocate", lambda *_: self.to_end())
        page.pack_start(self.scroller, True, True, 0)

        bottom = Gtk.Box(spacing=8)
        bottom.get_style_context().add_class("bottom")
        self.entry = Gtk.Entry(placeholder_text="Ask something…")
        self.entry.connect("activate", self.send)
        bottom.pack_start(self.entry, True, True, 0)
        self.web = Gtk.ToggleButton(label="Web")
        self.web.set_tooltip_text("Look the question up on the web first (slower)")
        bottom.pack_start(self.web, False, False, 0)
        self.button = Gtk.Button(label="Send")
        self.button.connect("clicked", self.send)
        bottom.pack_start(self.button, False, False, 0)
        clear = Gtk.Button(label="New")
        clear.set_tooltip_text("Start a new conversation")
        clear.connect("clicked", self.fresh)
        bottom.pack_start(clear, False, False, 0)
        page.pack_start(bottom, False, False, 0)
        self.window.add(page)
        self.window.show_all()

        wanted = self.saved.get("model")
        if wanted and not wanted.startswith(("local:", "remote:")):
            wanted = f"local:{wanted}"  # older settings held a bare path
        self.wanted = wanted
        if self.remote:
            threading.Thread(target=self.find_remote, daemon=True).start()
        if not wanted or wanted.startswith("local:") or not self.remote:
            self.pick(wanted)

    def pick(self, wanted):
        ids = [row[1] for row in self.choice.get_model()]
        if not ids:
            self.hello("No models: put .gguf files in ~/.local/share/sticker-chat/models, or set a remote server.")
            self.busy(True)
            return
        self.choice.set_active(ids.index(wanted) if wanted in ids else 0)

    def find_remote(self):
        """Adds the remote server's models to the list, if it answers."""
        probe = Engine()
        probe.remote = self.remote
        try:
            status, body = probe.ask("GET", "/v1/models", timeout=5)
            names = [item["id"] for item in json.loads(body).get("data", [])] if status == 200 else []
        except (OSError, ValueError, KeyError):
            names = []
        GLib.idle_add(self.add_remote, names)

    def add_remote(self, names):
        place = self.remote.get("name", "Remote")
        for name in names:
            self.choice.append(f"remote:{name}", f"{place} · {name}")
        if self.wanted and self.wanted.startswith("remote:"):
            if self.wanted[7:] in names:
                self.pick(self.wanted)
            else:
                self.pick(None)
                self.status.set_text(f"{place} is not answering; using this laptop")
        return False

    def to_end(self):
        adjust = self.scroller.get_vadjustment()
        adjust.set_value(adjust.get_upper() - adjust.get_page_size())

    def hello(self, words):
        self.list.pack_start(label(words, "hello", wrap=True), False, False, 0)
        self.list.show_all()

    def bubble(self, words, mine):
        holder = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=3,
                         halign=Gtk.Align.END if mine else Gtk.Align.START)
        frame = Gtk.Box()
        frame.get_style_context().add_class("bubble")
        frame.get_style_context().add_class("mine" if mine else "theirs")
        text = label(words, wrap=True)
        text.set_max_width_chars(48)
        frame.pack_start(text, False, False, 0)
        holder.pack_start(frame, False, False, 0)
        speed = label("", "speed")
        if not mine:
            holder.extras = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=2)
            holder.pack_start(holder.extras, False, False, 0)
            holder.pack_start(speed, False, False, 0)
        self.list.pack_start(holder, False, False, 0)
        self.list.show_all()
        text.holder = holder
        return text, speed

    def panel(self, text, heading, lines=(), links=()):
        """A small fold-out under a reply with what was looked up, so the real numbers are always there
        to see, whatever the model made of them."""
        fold = Gtk.Expander(label=heading)
        inside = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=1, margin_start=14)
        if lines:
            facts = label("\n".join(lines), "facts", wrap=True)
            facts.set_max_width_chars(60)
            inside.pack_start(facts, False, False, 0)
        for name, url in links:
            link = Gtk.LinkButton.new_with_label(url, (name or url)[:60])
            link.set_halign(Gtk.Align.START)
            link.get_style_context().add_class("source")
            link.set_tooltip_text(url)
            inside.pack_start(link, False, False, 0)
        fold.add(inside)
        text.holder.extras.pack_start(fold, False, False, 0)
        text.holder.extras.show_all()
        return False

    def describe(self):
        if self.engine.remote:
            return f"{self.engine.remote.get('name', 'Remote')} · over the network"
        return f"Offline · {processor()}"

    def chosen(self, *_):
        ident = self.choice.get_active_id()
        if not ident:
            return
        self.saved = settings()
        self.saved["model"] = ident
        save(self.saved)
        self.wanted = ident
        self.start()

    def start(self):
        ident = self.wanted
        if self.stop:
            self.stop()
        self.busy(True)
        began = time.monotonic()
        if ident.startswith("remote:"):
            name = ident[7:]
            self.engine.use(self.remote, name)
            self.status.set_text(f"Asking {self.remote.get('name', 'the server')} to load {name}…")
            threading.Thread(target=self.engine.preload, daemon=True).start()
        else:
            path = Path(ident[6:])
            self.status.set_text(f"Loading {title(path)}…")
            self.engine.start(path)

        def wait():
            if self.wanted != ident:
                return False
            state = self.engine.ready()
            if state is None:
                self.status.set_text("The model would not start" if not self.engine.remote
                                     else f"{self.remote.get('name', 'The server')} is not answering")
                self.busy(False)
                self.ready(False)
                return False
            if not state:
                return True
            took = time.monotonic() - began
            self.status.set_text(self.describe() + ("" if self.engine.remote else f" · loaded in {took:.0f} s"))
            self.busy(False)
            self.ready(True)
            self.entry.grab_focus()
            return False

        GLib.timeout_add(400, wait)
        if not self.history:
            self.list.foreach(lambda child: child.destroy())
            if ident.startswith("remote:"):
                self.hello(f"Answers come from {self.remote.get('name', 'the server')} over the network; this laptop "
                           "only looks things up and shows them.")
            else:
                self.hello(f"Everything here is worked out by this laptop alone, on one {processor()} core. "
                           "No internet, no server. It is small, so it will sometimes be wrong.")

    def ready(self, loaded):
        self.load.set_label("Unload" if loaded else "Load")
        self.entry.set_sensitive(loaded)
        self.entry.set_placeholder_text("Ask something…" if loaded else "Press Load to chat")

    def toggle_load(self, *_):
        if self.engine.loaded and self.load.get_label() == "Unload":
            if self.stop:
                self.stop()
            remote = self.engine.remote
            threading.Thread(target=self.engine.unload, daemon=True).start() if remote else self.engine.unload()
            self.ready(False)
            self.button.set_sensitive(False)
            self.status.set_text(f"{remote.get('name', 'Server')} asked to unload it" if remote else "Unloaded · memory freed")
        else:
            self.start()

    def busy(self, waiting, writing=False):
        self.entry.set_sensitive(not waiting and not writing)
        self.choice.set_sensitive(not writing)
        self.load.set_sensitive(not waiting and not writing)
        self.button.set_label("Stop" if writing else "Send")
        self.button.set_sensitive(not waiting)

    def send(self, *_):
        if self.stop:
            self.stop()
            return
        question = self.entry.get_text().strip()
        if not question or not self.entry.get_sensitive():
            return
        self.entry.set_text("")
        self.bubble(question, True)
        self.history.append({"role": "user", "content": question})
        text, speed = self.bubble("…", False)
        speed.set_text("reading the question…")
        reply = []
        shown = [False]  # whether a redraw is already waiting

        def show():
            shown[0] = False
            text.set_text("".join(reply).lstrip())
            speed.set_text(f"{len(reply)} tokens")
            return False

        def word(piece):
            # Redrawn five times a second, not for every token: laying out the text again takes a good
            # part of the old processor's time.
            reply.append(piece)
            if not shown[0]:
                shown[0] = True
                GLib.timeout_add(200, show)
            return False

        def thinking():
            speed.set_text("thinking…")
            return False

        def done(tokens, spent, total, error):
            self.stop = None
            self.busy(False)
            self.entry.grab_focus()
            answer = "".join(reply).strip()
            text.set_text(answer or text.get_text())
            if error and not answer:
                text.set_text("Something went wrong.")
                speed.set_text(error)
                self.history.pop()
                return False
            self.history.append({"role": "assistant", "content": answer})
            rate = tokens / spent if spent > 0 and tokens > 1 else 0
            name = self.engine.model if self.engine.remote else title(self.engine.model)
            speed.set_text(f"{tokens} tokens · {rate:.1f} per second · {total:.0f} s in all · {name}")
            return False

        searching = self.web.get_active()
        history = self.trimmed()

        def prepare():
            """Looks things up away from the window and puts what was found before the question."""
            facts = [f"Now: {datetime.now():%A %d %B %Y, %H:%M}"]
            wanted = topics(question)
            if wanted:
                found = system_facts(wanted)
                facts += found
                GLib.idle_add(self.panel, text, "System info", found)
            if searching:
                GLib.idle_add(speed.set_text, "searching the web…")
                try:
                    results = web_search(question, self.search)
                except (OSError, ValueError) as problem:
                    results = []
                    GLib.idle_add(self.panel, text, f"Web search failed: {problem}"[:70])
                if results:
                    facts.append("Web results:")
                    facts += [f"- {name}: {snippet}" for name, _, snippet in results]
                    GLib.idle_add(self.panel, text, f"Web · {len(results)} results", (),
                                  [(name, url) for name, url, _ in results])
                GLib.idle_add(speed.set_text, "reading the question…")
            asked = "Facts:\n" + "\n".join(facts) + "\n\nUsing the facts if they help, answer: " + question
            return [{"role": "system", "content": ASK}] + history[:-1] + [{"role": "user", "content": asked}]

        self.busy(False, True)
        self.stop = self.engine.reply(prepare, word, done, thinking)

    def trimmed(self):
        """The conversation, cut from the oldest end so it fits in the model's memory."""
        budget = REMOTE_BUDGET if self.engine.remote else CONTEXT - 700
        kept, size = [], 0
        for message in reversed(self.history):
            size += len(message["content"]) // 3 + 8
            if size > budget and kept:
                break
            kept.insert(0, message)
        return kept

    def fresh(self, *_):
        if self.stop:
            self.stop()
        self.history = []
        self.list.foreach(lambda child: child.destroy())
        self.hello("New conversation.")
        self.entry.grab_focus()

    def leave(self, *_):
        if self.stop:
            self.stop()
        self.engine.stop()
        Gtk.main_quit()


def main():
    GLib.set_prgname("sticker-chat")
    chat = Chat()
    for number in (signal.SIGTERM, signal.SIGINT, signal.SIGHUP):
        GLib.unix_signal_add(GLib.PRIORITY_DEFAULT, number, lambda: chat.leave() or False)
    Gtk.main()
    return 0


if __name__ == "__main__":
    sys.exit(main())
