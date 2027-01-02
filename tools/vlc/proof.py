#!/usr/bin/env python3
"""Proves what is inside libvlc.so, from the linker's own map and the sources of every object in it.

proof.py SRC TUPLE ABI OUT_DIR

Fails when a source or header of VLC itself is under the GPL, when a library from elsewhere is not in the list below, or
when a name from a known GPL library turns up. Writes OUT_DIR/ABI.txt.
"""
import os, re, subprocess, sys

# Every outside library that may be linked in, and its licence. One that is not here stops the build: look it up first.
LIBRARIES = {
    "FLAC": "BSD", "aom": "BSD", "archive": "BSD", "ass": "ISC", "avcodec": "LGPL 2.1+", "avformat": "LGPL 2.1+",
    "avutil": "LGPL 2.1+", "dav1d": "BSD", "dvbpsi": "LGPL 2.1+", "ebml": "LGPL 2.1+", "fontconfig": "MIT",
    "freetype": "FreeType licence", "fribidi": "LGPL 2.1+", "gcrypt": "LGPL 2.1+", "gpg-error": "LGPL 2.1+",
    "gsm": "TU Berlin, free", "harfbuzz": "MIT", "harfbuzz-gpu": "MIT", "harfbuzz-subset": "MIT", "iconv": "LGPL 2.1+",
    "jpeg": "IJG and BSD", "matroska": "LGPL 2.1+", "mp3lame": "LGPL 2+", "mpg123": "LGPL 2.1", "mysofa": "BSD",
    "ogg": "BSD", "openjp2": "BSD", "opus": "BSD", "placebo": "LGPL 2.1+", "png16": "libpng", "soxr": "LGPL 2.1+",
    "spatialaudio": "LGPL 2.1+", "speex": "BSD", "speexdsp": "BSD", "swscale": "LGPL 2.1+", "swresample": "LGPL 2.1+",
    "tag": "LGPL 2.1 or MPL", "theora": "BSD", "twolame": "LGPL 2.1+", "vorbis": "BSD", "vorbisenc": "BSD",
    "vpx": "BSD", "xml2": "MIT", "z": "zlib", "cpufeatures": "BSD, from the NDK", "android_support": "BSD, from the NDK",
}
GPL_NAMES = re.compile(
    rb"x264_encoder|x264 - core %d%s|miscompiled!|x265_|DVDOpen|ifoOpen|dvdnav_|dvdcss_|pp_postprocess|libdvdread|libdvdnav"
    rb"|a52_init|dca_syncinfo|mpeg2_init|mad_stream|NeAACDec|src_simple|RenderYadif|yadif2x_|vlc_entry__(?:lua|access_realrtsp)")

src, tuple_, abi, out = sys.argv[1:]
vlc = f"{src}/vlc"
build = f"{vlc}/build-android-{tuple_}"
so = f"{src}/libvlc/jni/libs/{abi}/libvlc.so"
bad = []

# What the linker took: "…/libfoo.a(bar.o):(.text.baz)".
taken = {}
with open(f"{build}/libvlc.map", errors="replace") as f:
    for line in f:
        m = re.search(r"(\S+)/lib([^/]+?)\.a\(([^)]+)\)", line)
        if m:
            taken.setdefault((m[2], m[1]), set()).add(m[3])
if not taken:
    sys.exit("proof.py: the map is empty")

def licence(path):
    with open(path, errors="replace") as f:
        head = f.read(6000)
    head = re.sub(r"[\s*#/]+", " ", head)
    if re.search(r"GNU Affero", head, re.I):
        return "GPL"
    # A head that names both could be two licences for two parts, so it has to be looked at by hand.
    if re.search(r"GNU (Lesser|Library) General Public", head, re.I):
        return "both" if re.search(r"terms of the GNU General Public", head, re.I) else "LGPL"
    # What bison writes may be used under any terms: "As a special exception, you may create a larger work …".
    if re.search(r"special exception, you may create a larger work that contains part or all of the Bison", head):
        return "free"
    if re.search(r"GNU General Public|\bGPL-[23]|\bGPLv[23]", head, re.I):
        return "GPL"
    return "other"

def listed(text):
    """The sources and headers named in a dependency file of make."""
    for line in text.replace("\\\n", " ").splitlines():
        if ": " in line:
            yield from line.split(": ", 1)[1].split()


def dep_files(part, objects):
    """Which dependency files belong to these objects of this part of VLC. Automake lists the objects of every part."""
    made, answer = MADE.get(part, {}), {}
    for o in objects:
        stem = re.sub(r"^lt\d+-|\.l?o$", "", re.sub(r"^lt\d+-", "", o))
        # An object that is not its own comes from one of VLC's inner helper libraries: then look at every one so named.
        answer[o] = made.get(stem) or ALL.get(stem) or []
    return answer


def read_makefiles():
    made, every = {}, {}
    for folder, _, files in os.walk(build):
        if folder.endswith("/.deps"):
            for n in files:
                if n.endswith((".Plo", ".Po")):
                    every.setdefault(n.rsplit(".", 1)[0], []).append(os.path.join(folder, n))
        if "Makefile" in files:
            text = open(f"{folder}/Makefile", errors="replace").read().replace("\\\n", " ")
            variables = dict(re.findall(r"^(am\w*_OBJECTS\w*|am__objects_\d+) = *(.*)$", text, re.M))
            for name, value in variables.items():
                m = re.match(r"am_lib(\w+?)_la_OBJECTS$", name)
                if not m:
                    continue
                for _ in range(4):
                    value = re.sub(r"\$\((\w+)\)", lambda v: variables.get(v[1], ""), value)
                for o in value.split():
                    path, stem = os.path.split(o.rsplit(".", 1)[0])
                    dep = os.path.join(folder, path, ".deps", stem + ".Plo")
                    if os.path.exists(dep):
                        made.setdefault(m[1], {}).setdefault(stem, []).append(dep)
    return made, every


