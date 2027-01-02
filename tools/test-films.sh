#!/usr/bin/env bash
# Makes the films for testing, with ffmpeg only. Nothing is downloaded, and nothing of it belongs in git.
#
#   tools/test-films.sh [OUT_DIR]     default: /tmp/showtime-films. About 35 MB, a few minutes
#
#   OUT_DIR/tablet, usb, sd           what goes on each drive. tools/test-drives.sh puts it there.
#                                     They are made anew each time, but never over folders this script did not make
#
# Every picture shows the name of the film and a running clock, so a screenshot proves where it is.
# Each subtitle has words that are in no other film. They are all in OUT_DIR/LINES.txt, with their times.
set -uo pipefail

out=${1:-/tmp/showtime-films}
case "$out" in -*) echo "usage: tools/test-films.sh [OUT_DIR]" >&2; exit 2 ;; esac
mkdir -p "$out" && out=$(cd "$out" && pwd) || exit 2
if top=$(git -C "$out" rev-parse --show-toplevel 2>/dev/null) && ! git -C "$out" check-ignore -q "$out"; then
  echo "test-films.sh: $out is inside the repository $top. Choose another place." >&2; exit 2
fi
command -v ffmpeg >/dev/null || { echo "test-films.sh: no ffmpeg." >&2; exit 2; }
font=$(fc-match -f '%{file}' 'DejaVu Sans Mono' 2>/dev/null)
ffmpeg -hide_banner -filters 2>/dev/null | grep ' drawtext ' >/dev/null || { echo "test-films.sh: this ffmpeg has no drawtext." >&2; exit 2; }

# The mark says that what is here is ours to throw away.
mark=$out/.showtime-films
if [ ! -f "$mark" ]; then
  for old in tablet usb sd LINES.txt; do
    if [ -e "$out/$old" ] || [ -L "$out/$old" ]; then
      echo "test-films.sh: $out/$old is there, and this script did not make it. Choose another place." >&2; exit 2
    fi
  done
  : >"$mark" || exit 2
fi
rm -rf "$out/tablet" "$out/usb" "$out/sd" "$out/LINES.txt"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
number=0

ff() { ffmpeg -nostdin -hide_banner -loglevel error -y "$@" || { echo "test-films.sh: ffmpeg failed" >&2; exit 1; }; }

