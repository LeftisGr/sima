"""
Drives SIMA on emulators or phones through adb, by the words on the screen.

    python tools/drive.py <serial> tap "Κλήση 112" | hold "Ζήτα βοήθεια, SOS" 1600 | text | shot file.png | wait "words" 30
"""
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

ADB = os.environ.get("ADB", os.path.expanduser("~/dev/android-sdk/platform-tools/adb.exe"))


def adb(serial, *args, binary=False):
    r = subprocess.run([ADB, "-s", serial, *args], capture_output=True, timeout=60)
    return r.stdout if binary else r.stdout.decode("utf-8", "replace")


def nodes(serial):
    for _ in range(4):
        # An old dump left behind would otherwise be read as the present screen.
        adb(serial, "shell", "rm -f /data/local/tmp/ui.xml; uiautomator dump /data/local/tmp/ui.xml")
        raw = adb(serial, "exec-out", "cat", "/data/local/tmp/ui.xml", binary=True)
        try:
            root = ET.fromstring(raw)
        except ET.ParseError:
            time.sleep(0.7)
            continue
        out = []
        for n in root.iter("node"):
            words = n.get("text") or n.get("content-desc")
            if words:
                x1, y1, x2, y2 = map(int, re.findall(r"-?\d+", n.get("bounds")))
                out.append((words, (x1 + x2) // 2, (y1 + y2) // 2))
        return out
    return []


def find(serial, words, tries=6, scroll=True):
    for k in range(tries):
        screen = nodes(serial)
        hits = [n for n in screen if n[0] == words] or [n for n in screen if words in n[0]]
        if hits:
            return hits[0]
        if scroll and k:
            adb(serial, "shell", "input swipe 540 1700 540 900 250")
        time.sleep(0.4)
    print(f"NOT FOUND on {serial}: {words}\nscreen: " + " | ".join(n[0] for n in screen))
    sys.exit(1)


def tap(serial, words):
    _, x, y = find(serial, words)
    adb(serial, "shell", f"input tap {x} {y}")
    time.sleep(0.6)


def hold(serial, words, ms):
    _, x, y = find(serial, words)
    adb(serial, "shell", f"input swipe {x} {y} {x} {y} {ms}")
    time.sleep(0.4)


def wait(serial, words, seconds):
    start = time.time()
    while time.time() - start < seconds:
        if any(words in n[0] for n in nodes(serial)):
            return time.time() - start
        time.sleep(0.5)
    return None


def shot(serial, path, width=430):
    raw = adb(serial, "exec-out", "screencap", "-p", binary=True)
    try:
        import io
        from PIL import Image
        im = Image.open(io.BytesIO(raw)).convert("RGB")
        im.resize((width, im.height * width // im.width)).save(path)
    except ImportError:
        open(path, "wb").write(raw)


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    s, cmd, *a = sys.argv[1:]
    if cmd == "tap":
        for w in a:
            tap(s, w)
    elif cmd == "hold":
        hold(s, a[0], int(a[1]))
    elif cmd == "text":
        print(" | ".join(n[0].replace("\n", " ") for n in nodes(s)))
    elif cmd == "shot":
        shot(s, a[0])
    elif cmd == "wait":
        t = wait(s, a[0], float(a[1]))
        print("never" if t is None else f"{t:.1f}s")
        sys.exit(t is None)
