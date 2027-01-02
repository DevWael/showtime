#!/usr/bin/env bash
# Makes a short film of each kind VLC is there for, to try on a head unit. Needs ffmpeg and ffprobe.
#
#   tools/make_vlc_samples.sh FOLDER     a folder outside the repository, such as a USB stick
#
# The pictures and sounds are made up by ffmpeg, so they belong to nobody. Each result is checked with ffprobe. What
# ffmpeg cannot make is said, never replaced by something that looks like it. Exit code 1 when something went wrong.
set -uo pipefail

stop() { echo "make_vlc_samples.sh: $*" >&2; exit 2; }
[ $# -eq 1 ] || stop "give one folder to put the films in."
for tool in ffmpeg ffprobe python3; do command -v $tool >/dev/null || stop "$tool is not installed."; done
repo=$(cd "$(dirname "$0")/.." && pwd -P)
mkdir -p "$1" || stop "cannot make $1."
out=$(cd "$1" && pwd -P)
case "$out/" in "$repo"/*) stop "choose a folder outside the repository." ;; esac

seconds=20
picture=(-f lavfi -i "testsrc2=size=640x360:rate=25:duration=$seconds")
# The second sound is higher, so it can be heard which one plays.
sound=(-f lavfi -i "sine=frequency=440:sample_rate=48000:duration=$seconds")
high=(-f lavfi -i "sine=frequency=880:sample_rate=48000:duration=$seconds")
bad=0
encoders=$(ffmpeg -hide_banner -encoders 2>/dev/null)

words=$(mktemp --suffix=.srt)
trap 'rm -f "$words"' EXIT
for ((i = 0; i < seconds; i += 2)); do
  printf '%d\n00:00:%02d,000 --> 00:00:%02d,500\nLine at second %d\n\n' $((i / 2 + 1)) $i $((i + 1)) $i
done >"$words"

no() { printf '%-22s NOT MADE: %s\n' "$1" "$2"; }

# make NAME "CODECS FFPROBE MUST FIND" "ENCODERS NEEDED" ffmpeg-options…
make() {
  local name=$1 expected=$2 needs=$3 e
  shift 3
  for e in $needs; do
    grep -qE "^ [VAS][A-Z.]{5} $e " <<<"$encoders" || { no "$name" "this ffmpeg has no encoder $e"; return; }
  done
  if ! ffmpeg -hide_banner -loglevel error -nostdin -y "$@" "$out/$name"; then
    rm -f "$out/$name"
    no "$name" "ffmpeg failed"
    bad=1
    return
  fi
  check "$name" "$expected"
}

check() {
  local name=$1 expected=$2 found
  # ffprobe names the streams of a transport stream twice.
  found=$(ffprobe -v error -show_entries stream=index,codec_name,pix_fmt -of csv=p=0 "$out/$name" |
    grep . | sort -t, -k1,1n -u | cut -d, -f2- | sed 's/,$//' | paste -sd' ')
  if [ "$(tr ' ' '\n' <<<"$found" | sed 's/,.*//' | paste -sd' ')" = "$expected" ]; then
    printf '%-22s %s\n' "$name" "$found"
  else
    printf '%-22s WRONG: ffprobe finds "%s", not "%s"\n' "$name" "$found" "$expected"
    bad=1
  fi
}

both=("${picture[@]}" "${sound[@]}")
av=(-map 0:v -map 1:a)
small=(-b:v 1500k -b:a 128k)