def vlc_files(dep):
    base = os.path.dirname(os.path.dirname(dep))
    found = set()
    for name in listed(open(dep, errors="replace").read()):
        start = base
        while len(start) >= len(build):
            p = os.path.normpath(os.path.join(start, name))
            if os.path.isfile(p):
                if p.startswith(vlc + "/") and "/contrib/" not in p:
                    found.add(p)
                break
            start = os.path.dirname(start)
    return found


def ffmpeg_sources(objects):
    """FFmpeg has some GPL files outside its GPL switch, so its files are looked at one by one as well."""
    top = f"{vlc}/contrib/contrib-android-{tuple_}/ffmpeg"
    for folder, _, files in os.walk(top):
        if "/tests" in folder or not os.path.relpath(folder, top).startswith("lib"):
            continue
        for n in files:
            stem, _, end = n.rpartition(".")
            made = os.path.join(top, "vlc_build", os.path.relpath(folder, top), stem + ".o")
            if end in ("c", "S", "asm") and stem + ".o" in objects and os.path.exists(made):
                yield os.path.join(folder, n)


MADE, ALL = read_makefiles()
own, outside, system, checked, unknown = [], [], set(), set(), set()
for (lib, folder), objects in sorted(taken.items()):
    if folder.startswith(build) or "/build-android-" in folder:
        own.append(lib)
        for o, found in dep_files(lib, sorted(objects)).items():
            if not found:
                unknown.add(f"lib{lib}: {o}")
            for p in {p for d in found for p in vlc_files(d)}:
                checked.add(p)
                if licence(p) in ("GPL", "both"):
                    bad.append(f"GPL source in lib{lib}: {os.path.relpath(p, vlc)}")
    elif "/contrib/" in folder:
        outside.append(lib)
        if lib not in LIBRARIES:
            bad.append(f"lib{lib} is not in the list of libraries")
        if lib in ("avcodec", "avformat", "avutil", "swscale", "swresample"):
            files = list(ffmpeg_sources(objects))
            if not files:
                unknown.add(f"lib{lib}, all of it")
            for p in files:
                checked.add(p)
                if licence(p) in ("GPL", "both"):
                    bad.append(f"GPL source in lib{lib}: {os.path.relpath(p, vlc)}")
    else:
        system.add(lib)
if unknown:
    bad += [f"no source known for {u}" for u in sorted(unknown)]
with open(so, "rb") as f:
    for name in sorted({m.decode() for m in GPL_NAMES.findall(f.read())}):
        bad.append(f"a name from a GPL library is inside: {name}")

conf = subprocess.run(["head", "-20", f"{build}/config.log"], capture_output=True, text=True).stdout
conf = next((l.strip() for l in conf.splitlines() if l.strip().startswith("$ ")), "?").replace(src, "SRC")
mak = open(f"{vlc}/contrib/contrib-android-{tuple_}/Makefile").read()
gpl = re.findall(r"^(?:GPL|GNUV3|AD_CLAUSES|PKGS_\w+|BUILD_\w+)\s*[:?]?=.*$", mak, re.M)
if re.search(r"^(GPL|GNUV3)\s*:?=", mak, re.M) or "AD_CLAUSES" not in mak:
    bad.append("the libraries were not built with the LGPL 2.1 switch")
ff = open(f"{vlc}/contrib/contrib-android-{tuple_}/ffmpeg/vlc_build/ffbuild/config.mak").read() if os.path.exists(
    f"{vlc}/contrib/contrib-android-{tuple_}/ffmpeg/vlc_build/ffbuild/config.mak") else ""
ffmpeg = re.search(r"^FFMPEG_CONFIGURATION=.*$", ff, re.M)
if re.search(r"^CONFIG_(GPL|VERSION3|NONFREE)=yes", ff, re.M):
    bad.append("FFmpeg was built with GPL, version 3 or nonfree parts")

os.makedirs(out, exist_ok=True)
with open(f"{out}/{abi}.txt", "w") as f:
    print(f"libvlc.so for {abi}, {os.path.getsize(so)} bytes\n", file=f)
    print(f"VLC configure: {conf}\n", file=f)
    print("Libraries configure: " + "; ".join(gpl) + "\n", file=f)
    print(f"FFmpeg: {ffmpeg[0].replace(src, 'SRC') if ffmpeg else '?'}\n", file=f)
    print(f"Parts of VLC, {len(checked)} source and header files checked, none under the GPL:" if not bad else "Parts of VLC:", file=f)
    print("  " + " ".join(own), file=f)
    print("\nOutside libraries:", file=f)
    for lib in outside:
        print(f"  {lib}: {LIBRARIES.get(lib, '???')}", file=f)
    print(f"\nFrom the NDK: {' '.join(sorted(system))}", file=f)
    if bad:
        print("\nWRONG:\n  " + "\n  ".join(bad), file=f)
print(f"proof {abi}: {'FAILED' if bad else 'passed'}: {len(own)} parts, {len(checked)} files, {len(outside)} outside libraries")
for b in bad[:60]:
    print("  " + b)
sys.exit(bool(bad))
