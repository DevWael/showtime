#!/usr/bin/env python3
"""Turns the icons drawn in design/html into vector drawables.

    pip install fonttools && python3 tools/extract_icons.py

An icon is found by a short hash of its first path. An icon without a name is
listed at the end, so give it one below. The two skip icons hold a number, which
is drawn with Archivo's own outlines.
"""
import glob
import hashlib
import os
import re

from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "app/src/main/res/drawable")
ICONS = {
    "c690fbceb8": "add_to_up_next",
    "f0c5b2b748": "back",
    "0a9238a3fa": "brightness",
    "29dc6fc8ed": "car",
    "7255e9eaa6": "chapters",
    "b4b51913f7": "chevron",
    "e6930cb6a4": "chevron_left",
    "47a70a3b5b": "close",
    "3a938859ca": "delete",
    "294c526349": "eject",
    "bab76cef8b": "folder",
    "0d8e71f1f7": "history",
    "1cf6faa109": "home",
    "aee49c0945": "info",
    "647983d92c": "library",
    "f5abc8a6bb": "look_again",
    "18ba25be31": "mic",
    "dd63b40b0a": "mic_off",
    "7dc1fc6dc9": "minus",
    "ed3bee0e7d": "move_down",
    "99426abe99": "move_up",
    "a7bbfcba5d": "next_film",
    "f0d2954ed0": "page_down",
    "a35a6301e5": "page_up",
    "96b051c21d": "pause",
    "f7fe006322": "picture",
    "74b575fc5d": "play",
    "6129a42d4a": "plus",
    "4a695af85d": "repeat",
    "63a8a91cb6": "sd_card",
    "c8d5a12864": "search",
    "f3280f0336": "settings",
    "3c7ac1d38c": "sort",
    "b0f67571d3": "sound",
    "1f3036e691": "sound_off",
    "f832539c69": "start_over",
    "8cb78a52e4": "storage",
    "f72289ebfa": "subtitles",
    "1cd89e08b4": "tablet",
    "d50401d1f0": "take_off",
    "0338b637d7": "tick",
    "8d0cf02b46": "tick_circle",
    "d622a1b406": "undo",
    "07a3f13ae7": "up_next",
    "616196a107": "usb",
    "a81ea83558": "usb_off",
}
SKIPS = {"back_10": ("10", False), "forward_30": ("30", True)}
HEAD = """<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="48dp"
    android:height="48dp"
    android:viewportWidth="%s"
    android:viewportHeight="%s">
"""


def path(d, fill=True, stroke=0.0, cap=None):
    lines = ["        <path"]
    if fill:
        lines.append('            android:fillColor="#FFFFFFFF"')
    if stroke:
        lines.append('            android:strokeColor="#FFFFFFFF"')
        lines.append(f'            android:strokeWidth="{stroke:g}"')
        lines.append('            android:strokeLineJoin="round"')
    if cap:
        lines.append(f'            android:strokeLineCap="{cap}"')
    lines.append(f'            android:pathData="{d}" />')
    return "\n".join(lines) + "\n"


def write(name, text):
    with open(os.path.join(OUT, f"ic_{name}.xml"), "w") as f:
        f.write(text)


def number(text):
    font = TTFont(os.path.join(ROOT, "app/src/main/res/font/archivo.ttf"))
    font = instantiateVariableFont(font, {"wdth": 84, "wght": 800})
    glyphs, cmap = font.getGlyphSet(), font.getBestCmap()
    scale = 32 / font["head"].unitsPerEm
    names = [cmap[ord(c)] for c in text]
    x = 38 - sum(glyphs[n].width for n in names) * scale / 2
    out = ""
    for n in names:
        pen = SVGPathPen(glyphs, ntos=lambda v: f"{v:.2f}".rstrip("0").rstrip("."))
        glyphs[n].draw(TransformPen(pen, (scale, 0, 0, -scale, x, 50.5)))
        out += pen.getCommands()
        x += glyphs[n].width * scale
    return out


def main():
    os.makedirs(OUT, exist_ok=True)
    found, unnamed = {}, {}
    for file in sorted(glob.glob(os.path.join(ROOT, "design/html/*.html"))):
        html = open(file).read()
        for svg in re.findall(r'<svg[^>]*viewBox="0 -960 960 960"[^>]*>(.*?)</svg>', html, re.S):
            tags = re.findall(r"<path ([^>]*)>", svg)
            first = re.search(r'\bd="([^"]*)"', tags[0]).group(1)
            key = hashlib.sha1(first.encode()).hexdigest()[:10]
            if key in ICONS:
                found[ICONS[key]] = tags
            else:
                unnamed[key] = os.path.basename(file)
    for name, tags in found.items():
        body = HEAD % (960, 960) + '    <group android:translateY="960">\n'
        for tag in tags:
            d = re.search(r'\bd="([^"]*)"', tag).group(1)
            width = re.search(r'stroke-width="([^"]*)"', tag)
            body += path(d, 'fill="none"' not in tag, float(width.group(1)) if width else 0)
        write(name, body + "    </group>\n</vector>\n")
    for name, (text, flip) in SKIPS.items():
        mirror = ' android:pivotX="38" android:scaleX="-1"' if flip else ""
        write(
            name,
            HEAD % (76, 76)
            + f'    <group android:translateY="3"{mirror}>\n'
            + path("M38 9A30 30 0 1 1 10.6 26.8", fill=False, stroke=5.5, cap="round")
            + path("M37 0.5v17l-13 -8.5z", stroke=3)
            + '    </group>\n    <group android:translateY="3">\n'
            + path(number(text))
            + "    </group>\n</vector>\n",
        )
    print(f"{len(found) + len(SKIPS)} icons written")
    for key, file in unnamed.items():
        print(f"no name yet: {key} in {file}")


if __name__ == "__main__":
    main()