make film.wmv "wmv2 wmav2" "wmv2 wmav2" "${both[@]}" "${av[@]}" -c:v wmv2 -c:a wmav2 "${small[@]}"
make film.asf "msmpeg4v3 wmav2" "msmpeg4 wmav2" "${both[@]}" "${av[@]}" -c:v msmpeg4 -c:a wmav2 "${small[@]}"
make film.ogv "theora vorbis" "libtheora libvorbis" "${both[@]}" "${av[@]}" -c:v libtheora -c:a libvorbis "${small[@]}" -f ogg
# An .ogm wraps another kind of picture in an Ogg file in a way ffmpeg's Ogg writer does not know.
no film.ogm "ffmpeg can read .ogm but not write it. Use a real one, or make one with ogmmerge"
make film.m2v "mpeg2video" "mpeg2video" "${picture[@]}" -c:v mpeg2video -b:v 2M
make film.rm "rv20 ac3" "rv20 ac3" -f lavfi -i "testsrc2=size=352x288:rate=25:duration=$seconds" "${sound[@]}" "${av[@]}" -c:v rv20 -c:a ac3 "${small[@]}" -f rm
# RealVideo 9 and 10, which is what an .rmvb holds, can only be read.
if grep -qE '^ V[A-Z.]{5} rv[34]0 ' <<<"$encoders"; then no film.rmvb "ffmpeg has learnt RealVideo 9; add it here"; bad=1
else no film.rmvb "ffmpeg can read RealVideo 9 and 10 but not write it. Use a real one"; fi

ts=(-c:v libx264 -preset veryfast -pix_fmt yuv420p -c:a ac3 "${small[@]}" -f mpegts)
make plain.mts "h264 ac3" "libx264 ac3" "${both[@]}" "${av[@]}" "${ts[@]}"
make wide.m2ts "h264 ac3" "libx264 ac3" "${both[@]}" "${av[@]}" "${ts[@]}" -mpegts_m2ts_mode 1
# The ending says nothing about the packets, so look.
python3 - "$out" <<'PY' || bad=1
import os, sys
wrong = False
for name, size, first in (("plain.mts", 188, 0), ("wide.m2ts", 192, 4)):
    path = os.path.join(sys.argv[1], name)
    if not os.path.isfile(path): continue
    data = open(path, "rb").read(size * 50)
    good = all(data[i] == 0x47 for i in range(first, len(data), size))
    print(f"{name:22} {'packets of' if good else 'WRONG: not packets of'} {size} bytes")
    wrong |= not good
sys.exit(wrong)
PY

h264=(-c:v libx264 -preset veryfast -pix_fmt yuv420p -b:v 1500k)
make dts.mkv "h264 dts dts subrip" "libx264 dca subrip" "${both[@]}" "${high[@]}" -i "$words" -map 0:v -map 1:a -map 2:a -map 3:s "${h264[@]}" \
  -c:a dca -strict -2 -b:a 768k -ac 2 -c:s srt -metadata:s:a:0 language=eng -metadata:s:a:1 language=ita -metadata:s:s:0 language=eng
make ac3.mkv "h264 ac3 subrip" "libx264 ac3 subrip" "${both[@]}" -i "$words" -map 0:v -map 1:a -map 2:s "${h264[@]}" \
  -c:a ac3 -b:a 192k -c:s srt -metadata:s:a:0 language=eng -metadata:s:s:0 language=eng
make mpeg2.mpg "mpeg2video mp2" "mpeg2video mp2" "${both[@]}" "${av[@]}" -c:v mpeg2video -b:v 2M -c:a mp2 -b:a 192k -f vob
make divx5.avi "mpeg4 mp3" "mpeg4 libmp3lame" "${both[@]}" "${av[@]}" -c:v mpeg4 -vtag DX50 -c:a libmp3lame "${small[@]}"
make divx3.avi "msmpeg4v3 mp3" "msmpeg4 libmp3lame" "${both[@]}" "${av[@]}" -c:v msmpeg4 -vtag DIV3 -c:a libmp3lame "${small[@]}"
make h264-10bit.mkv "h264 aac" "libx264 aac" "${both[@]}" "${av[@]}" -c:v libx264 -preset veryfast -pix_fmt yuv420p10le -c:a aac "${small[@]}"
make hevc-10bit.mkv "hevc aac" "libx265 aac" "${both[@]}" "${av[@]}" -c:v libx265 -preset veryfast -x265-params log-level=error -pix_fmt yuv420p10le -c:a aac "${small[@]}"
for name in h264-10bit.mkv hevc-10bit.mkv; do
  [ -f "$out/$name" ] || continue
  depth=$(ffprobe -v error -select_streams v -show_entries stream=pix_fmt -of csv=p=0 "$out/$name")
  [ "$depth" = yuv420p10le ] || { echo "$name: WRONG, it has $depth"; bad=1; }
done
exit $bad