# picture LABEL SECONDS [SIZE] [FPS] [VIDEO OPTIONS…] -> $work/picture.mkv, with a tone of its own
picture() {
  local label=$1 seconds=$2 size=${3:-640x360} fps=${4:-15}
  shift $(($# < 4 ? $# : 4))
  local codec=("$@") hue=$((number * 47 % 360)) high=${size#*x} wide=${size%x*}
  [ ${#codec[@]} -gt 0 ] || codec=(-c:v libx264 -preset veryfast -crf 34 -profile:v main -pix_fmt yuv420p -g $((fps * 2)))
  [ $high -lt $wide ] || high=$((wide * 9 / 10))
  printf '%s' "$label" >"$work/label"
  tone=$((220 + number * 20))
  ff -f lavfi -i "testsrc=size=$size:rate=$fps:duration=$seconds" -f lavfi -i "sine=frequency=$tone:sample_rate=44100:duration=$seconds" \
    -vf "hue=h=$hue:s=0.5,drawbox=y=ih*0.3:h=ih*0.4:w=iw:color=black@0.7:t=fill,drawtext=fontfile=$font:textfile=$work/label:fontcolor=white:fontsize=$((high / 14)):x=(w-tw)/2:y=h*0.35,drawtext=fontfile=$font:text='%{pts\\:hms}':fontcolor=yellow:fontsize=$((high / 7)):x=(w-tw)/2:y=h*0.48" \
    "${codec[@]}" -c:a aac -b:a 48k -ac 1 "$work/picture.mkv"
}

# A day apart each, so that "newest" has one right answer: the later it is made here, the newer.
done_with() {
  local file
  for file in "$@"; do touch -d "2026-06-01 12:00 UTC + $number days" "$file"; done
  number=$((number + 1))
  echo "${1#"$out"/}"
}

# film PATH LABEL SECONDS [SIZE] [FPS]
film() {
  mkdir -p "$(dirname "$out/$1")"
  picture "${@:2}"
  ff -i "$work/picture.mkv" -c copy -movflags +faststart "$out/$1"
  done_with "$out/$1"
}

at() { printf '%02d:%02d:%02d%s000' $(($1 / 3600)) $(($1 / 60 % 60)) $(($1 % 60)) "$2"; }

# srt FILE FILM LINE LINE…: one line every 6 seconds, from second 2, for 4 seconds
srt() {
  local file=$1 film=$2 n=0 line
  shift 2
  for line in "$@"; do
    printf '%d\n%s --> %s\n%s\n\n' $((n + 1)) "$(at $((n * 6 + 2)) ,)" "$(at $((n * 6 + 6)) ,)" "$line"
    printf '%s\t%ss\t%s\n' "$film" $((n * 6 + 2)) "$line" >>"$out/LINES.txt"
    n=$((n + 1))
  done >"$file"
}

# ass FILE SRT: the same lines, with a style that is easy to know again (yellow, slanted)
ass() {
  ff -i "$2" "$1"
  sed -i 's/^Style: Default,.*/Style: Default,DejaVu Sans,20,\&H0000FFFF,\&H000000FF,\&H00000000,\&H80000000,-1,-1,0,0,100,100,0,0,1,2,1,2,20,20,18,1/' "$1"
}

chapters() {
  echo ';FFMETADATA1'
  local start=0 name
  for name in 'The harbour' 'Out at sea' 'The storm' 'Home again'; do
    printf '[CHAPTER]\nTIMEBASE=1/1\nSTART=%d\nEND=%d\ntitle=%s\n' $start $((start + 15)) "$name"
    start=$((start + 15))
  done
}

mkdir -p "$out"/{tablet,usb,sd}

# ---- On the tablet
film "tablet/Movies/Harbour Lights.mp4" "Harbour Lights" 30
film "tablet/Movies/Paper Boats.mkv" "Paper Boats" 25
film "tablet/Movies/The Long Road.mp4" "The Long Road" 600 640x360 5
picture "Two Voices" 45
ff -i "$work/picture.mkv" -f lavfi -i "sine=frequency=330:duration=45" -f lavfi -i "sine=frequency=990:duration=45" \
  -map 0:v -map 1:a -map 2:a -c:v copy -c:a aac -b:a 48k -metadata:s:a:0 language=eng -metadata:s:a:0 title="English, low tone" \
  -metadata:s:a:1 language=deu -metadata:s:a:1 title="Deutsch, high tone" -disposition:a:0 default -disposition:a:1 0 "$out/tablet/Movies/Two Voices.mkv"
done_with "$out/tablet/Movies/Two Voices.mkv"
film "tablet/DCIM/Camera/VID_20260812_103200.mp4" "VID 2026-08-12 10:32" 22
for n in 1 2 3; do film "tablet/Movies/Night Bus/Night Bus Part $n.mp4" "Night Bus, part $n" $((30 + n)); done
mkdir -p "$out/tablet/Movies/Empty Folder"
echo "This is not a film." >"$out/tablet/Movies/Read me.txt"
# Cut off in the middle: the index at its end is missing.
picture "Broken Reel" 20
ff -i "$work/picture.mkv" -c copy "$work/whole.mp4"
head -c $(($(stat -c %s "$work/whole.mp4") * 6 / 10)) "$work/whole.mp4" >"$out/tablet/Movies/Broken Reel.mp4"
done_with "$out/tablet/Movies/Broken Reel.mp4"

# ---- On the USB drive
chapters >"$work/chapters"
for kind in mp4 mkv; do
  picture "Chapters ($kind)" 60
  ff -i "$work/picture.mkv" -i "$work/chapters" -map 0 -map_metadata 1 -map_chapters 1 -c copy "$out/usb/Four Chapters $kind.$kind"
  done_with "$out/usb/Four Chapters $kind.$kind"
done

picture "Subtitles inside: srt" 32
srt "$work/a.srt" "Inside Srt.mkv" "The purple walrus sings at dawn." "Nobody feeds the lighthouse keeper." "Bring me seven copper spoons."
srt "$work/b.srt" "Inside Srt.mkv" "Das lila Walross singt am Morgen." "Niemand weckt den Leuchtturm." "Bring mir sieben Kupferlöffel."
ff -i "$work/picture.mkv" -i "$work/a.srt" -i "$work/b.srt" -map 0 -map 1 -map 2 -c copy -c:s srt -metadata:s:s:0 language=eng -metadata:s:s:1 language=deu "$out/usb/Inside Srt.mkv"
done_with "$out/usb/Inside Srt.mkv"

picture "Subtitles inside: ass" 33
srt "$work/a.srt" "Inside Ass.mkv" "A velvet tractor crossed the moon." "The cactus knows your secret name." "We sail on lemonade tonight."
ass "$work/a.ass" "$work/a.srt"
ff -i "$work/picture.mkv" -i "$work/a.ass" -map 0 -map 1 -c copy -metadata:s:s:0 language=eng "$out/usb/Inside Ass.mkv"
done_with "$out/usb/Inside Ass.mkv"

picture "Subtitles inside: mov_text" 34
srt "$work/a.srt" "Inside Text.mp4" "My umbrella speaks fluent Latin." "Eleven geese stole the piano." "The bakery opens at midnight, captain."
ff -i "$work/picture.mkv" -i "$work/a.srt" -map 0 -map 1 -c copy -c:s mov_text -metadata:s:s:0 language=eng "$out/usb/Inside Text.mp4"
done_with "$out/usb/Inside Text.mp4"

film "usb/Beside Srt.mp4" "Subtitles beside: srt" 35
srt "$out/usb/Beside Srt.srt" "Beside Srt.mp4" "The elevator only goes sideways." "Grandmother raced the thunder." "Hide the marmalade, quickly."
film "usb/Beside Ass.mp4" "Subtitles beside: ass" 36
srt "$work/a.srt" "Beside Ass.mp4" "Turnips dream of being kings." "The river forgot its own name." "Count backwards from a banana."
ass "$out/usb/Beside Ass.ass" "$work/a.srt"
film "usb/Beside English.mp4" "Subtitles beside: en.srt" 37
srt "$out/usb/Beside English.en.srt" "Beside English.mp4" "A parrot signed the contract." "The stairs are made of music." "Please return my left shadow."

for s in 1 2; do for e in 1 2 3; do
  film "usb/Series/Northern Line/Season $s/Northern Line S0${s}E0$e.mp4" "Northern Line, $s x $e" $((19 + s * 3 + e))
done; done
film "usb/A Very Long Name About a Small Red Car That Drove All the Way From the Northern Coast to the Southern Desert and Never Once Stopped for Petrol Because Its Driver Was Afraid of the Dark.mp4" "A very long name" 38
film "usb/Other Languages/رحلة إلى البحر.mp4" "Arabic name" 39
film "usb/Other Languages/夜の電車.mp4" "Japanese name" 40
film "usb/Other Languages/Élève à Łódź – Ñandú & Öl.mp4" "Accented name" 41
mkdir -p "$out/usb/Nothing in Here"
echo "This is not a film." >"$out/usb/Shopping list.txt"
echo "{}" >"$out/usb/settings.json"
head -c 300000 /dev/urandom >"$out/usb/Garbage.mp4"
done_with "$out/usb/Garbage.mp4"

# ---- On the SD card
film "sd/Tall Tower.mp4" "Tall" 28 360x640
film "sd/Wide Valley.mp4" "Wide" 29 960x300
# Android 10 has no decoder for ProRes, and no car unit has one in its chip.
picture "ProRes: cannot be played" 12 480x270 10 -c:v prores_ks -profile:v 0
ff -i "$work/picture.mkv" -c copy "$out/sd/No Decoder Prores.mov"
done_with "$out/sd/No Decoder Prores.mov"
# The picture plays. Android 10 itself has no decoder for this sound (AC-3); some units do.
picture "AC-3 sound" 26
ff -i "$work/picture.mkv" -c:v copy -c:a ac3 -b:a 96k "$out/sd/Dolby Sound.mkv"
done_with "$out/sd/Dolby Sound.mkv"
# Android 10 takes this kind for sound, and asks differently before it deletes one.
for place in tablet/Movies sd; do
  picture "Old Reel (rm)" 27
  ff -i "$work/picture.mkv" -s 352x288 -c:v rv10 -b:v 200k -c:a ac3 -b:a 64k "$out/$place/Old Reel.rm"
  done_with "$out/$place/Old Reel.rm"
done
for n in 01 02 03 04 05 06 07 08 09 10 11 12 13 14; do film "sd/Shorts/Short $n.mp4" "Short $n" $((40 + 10#$n)) 480x270 10; done

echo "Done: $(find "$out" -type f ! -name .showtime-films | wc -l) files, $(du -sh "$out" | cut -f1), in $out"
