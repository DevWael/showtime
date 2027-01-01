#!/usr/bin/env bash
# An Android 10 emulator without KVM, for the cloud machines. All in software, so it is slow.
#
#   tools/emulator.sh create   downloads what is missing and makes the emulator, empty
#   tools/emulator.sh start    starts it in the background, from the snapshot if there is one
#   tools/emulator.sh wait     until Android can be used. After a full boot it makes the snapshot
#   tools/emulator.sh stop     stops it. The next start is from the snapshot again: what you installed is gone
#
#   --size 1024x600            another screen: an emulator of its own. Without it, 1280x720
#   --cold                     with start: a full boot, no snapshot
#
# One runs at a time, as emulator-5554. It needs the SDK command line tools (see docs/DEVELOPING.md).
set -uo pipefail

stop() { echo "emulator.sh: $*" >&2; exit 2; }

command= size=1280x720 cold=
while [ $# -gt 0 ]; do
  case "$1" in
    create|start|wait|stop) [ -z "$command" ] || stop "one command at a time."; command=$1 ;;
    --size) size=${2-}; shift ;;
    --cold) cold=yes ;;
    *) stop "unknown option $1." ;;
  esac
  shift
done
[ -n "$command" ] || stop "say create, start, wait or stop."
[[ $size =~ ^[0-9]+x[0-9]+$ ]] || stop "a size looks like 1280x720."
[ -z "$cold" ] || [ "$command" = start ] || stop "--cold goes with start."

if [ -z "${ANDROID_HOME-}" ] && [ -d /opt/android-sdk ]; then ANDROID_HOME=/opt/android-sdk; fi
[ -n "${ANDROID_HOME-}" ] || stop "no Android SDK. Set ANDROID_HOME, or install it in /opt/android-sdk (see docs/DEVELOPING.md)."
tools=$ANDROID_HOME/cmdline-tools/latest/bin
[ -x "$tools/sdkmanager" ] || stop "no command line tools in $ANDROID_HOME (see docs/DEVELOPING.md)."
export ANDROID_HOME ANDROID_SDK_ROOT=$ANDROID_HOME

name=showtime-$size
avds=${ANDROID_AVD_HOME:-$HOME/.android/avd}
export ANDROID_AVD_HOME=$avds
avd=$avds/$name.avd
log=/tmp/$name.log
pidfile=/tmp/showtime-emulator.pid
image="system-images;android-29;default;x86_64"
snapshot=ready

adb() { timeout "${limit:-60}" "$ANDROID_HOME/platform-tools/adb" -s emulator-5554 "$@" </dev/null; }

# The name of the emulator this script started, if it still runs.
running() {
  local pid
  pid=$(cat "$pidfile" 2>/dev/null) && [ -n "$pid" ] || return 1
  { tr '\0' '\n' <"/proc/$pid/cmdline"; } 2>/dev/null | grep -x 'showtime-[0-9]*x[0-9]*'
}

