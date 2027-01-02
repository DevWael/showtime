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


def adb(*args, limit=60, must=False):
    """What adb says. With must, the end when it fails: then there is nothing to go by."""
    try:
        did = subprocess.run(ADB + list(args), capture_output=True, text=True, errors="replace", timeout=limit, stdin=subprocess.DEVNULL)
    except subprocess.TimeoutExpired:
        if must:
            sys.exit("the emulator does not answer")
        return ""
    if must and did.returncode:
        sys.exit("adb failed: " + (did.stderr or did.stdout).strip())
    return did.stdout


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
    long = what == "tap" and "--long" in args
    if long:
        args.remove("--long")
    least, most = {"words": (0, 0), "tap": (1, 1), "wait": (1, 2), "shot": (1, 1), "open": (0, 0), "crashes": (0, 0), "help": (0, 0)}.get(what, (1, 0))
    if not least <= len(args) <= most:
        print(__doc__.strip(), file=sys.stderr)
        sys.exit(2)
    if what == "words":
        seen = words()
        if not seen:
            sys.exit("no words could be read from the screen")
        for text, x, y, marks in seen:
            print(f"{x},{y}\t{text}{marks}")
    elif what == "tap":
        spot = re.fullmatch(r"(\d+),(\d+)", args[0])
        at = spot.groups() if spot else None
        if not at:
            hit = find(args[0], words())
            if not hit:
                sys.exit(f"not on the screen: {args[0]}")
            at = (str(hit[1]), str(hit[2]))
        adb("shell", "input", *(["swipe", *at, *at, "900"] if long else ["tap", *at]))
    elif what == "wait":
        end = time.time() + float(args[1] if len(args) > 1 else 60)
        while not find(args[0], words()):
            if time.time() > end:
                sys.exit(f"did not come: {args[0]}")
    elif what == "shot":
        file = os.path.abspath(args[0])
        if os.path.exists(file):
            os.remove(file)
        said = adb("emu", "screenrecord", "screenshot", file)
        if not os.path.exists(file):
            sys.exit("no screenshot: " + said)
    elif what == "open":
        drawn = lambda: adb("logcat", "-d", "-s", "ActivityTaskManager").count("Displayed app.showtime")
        before = drawn()
        said = adb("shell", "am start -n app.showtime/.MainActivity 2>&1", must=True)
        if "Error" in said:
            sys.exit(said.strip())
        # Android says "Displayed" only of a new screen, not when Showtime was still there and comes to the front.
        there = "brought to the front" in said or "delivered to" in said
        end = time.time() + 90
        while not (drawn() > before or there and "app.showtime" in adb("shell", "dumpsys window | grep mCurrentFocus")):
            if time.time() > end:
                sys.exit("Showtime did not open")
            time.sleep(1)
    elif what == "crashes":
        log = adb("logcat", "-d", "-b", "crash,main,system", must=True)
        bad = [l for l in log.splitlines() if re.search(r"Fatal signal.*showtime|>>> app\.showtime|Process: app\.showtime|app\.showtime.*has died|ANR in app\.showtime", l)]
        print("\n".join(bad) or "none")
        sys.exit(1 if bad else 0)
    else:
        print(__doc__.strip())


main(sys.argv[1:])
