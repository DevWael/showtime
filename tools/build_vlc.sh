#!/usr/bin/env bash
# Builds libVLC from VideoLAN's own source under LGPL 2.1 or later, and packs it as libvlc.aar.
#
#   tools/build_vlc.sh WORK_DIR [arm64-v8a] [armeabi-v7a] [x86_64]     all three when none is named
#
# The ready-made library on Maven Central also holds GPL code (libdvdread, libdvdnav, libdvdcss, x264). Never use that one.
# WORK_DIR gets the source and the results and needs about 6 GB for each ABI. Keep it outside the repository. Running it again carries
# on where it stopped. The result is WORK_DIR/out: libvlc.aar, and proof/ with what is inside it and under which licence.
#
# Needs Linux, the Android SDK, JDK 17 or later, and:
#   apt-get install autoconf automake autopoint bison cmake flex gettext gperf help2man libtool libtool-bin meson nasm \
#     ninja-build pkg-config protobuf-compiler ragel texinfo yasm
set -euo pipefail

# Fixed versions. A git commit is its own checksum: it fixes get-vlc.sh and with it the VLC commit, and VLC's tree holds a
# SHA-512 for every library it downloads.
VERSION=3.7.8
LIBVLCJNI=0c32e70aff29b01a67f5c734f9f7fd72070bbe7b
VLC=84177b2273abc5c4300234e6e18b55a4d2dd5a03
NDK64=29.0.14206865                          # VLC builds the 64-bit libraries with this one
NDK32=21.4.7075529                           # and 32-bit arm only with this one

stop() { echo "build_vlc.sh: $*" >&2; exit 1; }
here=$(cd "$(dirname "$0")" && pwd)
[ $# -ge 1 ] || stop "say where to work: tools/build_vlc.sh WORK_DIR [ABI...]"
mkdir -p "$1"; work=$(cd "$1" && pwd); shift
case "$work/" in "$(dirname "$here")"/*) stop "WORK_DIR must be outside the repository." ;; esac
[ $# -gt 0 ] || set -- arm64-v8a armeabi-v7a x86_64
ANDROID_HOME=${ANDROID_HOME:-/opt/android-sdk}
[ -d "$ANDROID_HOME/platforms" ] || stop "no Android SDK. Set ANDROID_HOME."
ndk() {
  [ -f "$ANDROID_HOME/ndk/$1/source.properties" ] ||
    yes | "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" "ndk;$1" >/dev/null || stop "cannot get NDK $1."
  echo "$ANDROID_HOME/ndk/$1"
}

src=$work/src
if [ ! -d "$src/.git" ]; then git clone https://code.videolan.org/videolan/libvlcjni.git "$src"; fi
git -C "$src" checkout -q "$LIBVLCJNI"
grep -q "VLC_TESTED_HASH=$VLC" "$src/buildsystem/get-vlc.sh" || stop "this libvlcjni wants another VLC."
(cd "$src" && GIT_COMMITTER_NAME=build GIT_COMMITTER_EMAIL=build@localhost sh buildsystem/get-vlc.sh)

# Our changes. LGPL asks us to say that there are some: they are in tools/vlc and nowhere else.
for change in "$here"/vlc/*.patch; do
  git -C "$src/vlc" apply --reverse --check "$change" 2>/dev/null || git -C "$src/vlc" apply "$change"
done
out=$(grep -v '^#' "$here/vlc/left-out-modules.txt" | tr '\n' ' ')
ours=$src/buildsystem/compile-libvlc-showtime.sh
sed -e "s/^VLC_MODULE_BLACKLIST=\"/&\n    $out/" \
    -e 's|^    VLC_LDFLAGS="$VLC_LDFLAGS" \\|    VLC_LDFLAGS="$VLC_LDFLAGS -Wl,-Map=$VLC_BUILD_DIR/libvlc.map" \\|' \
    "$src/buildsystem/compile-libvlc.sh" > "$ours"
grep -q 'libvlc.map' "$ours" && grep -q 'access_realrtsp' "$ours" || stop "compile-libvlc.sh is not as expected."

for abi in "$@"; do
  case $abi in
    arm64-v8a) tuple=aarch64-linux-android ndk=$(ndk $NDK64) ;;
    x86_64) tuple=x86_64-linux-android ndk=$(ndk $NDK64) ;;
    armeabi-v7a) tuple=arm-linux-androideabi ndk=$(ndk $NDK32) ;;
    *) stop "unknown ABI $abi." ;;
  esac
  echo "== $abi"
  # "a" is VideoLAN's own switch for LGPL 2.1.
  (cd "$src" && ANDROID_NDK=$ndk ANDROID_SDK=$ANDROID_HOME sh "$ours" -a "$abi" --release --license a) \
    > "$work/$abi.log" 2>&1 || stop "$abi failed. See $work/$abi.log."
  [ -f "$src/libvlc/jni/libs/$abi/libvlc.so" ] || stop "$abi made no libvlc.so. See $work/$abi.log."
  python3 -I "$here/vlc/proof.py" "$src" "$tuple" "$abi" "$work/out/proof"
done

"$here/vlc/pack_aar.sh" "$src" "$work/out" "$VERSION" "$ANDROID_HOME" "$@"
