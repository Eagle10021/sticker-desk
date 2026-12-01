"""Readings from and requests to the machine: battery, sound, screen, network and weather."""
import json
import re
import shlex
import subprocess
import threading
import time
import urllib.parse
import urllib.request
from pathlib import Path

from gi.repository import GLib


def run(*command):
    try:
        return subprocess.run(command, capture_output=True, text=True, timeout=5).stdout
    except (OSError, subprocess.SubprocessError):
        return ""


def start(command):
    """Starts a program on its own, so that it outlives the desktop."""
    args = shlex.split(command) if isinstance(command, str) else list(command)
    try:
        subprocess.Popen(args, start_new_session=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    except OSError:
        run("notify-send", "Could not start", args[0] if args else "")


def power(command):
    """Asks systemd to sleep, restart or switch off, and says so if it refuses."""
    def ask():
        try:
            result = subprocess.run(shlex.split(command), capture_output=True, text=True, timeout=60)
            problem = result.stderr.strip() if result.returncode else ""
        except (OSError, subprocess.SubprocessError) as error:
            problem = str(error)
        if problem:
            run("notify-send", "The laptop did not do that", problem[:200])

    threading.Thread(target=ask, daemon=True).start()


def read(path):
    try:
        return Path(path).read_text().strip()
    except OSError:
        return ""


def battery():
    """(percent, charging), or None on a machine without a battery."""
    for supply in Path("/sys/class/power_supply").glob("BAT*"):
        capacity = read(supply / "capacity")
        if capacity.isdigit():
            return min(100, int(capacity)), read(supply / "status") in ("Charging", "Full")
    return None


def uptime():
    seconds = int(float((read("/proc/uptime") or "0").split()[0]))
    hours, minutes = seconds // 3600, seconds % 3600 // 60
    return f"{hours}h {minutes:02d}m" if hours else f"{minutes}m"


STEP = 5  # percent for each press of a volume button
AMP_TOP = 14
_asked = None  # the last percentage set from here

def volume():
    """(fraction, muted) of the main ALSA control, or muted by the ThinkPad's amplifier."""
    out = run("amixer", "get", "Master")
    level = re.search(r"\[(\d+)%\]", out)
    percent = int(level[1]) if level else 0
    # The sound chip has only 32 steps, so it answers with a figure near the one asked for. The
    # asked figure is the one shown, unless something else has since changed the level.
    if _asked is not None and abs(percent - _asked) <= 3:
        percent = _asked
    muted = "[off]" in out or (amp_controllable() and thinkpad_volume()[1])
    return percent / 100, muted


def set_volume(fraction):
    global _asked
    _asked = round(fraction * 100)
    run("amixer", "-q", "set", "Master", f"{round(fraction * 100)}%", "unmute")


def step_volume(direction):
    """One step up (1) or down (-1), landing on a multiple of the step."""
    percent = (round(volume()[0] * 100 / STEP) + direction) * STEP
    set_volume(min(100, max(0, percent)) / 100)


def toggle_mute():
    if amp_controllable():
        set_amp(muted=not thinkpad_volume()[1])
    else:
        run("amixer", "-q", "set", "Master", "toggle")


def amp_controllable():
    """Whether the ThinkPad's own amplifier can be set; its driver then lists a level command."""
    return "<level>" in read("/proc/acpi/ibm/volume")


def set_amp(level=None, muted=None):
    if level is not None:
        run("amixer", "-q", "-c", "ThinkPadEC", "cset", "name=Console Playback Volume", str(level))
    if muted is not None:
        run("amixer", "-q", "-c", "ThinkPadEC", "cset", "name=Console Playback Switch", "off" if muted else "on")


def thinkpad_volume():
    """The level of the ThinkPad's own amplifier, which its volume buttons change: (fraction, muted)."""
    text = read("/proc/acpi/ibm/volume")
    level = re.search(r"level:\s*(\d+)", text)
    if not level:
        return None
    return int(level[1]) / 14, bool(re.search(r"mute:\s*on", text))


def _backlight():
    found = sorted(Path("/sys/class/backlight").glob("*"), key=lambda p: not p.name.startswith("thinkpad"))
    return found[0] if found else None


def brightness():
    light = _backlight()
    if not light:
        return None
    return int(read(light / "actual_brightness") or read(light / "brightness") or 0) / max(1, int(read(light / "max_brightness") or 1))


def set_brightness(fraction):
    light = _backlight()
    if light:
        top = int(read(light / "max_brightness") or 1)
        try:
            (light / "brightness").write_text(str(max(1, round(fraction * top))))
        except OSError:
            pass


def wifi():
    """(radio on, name of the network), or None when the answer did not come.

    Asked of the network device itself. Listing the networks in range can start a scan, which takes
    this laptop's old card longer than the wait here, and made the icon flicker to disconnected."""
    radio = run("nmcli", "radio", "wifi").strip()
    devices = run("nmcli", "-t", "-f", "type,state,connection", "device")
    if not radio or not devices:
        return None
    name = ""
    for line in devices.splitlines():
        kind, state, connection = (line.split(":", 2) + ["", ""])[:3]
        if kind == "wifi" and state.startswith("connected"):
            name = connection.replace("\\:", ":")
    return radio == "enabled", name


def set_wifi(on):
    run("nmcli", "radio", "wifi", "on" if on else "off")


class Weather:
    """The forecast from Open-Meteo, which receives only the city's name, at most once an hour."""

    def __init__(self, changed):
        self.changed = changed
        self.data = None
        self.asked = ("", 0.0)
        self.busy = False

    def refresh(self, city):
        if not city or self.busy or (self.asked[0] == city and time.time() - self.asked[1] < 3600):
            return
        self.busy = True
        self.asked = (city, time.time())
        threading.Thread(target=self._fetch, args=(city,), daemon=True).start()

    def _fetch(self, city):
        def get(url):
            request = urllib.request.Request(url, headers={"User-Agent": "sticker-desk"})
            with urllib.request.urlopen(request, timeout=20) as answer:
                return json.load(answer)

        try:
            place = get("https://geocoding-api.open-meteo.com/v1/search?count=1&name=" + urllib.parse.quote(city))["results"][0]
            data = get("https://api.open-meteo.com/v1/forecast?timezone=auto&forecast_days=2"
                       f"&latitude={place['latitude']}&longitude={place['longitude']}"
                       "&current=temperature_2m,weather_code,relative_humidity_2m,wind_speed_10m"
                       "&hourly=temperature_2m,weather_code&daily=temperature_2m_max,temperature_2m_min")
            data["place"] = place["name"]
        except Exception:  # a missing network or an unknown city leaves the last forecast in place
            data = None
            self.asked = (city, time.time() - 3300)
        GLib.idle_add(self._done, data)

    def _done(self, data):
        self.busy = False
        if data:
            self.data = data
            self.changed()
        return False
