#!/usr/bin/env bash
# Puts our own build of VLC in app/libs/libvlc.aar, where Gradle looks for it. Does nothing when the right one is there.
set -euo pipefail
cd "$(dirname "$0")/.."
URL=https://github.com/DevWael/showtime/releases/download/vlc-3.7.8-lgpl/libvlc.aar
SHA256=087c2f8571923086c8ead7c33c91e05b1980ec06559e9ec51859186c99be0b95
file=app/libs/libvlc.aar

right() { [ "$(sha256sum "$1" | cut -d' ' -f1)" = "$SHA256" ]; }
if [ -f $file ]; then
  right $file && exit 0
  echo "get_vlc.sh: $file is another build of VLC than the one this code was checked with. Left as it is." >&2
  exit 0
fi
mkdir -p app/libs
trap 'rm -f $file.part' EXIT
if ! curl -fsSL --retry 3 --max-time 600 -o $file.part "$URL"; then
  cat >&2 <<X
get_vlc.sh: VLC cannot be fetched from $URL
  Either put our libvlc.aar in app/libs yourself, or build it with tools/build_vlc.sh WORK_DIR (10 to 15 minutes for each kind of processor).
  Without it the app builds all the same, and then plays only what Media3 can play.
X
  exit 1
fi
right $file.part || { echo "get_vlc.sh: what came from $URL is not our VLC (wrong checksum). Not used." >&2; exit 1; }
mv $file.part $file
echo "VLC is in $file."
