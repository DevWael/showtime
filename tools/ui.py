#!/usr/bin/env python3
"""Works the emulator by the words on the screen.

  tools/ui.py words                 what is on the screen, with where it is
  tools/ui.py tap "Allow videos"    taps the first thing with these words (whole, else a part). --long holds it
  tools/ui.py tap 640,360           taps a place
  tools/ui.py wait "Library" [S]    until these words are there, at most S seconds (60)
  tools/ui.py shot FILE.png         a screenshot, in a tenth of a second
  tools/ui.py open                  starts Showtime and waits until it is drawn
  tools/ui.py crashes               crash lines of Showtime in the log; ends with 1 if there are any
"""
import os, re, subprocess, sys, time
import xml.etree.ElementTree as ET

ADB = [os.environ.get("ANDROID_HOME", "/opt/android-sdk") + "/platform-tools/adb", "-s", "emulator-5554"]


def adb(*args, limit=60):
    try:
        return subprocess.run(ADB + list(args), capture_output=True, text=True, timeout=limit, stdin=subprocess.DEVNULL).stdout
    except subprocess.TimeoutExpired:
        return ""


def words():
    """(text, x, y, usable) of everything on the screen that has words."""
    for _ in range(3):
        said = adb("shell", "rm -f /sdcard/.ui.xml; uiautomator dump /sdcard/.ui.xml >/dev/null; cat /sdcard/.ui.xml; rm /sdcard/.ui.xml")
        if "<hierarchy" in said:
            break
    else:
        return []
    found = []
    for node in ET.fromstring(said[said.index("<?xml"):]).iter("node"):
        text = node.get("text") or node.get("content-desc")
        if text:
            l, t, r, b = map(int, re.findall(r"-?\d+", node.get("bounds")))
            marks = "".join(c for c, a in (("*", "selected"), ("*", "checked")) if node.get(a) == "true")
            found.append((text.replace("\n", " "), (l + r) // 2, (t + b) // 2, marks + ("" if node.get("enabled") == "true" else " (off)")))
    return found


def find(text, seen):
    low = text.lower()
    return next((w for w in seen if w[0].lower() == low), None) or next((w for w in seen if low in w[0].lower()), None)


def main(args):
    what = args.pop(0) if args else "help"
    if what == "words":
        for text, x, y, marks in words():
            print(f"{x},{y}\t{text}{marks}")
    elif what == "tap":
        spot = re.fullmatch(r"(\d+),(\d+)", args[0])
        at = spot.groups() if spot else None
        if not at:
            hit = find(args[0], words())
            if not hit:
                sys.exit(f"not on the screen: {args[0]}")
            at = (str(hit[1]), str(hit[2]))
        adb("shell", "input", *(["swipe", *at, *at, "900"] if "--long" in args else ["tap", *at]))
    elif what == "wait":
        end = time.time() + float(args[1] if len(args) > 1 else 60)
        while not find(args[0], words()):
            if time.time() > end:
                sys.exit(f"did not come: {args[0]}")
    elif what == "shot":
        file = os.path.abspath(args[0])
        said = adb("emu", "screenrecord", "screenshot", file)
        if not os.path.exists(file):
            sys.exit("no screenshot: " + said)
    elif what == "open":
        adb("logcat", "-c")
        adb("shell", "am start -n app.showtime/.MainActivity")
        end = time.time() + 90
        while "Displayed app.showtime" not in adb("logcat", "-d", "-s", "ActivityTaskManager"):
            if time.time() > end:
                sys.exit("Showtime did not open")
            time.sleep(1)
    elif what == "crashes":
        log = adb("logcat", "-d", "-b", "crash,main,system")
        bad = [l for l in log.splitlines() if re.search(r"Fatal signal.*showtime|>>> app\.showtime|Process: app\.showtime|app\.showtime.*has died|ANR in app\.showtime", l)]
        print("\n".join(bad) or "none")
        sys.exit(1 if bad else 0)
    else:
        print(__doc__.strip())


main(sys.argv[1:])
