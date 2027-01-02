#!/usr/bin/env bash
# The one check: debug APK, what is inside it, lint, all unit and screenshot tests.
# Ends with a summary to paste in the pull request. Exit code 0 only when everything passed.
#
#   tools/check.sh           the usual check
#   tools/check.sh --clean   throws away everything built before, first
#
# VLC is fetched when it is not in app/libs. When that cannot be done, the build without VLC is checked, and the summary
# says so.
#
# Only one check runs on a machine at a time; the others wait their turn.
set -uo pipefail
cd "$(dirname "$0")/.." || exit 1

stop() { echo "check.sh: $*" >&2; exit 2; }

clean=
case "${1-}" in
  "") ;;
  --clean) clean=clean ;;
  *) stop "unknown option $1. To run some of the tests, use ./gradlew (see docs/DEVELOPING.md)." ;;
esac
[ $# -le 1 ] || stop "too many options."

if [ -z "${ANDROID_HOME-}" ] && [ -d /opt/android-sdk ]; then ANDROID_HOME=/opt/android-sdk; fi
[ -n "${ANDROID_HOME-}" ] || stop "no Android SDK. Set ANDROID_HOME, or install it in /opt/android-sdk (see docs/DEVELOPING.md)."
[ -d "$ANDROID_HOME/build-tools" ] || stop "no Android SDK in $ANDROID_HOME: it has no build-tools (see docs/DEVELOPING.md)."
export ANDROID_HOME
for tool in flock python3 unzip git java; do
  command -v $tool >/dev/null || stop "$tool is not installed."
done

# One at a time on the whole machine, whichever checkout it is started from. The system lets go of the lock when this
# script ends, however it ends. Gradle must not get hold of it (9>&-), because its daemon lives on.
lock=/tmp/showtime-check.lock
[ -e "$lock" ] || (umask 0; : >>"$lock")
exec 9<"$lock" || stop "cannot open $lock."
if ! flock -n 9; then
  echo "Another check is running. Waiting for it to finish."
  flock 9 || stop "cannot lock $lock."
fi

out=app/build
tools/get_vlc.sh || echo "Checking the build without VLC."
# With VLC there is one APK for each kind of processor (docs/DEVELOPING.md).
abis=
[ -f app/libs/libvlc.aar ] && abis="arm64-v8a armeabi-v7a x86_64"
apks=()
for abi in ${abis:-""}; do apks+=("$out/outputs/apk/debug/app-$abi-debug.apk"); done
[ -n "$abis" ] || apks=("$out/outputs/apk/debug/app-debug.apk")
lint=$out/reports/lint-results-debug.xml
tests=$out/test-results/testDebugUnitTest
state() { git rev-parse HEAD; git status --porcelain; git diff HEAD | git hash-object --stdin; }
before=$(state)
# Whatever the summary reads has to come from this run.
rm -rf "$out/outputs/apk" "$out"/reports/lint-results-debug.* "$tests" "$out/reports/tests" "$out/screens"

log=$(mktemp)
trap 'rm -f "$log"' EXIT

# Maven Central often answers 429, too many requests. Gradle says so in its output, Robolectric in the test results.
too_many_requests() {
  grep -qE 'status code:? 429|response code:? 429|429 Too Many|Too Many Requests' "$log" && return 0
  [ -d "$tests" ] && grep -rqE 'response code:? 429|429 Too Many' "$tests"
}

gradle() {
  local try
  for try in 1 2 3 4 5 6 7 8 9 10; do
    ./gradlew "$@" --continue 2>&1 9>&- | tee "$log" 9>&- && return 0
    too_many_requests || return 1
    [ "$try" = 10 ] && return 1
    echo "Maven sent 429, too many requests. Trying again in 30 seconds."
    sleep 30
    rm -rf "$tests"
  done
}

# No pictures of the design in an APK, and no way to the internet. VLC only as our own build, for one processor, with its
# licence.
inside_apk() {
  local apk=$1 files tools permissions
  files=$(unzip -Z1 "$apk") || return 1
  if grep -iE '\.(jpe?g|webp|gif)$|design/' <<<"$files"; then echo "$apk holds pictures that do not belong there."; return 1; fi
  tools=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
  permissions=$("$tools/aapt2" dump permissions "$apk") || return 1
  if grep -qF "'android.permission.INTERNET'" <<<"$permissions"; then echo "$apk asks for the internet."; return 1; fi
  if [ -z "$abis" ]; then
    if grep 'libvlc' <<<"$files"; then echo "$apk has VLC in it, but app/libs/libvlc.aar is not there."; return 1; fi
    return 0
  fi
  local abi=${apk##*/app-}; abi=${abi%-debug.apk}
  if [ "$(grep -E '/libvlc(jni)?\.so$' <<<"$files" | LC_ALL=C sort | tr '\n' ' ')" != "lib/$abi/libvlc.so lib/$abi/libvlcjni.so " ]; then
    echo "$apk does not have VLC for $abi, and only that."; return 1
  fi
  if ! grep -qx 'assets/licenses/VLC.txt' <<<"$files"; then echo "$apk lacks the licence of VLC."; return 1; fi
  if grep -E '\.(lua|sofa)$' <<<"$files"; then echo "$apk holds scripts of VLC that do not belong there."; return 1; fi
  if unzip -p "$apk" "lib/$abi/libvlc.so" | grep -aqE 'dvdcss_open|dvdnav_open|DVDOpen|pp_postprocess|x264 has been miscompiled'; then
    echo "$apk has GPL code in its VLC. Use our own build."; return 1
  fi
}
inside_apks() { local apk; for apk in "${apks[@]}"; do inside_apk "$apk" || return 1; done; }

build_ok=FAILED apk_ok=FAILED lint_ok=FAILED tests_ok=FAILED
gradle $clean assembleDebug && build_ok=passed
inside_apks && apk_ok=passed
gradle lintDebug && lint_ok=passed
# --rerun: really run them, never take the results of an earlier run from Gradle's cache.
gradle testDebugUnitTest --rerun && tests_ok=passed

changed=
[ "$before" = "$(state)" ] || changed=yes

python3 - "$build_ok" "$apk_ok" "$lint_ok" "$tests_ok" "$(IFS=:; echo "${apks[*]}")" "$lint" "$tests" "$changed" <<'PY'
import glob, os, subprocess, sys
import xml.etree.ElementTree as ET

build, inside, lint_ok, tests_ok, apk, lint, tests, changed = sys.argv[1:]
git = lambda *a: subprocess.run(["git", *a], capture_output=True, text=True).stdout.strip()

apks = apk.split(":")
if all(map(os.path.isfile, apks)):
    size = "; ".join(f"{a}, {os.path.getsize(a) / 1e6:.1f} MB" for a in apks)
else:
    build, size = "FAILED", "no APK"

try:
    found = [i.get("severity") for i in ET.parse(lint).getroot().iter("issue")]
    errors = sum(s in ("Error", "Fatal") for s in found)
    warnings = found.count("Warning")
    lint_says = f"{errors} errors, {warnings} warnings"
    if errors:
        lint_ok = "FAILED"
except (OSError, ET.ParseError):
    lint_ok, lint_says = "FAILED", "no report"

total = bad = skipped = 0
names = []
try:
    for file in glob.glob(os.path.join(tests, "*.xml")):
        suite = ET.parse(file).getroot()
        total += int(suite.get("tests"))
        skipped += int(suite.get("skipped"))
        bad += int(suite.get("failures")) + int(suite.get("errors"))
        names += [f"{c.get('classname')}.{c.get('name')}" for c in suite.iter("testcase")
                  if c.find("failure") is not None or c.find("error") is not None]
    tests_say = f"{total} run, {total - bad - skipped} passed, {bad} failed, {skipped} skipped" if total else "no results"
except ET.ParseError:
    total, tests_say = 0, "results cannot be read"
if bad or not total:
    tests_ok = "FAILED"

ok = not changed and {build, inside, lint_ok, tests_ok} == {"passed"}
dirty = " with changes that are not committed" if git("status", "--porcelain") else ""
vlc = "in the build" if ":" in apk else "not in the build"
print(f"""
Showtime check: {"PASSED" if ok else "FAILED"}
Commit:       {git("rev-parse", "--short=10", "HEAD")} on {git("branch", "--show-current") or "no branch"}{dirty}
VLC:          {vlc}
Debug APK:    {build} ({size})
Inside APK:   {inside} (no design pictures, no internet permission)
Lint:         {lint_ok} ({lint_says})
Tests:        {tests_ok} ({tests_say})""")
for name in sorted(names)[:20]:
    print(f"  failed: {name}")
if changed:
    print("The code changed while the check ran, so this says nothing. Run it again.")
sys.exit(not ok)
PY
