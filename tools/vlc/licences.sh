#!/usr/bin/env bash
# Writes the licence text that goes into the app: what VLC is, where its source is, and the words of every library inside.
#   tools/vlc/licences.sh WORK_DIR > app/src/vlc/assets/licenses/VLC.txt
set -euo pipefail
src=$1/src; libs=$src/vlc/contrib/contrib-android-aarch64-linux-android
cat <<X
Showtime plays some films with libVLC, made by VideoLAN and the VLC authors (https://www.videolan.org/vlc/libvlc.html).
libVLC is free software under the GNU Lesser General Public License, version 2.1 or later. The full text is below.

Version: libVLC for Android 3.7.8, with VLC 3.0.x.
Source:  https://code.videolan.org/videolan/libvlcjni  commit $(git -C "$src" rev-parse HEAD)
         https://code.videolan.org/videolan/vlc        commit $(sed -n 's/^VLC_TESTED_HASH=//p' "$src/buildsystem/get-vlc.sh")
         The libraries inside it are downloaded by VLC's own build from https://downloads.videolan.org/pub/contrib
         and checked against the SHA-512 sums in VLC's contrib/src.
Our changes and the steps to build it: tools/build_vlc.sh and tools/vlc in https://github.com/DevWael/showtime

You may change libVLC and use your own version in this app, and take the app apart to do so and to find faults in that.
libvlc.so, libvlcjni.so and libc++_shared.so are files of their own in the app. The Java classes org.videolan.* are libVLC
too: put your own libvlc.aar in app/libs and build the app again (docs/DEVELOPING.md).

The libraries inside libvlc.so are under the LGPL 2.1 (or an older or newer LGPL that allows it), or under the licences
written out after it. This software is based in part on the work of the Independent JPEG Group. Portions of this software
are copyright The FreeType Project (https://freetype.org). All rights reserved.

X
echo "==== GNU Lesser General Public License 2.1 ===="; cat "$src/libvlc/COPYING.LIB"
show() { [ -s "$libs/$2" ] || { echo "licences.sh: no $2" >&2; exit 1; }; printf '\n==== %s ====\n' "$1"; tr -d '\r\f' < "$libs/$2"; }
show aom aom/LICENSE
show dav1d dav1d/COPYING
show FLAC flac/COPYING.Xiph
show fontconfig fontconfig/COPYING
show FreeType freetype/docs/FTL.TXT
show gsm gsm/COPYRIGHT
show HarfBuzz harfbuzz/COPYING
show libarchive libarchive/COPYING
show libass libass/COPYING
show libjpeg "$(cd "$libs" && ls jpeg/README* | head -1)"
show libmysofa mysofa/LICENSE
show libogg libogg/COPYING
show OpenJPEG openjpeg/LICENSE
show Opus opus/COPYING
show libpng png/LICENSE
show Speex speex/COPYING
show Theora libtheora/COPYING
show utfcpp utfcpp/LICENSE
show Vorbis libvorbis/COPYING
show libvpx libvpx/LICENSE
show libxml2 libxml2/Copyright
show zlib zlib/LICENSE
printf '\n==== LLVM libc++ and compiler-rt, from the Android NDK ====\nApache License 2.0 with LLVM Exceptions, https://llvm.org/LICENSE.txt\n'
