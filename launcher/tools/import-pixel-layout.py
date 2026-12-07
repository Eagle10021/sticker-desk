#!/usr/bin/env python3
"""
Copies the Pixel launcher's dock, its folders and the apps on its first page into Sticker
Launcher, over adb (USB or wireless debugging).

The Pixel launcher's report (dumpsys) gives each app's component and the dock positions; which
app is in which folder is read by opening each folder on screen. The Pixel launcher is made the
home app for a few seconds for this, then the previous home app is put back.

Usage: import-pixel-layout.py [adb serial]
"""
import base64, json, re, subprocess, sys, time, xml.etree.ElementTree as ET

ADB = [__import__("os").path.expanduser("~/GamesAndFiles/AndroidVD/platform-tools/adb")]
if len(sys.argv) > 1: ADB += ["-s", sys.argv[1]]
PIXEL = "com.google.android.apps.nexuslauncher"
PIXEL_HOME = PIXEL + "/.NexusLauncherActivity"
OURS = "io.github.eagle10021.stickerlauncher"

def sh(*args): return subprocess.run(ADB + ["shell", *args], capture_output=True, text=True, timeout=60).stdout

def screen():
    for _ in range(4):
        sh("uiautomator", "dump", "/sdcard/window.xml")
        text = sh("cat", "/sdcard/window.xml")
        if text.startswith("<?xml"): return ET.fromstring(text)
        time.sleep(1)
    raise SystemExit("Could not read the screen")

def centre(node):
    a, b, c, d = map(int, re.findall(r"\d+", node.get("bounds")))
    return (a + c) // 2, (b + d) // 2

def model():
    """Each item of the Pixel launcher's data model: type, component, container, screen, cell, title."""
    text = sh("dumpsys", "activity", PIXEL_HOME, "--all")
    block = text.split("Data Model:", 1)[1].split("---- extra items", 1)[0]
    items = []
    for entry in re.split(r"\n\s*ItemInfo\(", block)[1:]:
        flat = " ".join(entry.split())
        get = lambda pattern: (re.search(pattern, flat) or [None, None])[1]
        container = "hotseat" if "hotseat {" in flat else "workspace" if "workspace {" in flat else "folder"
        if "predicted_hotseat_container" in flat or "type=14" in flat: continue
        cell = re.search(r"cell\((-?\d+),(-?\d+)\)", flat)
        items.append(dict(type=get(r"type=(\w+)"), component=get(r"ComponentInfo\{([^}]*)\}") if "type=APP" in flat else None,
                          container=container, screen=int(get(r"screen=(-?\d+)") or -1),
                          x=int(cell[1]) if cell else -1, y=int(cell[2]) if cell else -1, title=get(r"title=([^;)]*?)(?:;| supports|\)|$)")))
    return items, text

def folder_apps(node):
    """Taps a folder icon and returns the labels inside, page by page."""
    x, y = centre(node)
    sh("input", "tap", str(x), str(y)); time.sleep(1.5)
    labels = []
    for _ in range(6):
        root = screen()
        content = next((n for n in root.iter() if n.get("resource-id", "").endswith("folder_content")), None)
        if content is None: break
        new = [n.get("text") or n.get("content-desc") for n in content.iter() if n.get("class", "").endswith("TextView") and (n.get("text") or n.get("content-desc"))]
        added = [l for l in new if l not in labels]
        if not added: break
        labels += added
        a, b, c, d = map(int, re.findall(r"\d+", content.get("bounds")))
        sh("input", "swipe", str(c - 40), str((b + d) // 2), str(a + 40), str((b + d) // 2), "250"); time.sleep(1)
    sh("input", "keyevent", "KEYCODE_BACK"); time.sleep(1)
    return labels

def main():
    home = sh("cmd", "package", "resolve-activity", "--brief", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.HOME").strip().splitlines()[-1]
    items, report = model()
    grid = re.search(r"launcher_(\d+)_by_(\d+)\.db", report)
    cols, rows = (int(grid[1]), int(grid[2])) if grid else (4, 6)
    by_title = {}
    for it in items:
        if it["type"] == "APP" and it["title"]: by_title.setdefault(it["title"].strip(), []).append(it["component"])
    folders, dock, cells = [], [], []
    try:
        sh("cmd", "package", "set-home-activity", PIXEL_HOME)
        sh("input", "keyevent", "KEYCODE_HOME"); time.sleep(2); sh("input", "keyevent", "KEYCODE_HOME"); time.sleep(2)
        root = screen()
        hotseat = next(n for n in root.iter() if n.get("resource-id", "").endswith("/hotseat"))
        workspace = next((n for n in root.iter() if n.get("resource-id", "").endswith("/workspace")), None)
        def read(node):
            desc = node.get("content-desc", "")
            folder = re.match(r"Folder: (.*), [^,]*items?$", desc)
            if folder:
                labels = folder_apps(node)
                comps = [by_title[l].pop(0) for l in labels if by_title.get(l)]
                folders.append({"name": folder[1].strip() or "Folder", "apps": comps})
                return "folder#%d" % (len(folders) - 1)
            if desc and not desc.startswith("Predicted app") and by_title.get(desc): return by_title[desc][0]
            return None
        def icon(n):
            desc = n.get("content-desc", "")
            return (n.get("class", "").endswith("TextView") and desc) or (n.get("class", "").endswith("FrameLayout") and desc.startswith("Folder: "))
        icons = sorted([n for n in hotseat.iter() if icon(n)], key=lambda n: centre(n)[0])
        dock = [e for e in (read(n) for n in icons) if e]
        # The first page: its own app and folder icons, at their cells.
        page = [n for n in (workspace.iter() if workspace is not None else []) if re.match(r"(Folder: .*|[^,]+)$", n.get("content-desc", "")) and n.get("class", "").endswith(("TextView", "FrameLayout"))
                and n.get("resource-id", "") == ""]
        for n in page:
            desc = n.get("content-desc")
            title = re.sub(r"^Folder: (.*), [^,]*items?$", r"\1", desc).strip()
            spot = next((it for it in items if it["container"] == "workspace" and (it["title"] or "").strip() == title), None)
            entry = read(n)
            if entry and spot: cells.append({"entry": entry, "x": spot["x"], "y": spot["y"]})
    finally:
        sh("cmd", "package", "set-home-activity", home)
        sh("input", "keyevent", "KEYCODE_HOME")
    layout = {"dock": dock, "folders": folders, "grid": {"cols": cols, "rows": rows, "items": cells}}
    print(json.dumps(layout, indent=1))
    if not dock and not cells: raise SystemExit("Nothing was read, so nothing was changed")
    encoded = base64.b64encode(json.dumps(layout).encode()).decode()
    print(sh("am", "broadcast", "-n", OURS + "/.ImportLayout", "--es", "layout64", encoded).strip())

main()