create() {
  [ -z "$(running)" ] || stop "$(running) is running. Stop it first."
  if [ ! -x "$ANDROID_HOME/platform-tools/adb" ] || [ ! -x "$ANDROID_HOME/emulator/emulator" ] ||
     [ ! -f "$ANDROID_HOME/system-images/android-29/default/x86_64/system.img" ]; then
    yes | "$tools/sdkmanager" --licenses >/dev/null 2>&1
    "$tools/sdkmanager" platform-tools emulator "$image" || stop "cannot download the emulator."
  fi
  mkdir -p "$avds"
  echo no | "$tools/avdmanager" create avd -f -n "$name" -k "$image" >/dev/null 2>"$log" || { tail -3 "$log"; stop "cannot make $name."; }
  # Sensors, camera and sound only cost time here.
  local settings="
hw.lcd.width=${size%x*}
hw.lcd.height=${size#*x}
hw.lcd.density=160
hw.initialOrientation=landscape
hw.cpu.ncore=4
hw.ramSize=4096
vm.heapSize=256
disk.dataPartition.size=6G
hw.gpu.enabled=yes
hw.gpu.mode=swiftshader_indirect
hw.audioInput=no
hw.audioOutput=no
hw.camera.back=none
hw.accelerometer=no
hw.accelerometer_uncalibrated=no
hw.gyroscope=no
hw.sensors.gyroscope_uncalibrated=no
hw.sensors.humidity=no
hw.sensors.light=no
hw.sensors.magnetic_field=no
hw.sensors.magnetic_field_uncalibrated=no
hw.sensors.orientation=no
hw.sensors.pressure=no
hw.sensors.proximity=no
hw.sensors.temperature=no"
  local line
  for line in $settings; do
    sed -i "/^${line%%=*}=/d" "$avd/config.ini"
    echo "$line" >>"$avd/config.ini"
  done
  echo "Made $name. Next: start, then wait."
}

start() {
  [ -f "$avd/config.ini" ] || stop "there is no $name. Create it first."
  [ -z "$(running)" ] || stop "$(running) is already running."
  local from=(-no-snapshot-load)
  if [ -z "$cold" ] && [ -d "$avd/snapshots/$snapshot" ]; then from=(-snapshot "$snapshot" -force-snapshot-load); fi
  # Without this the emulator refuses to run without KVM. Without KVM, a snapshot does not load again if the picture
  # memory was shared with the emulator ("Length mismatch" in the log), so that is off. Turning on threads for the
  # processor (-accel tcg,thread=multi) works, but makes it slower.
  export ANDROID_I_WANT_MY_TCG=yes
  setsid nohup "$ANDROID_HOME/emulator/emulator" -avd "$name" -port 5554 -accel off -gpu swiftshader_indirect -feature -GLDMA2,-GLDMA,-HasSharedSlotsHostMemoryAllocator,-GLDirectMem \
    -no-window -no-audio -no-boot-anim -no-metrics -no-snapshot-save "${from[@]}" >"$log" 2>&1 </dev/null &
  echo $! >"$pidfile"
  disown
  sleep 5
  if [ -z "$(running)" ]; then
    grep -q 'Failed to load snapshot' "$log" && stop "the snapshot did not load, and the emulator threw it away. Start again for a full boot."
    tail -3 "$log"
    stop "the emulator did not start. See $log."
  fi
  echo "Started $name. Its log is $log."
}

# The boot is over when the system says so and a window has the focus.
usable() {
  [ "$(limit=20 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] &&
    limit=30 adb shell dumpsys window 2>/dev/null | grep -q 'mCurrentFocus=Window'
}

wait_for_it() {
  [ -n "$(running)" ] || stop "no emulator is running. Start it first."
  [ "$(running)" = "$name" ] || stop "$(running) is running, not $name."
  local end=$((SECONDS + 1800))
  until usable; do
    [ -n "$(running)" ] || { tail -3 "$log"; stop "the emulator has stopped. See $log."; }
    [ $SECONDS -lt $end ] || stop "not ready after 30 minutes. See $log."
    sleep 3
  done
  if [ "$(adb shell settings get global showtime_ready | tr -d '\r')" != 1 ]; then
    # Slow is not broken: no "isn't responding" over the app, and Showtime is never stopped for being slow.
    # No check of each installed app, no network, no lock screen, and the screen stays on.
    adb shell 'settings put global hide_error_dialogs 1
      am set-debug-app --persistent app.showtime
      settings put global package_verifier_enable 0
      settings put global verifier_verify_adb_installs 0
      settings put global stay_on_while_plugged_in 7
      settings put system screen_off_timeout 2147483647
      settings put global captive_portal_mode 0
      svc wifi disable; svc data disable
      locksettings set-disabled true
      wm dismiss-keyguard
      settings put global showtime_ready 1' >/dev/null || stop "cannot change the settings."
  fi
  if [ ! -d "$avd/snapshots/$snapshot" ]; then
    # Android is still busy for a while after a boot. Let it finish, so that every later start is a calm one.
    echo "Android is up. Letting it settle before the snapshot."
    local load stuck
    while [ $SECONDS -lt $end ]; do
      # "System UI isn't responding" can come before it is switched off. Its process starts again by itself.
      stuck=$(adb shell dumpsys window 2>/dev/null | tr -d '\r' | sed -n 's/.*mCurrentFocus=.*Application Not Responding: \(.*\)}/\1/p')
      if [ -n "$stuck" ]; then
        adb shell "su 0 kill \$(pidof $stuck)"
      else
        load=$(adb shell cat /proc/loadavg | cut -d. -f1)
        [ "${load:-99}" -lt 2 ] && break
      fi
      sleep 10
    done
    limit=300 adb emu avd snapshot save "$snapshot" | grep -q OK || stop "cannot save the snapshot."
  fi
  echo "$name is ready: adb -s emulator-5554"
}

stop_it() {
  [ -n "$(running)" ] || { rm -f "$pidfile"; echo "No emulator is running."; return; }
  local pid end=$((SECONDS + 60))
  pid=$(cat "$pidfile")
  adb emu kill >/dev/null 2>&1
  while kill -0 "$pid" 2>/dev/null && [ $SECONDS -lt $end ]; do sleep 1; done
  if [ -n "$(running)" ]; then kill -9 "$pid"; fi
  rm -f "$pidfile"
  echo "Stopped."
}

case "$command" in
  create) create ;;
  start) start ;;
  wait) wait_for_it ;;
  stop) stop_it ;;
esac
