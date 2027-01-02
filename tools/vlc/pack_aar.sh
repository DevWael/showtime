#!/usr/bin/env bash
# Packs the Java side of libVLC and the built libraries into libvlc.aar. build_vlc.sh calls it.
#   pack_aar.sh SRC OUT VERSION ANDROID_HOME ABI...
# VLC's lua scripts and sound room files are left out: nothing in this build reads them.
set -euo pipefail
src=$1 out=$2 version=$3 sdk=$4; shift 4
lib=$src/libvlc
# Only to compile against; the app brings its own.
NEEDED="\
1e343917ebf27ba96fe4dc52b1cad7fd32b738fbc6355bb6cd5b3b305d7212d0  androidx/annotation/annotation-jvm/1.9.1/annotation-jvm-1.9.1.jar
70b35924e4babcdffa37d0e575ee039c56a2d97123342624c48b603233704341  androidx/collection/collection-jvm/1.5.0/collection-jvm-1.5.0.jar
2c27de199535675005553066597a4b20fa1eea7c228ab4ef6b32b5fe39ca1f59  androidx/core/core/1.13.1/core-1.13.1.aar
d786e5e6f79b8fab026f09a2d4ae3de1d72875f7645a6b7be48f1d9ab384734b  androidx/lifecycle/lifecycle-livedata-core/2.8.7/lifecycle-livedata-core-2.8.7.aar"

mkdir -p "$out"
tmp=$(mktemp -d "$out/pack.XXXX"); trap 'rm -rf "$tmp"' EXIT
tools=$(ls -d "$sdk"/build-tools/* | sort -V | tail -1)
android=$(ls -d "$sdk"/platforms/android-*/android.jar | sort -V | tail -1)
strip=$(ls "$sdk"/ndk/29.*/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip | tail -1)
cp=$android
while read -r sum path; do
  file=$tmp/$(basename "$path")
  curl -fsSL --retry 5 -o "$file" "https://dl.google.com/android/maven2/$path"
  echo "$sum  $file" | sha256sum --quiet -c
  case $file in *.aar) unzip -q -p "$file" classes.jar > "$file.jar"; file=$file.jar ;; esac
  cp=$cp:$file
done <<<"$NEEDED"

mkdir -p "$tmp/aar" "$tmp/gen/org/videolan" "$tmp/classes"
cp -r "$lib/res" "$tmp/aar/res"
cat > "$tmp/aar/AndroidManifest.xml" <<'X'
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="org.videolan">
    <uses-sdk android:minSdkVersion="21" />
</manifest>
X
"$tools/aapt2" compile --dir "$lib/res" -o "$tmp/res.zip"
"$tools/aapt2" link --non-final-ids --auto-add-overlay -I "$android" --manifest "$tmp/aar/AndroidManifest.xml" \
  --java "$tmp/gen" --output-text-symbols "$tmp/aar/R.txt" -o "$tmp/res.apk" "$tmp/res.zip"
echo 'package org.videolan; public final class BuildConfig { public static final boolean DEBUG = false; }' \
  > "$tmp/gen/org/videolan/BuildConfig.java"
find "$lib/src" "$tmp/gen" -name '*.java' > "$tmp/files"
javac -nowarn -Xlint:none --release 11 -encoding UTF-8 -cp "$cp" -d "$tmp/classes" @"$tmp/files" 2>"$tmp/javac" ||
  { cat "$tmp/javac" >&2; exit 1; }
rm -f "$tmp"/classes/org/videolan/R.class "$tmp"/classes/org/videolan/R\$*.class
jar --create --no-manifest --date=1980-01-01T00:00:02Z --file "$tmp/aar/classes.jar" -C "$tmp/classes" .
# The C code looks these up by name.
printf -- '-keep class org.videolan.libvlc.** { *; }\n' > "$tmp/aar/proguard.txt"
for abi in "$@"; do
  mkdir -p "$tmp/aar/jni/$abi"
  for so in libvlc.so libvlcjni.so libc++_shared.so; do
    "$strip" --strip-unneeded -o "$tmp/aar/jni/$abi/$so" "$lib/jni/libs/$abi/$so"
  done
done
cp "$lib/COPYING.LIB" "$tmp/aar/LICENSE.txt"
rm -f "$out/libvlc.aar"
(cd "$tmp/aar" && find . -type f | LC_ALL=C sort | TZ=UTC xargs touch -d '1980-01-01 00:00:02 UTC' &&
  find . -type f | LC_ALL=C sort | TZ=UTC zip -q -X -9 "$out/libvlc.aar" -@)
echo "libvlc.aar $version: $(stat -c %s "$out/libvlc.aar") bytes, sha256 $(sha256sum "$out/libvlc.aar" | cut -d' ' -f1)"
