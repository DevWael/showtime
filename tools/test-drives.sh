#!/usr/bin/env bash
# A USB drive and an SD card for the emulator of tools/emulator.sh. Both can be in at the same time.
#
#   tools/test-drives.sh fill usb|sd [DIR]     puts the contents of DIR on it while it is out. An empty DIR: an empty drive
#   tools/test-drives.sh fill tablet [DIR]     copies DIR to the built-in storage and has Android read it
#   tools/test-drives.sh plug usb|sd           puts it in. Android mounts and reads it as it does a real one
#   tools/test-drives.sh unmount usb|sd        "safely remove": Android lets go of it, and it is still in
#   tools/test-drives.sh mount usb|sd          takes it back after an unmount
#   tools/test-drives.sh unplug usb|sd         unmounts, then takes it out
#   tools/test-drives.sh pull usb|sd           takes it out without a word to anybody
#   tools/test-drives.sh status
#
#   --label NAME       with fill: the name its owner gave it. Without one Android calls it "… USB drive" or "… SD card"
#   --hidden           with plug usb: as plain Android 10 does it, which mounts a USB drive but keeps it from apps.
#                      Without it, apps see the drive, which is what car units are changed to do
#
# DIR is /tmp/showtime-films/usb, sd or tablet unless you say so (tools/test-films.sh makes those).
#
# How: both are FAT images on loop devices. Android's own "virtual disk" is an SD card to it. For the USB drive, a line
# is added to the list of devices the volume daemon watches, for as long as the emulator runs; Android then takes the
# loop device for USB. From there on everything is real: mounting, broadcasts, the media scanner. What is not there is
# the USB plug itself (UsbManager sees nothing), its speed, and read errors halfway.
#
# Mind: putting in or taking out the SD card, and the first time the USB drive goes in, makes Android start all its
# storage anew ("vold reset" in the log). It may close Showtime then, which is not the app's fault. Test what must
# survive a drive coming or going with the USB drive, from the second time on.
set -uo pipefail

stop() { echo "test-drives.sh: $*" >&2; exit 2; }

command= drive= dir= option=
while [ $# -gt 0 ]; do
  case "$1" in
    --label) option=${2-}; [ -n "$option" ] || stop "--label needs a name."; shift ;;
    --hidden) option=--hidden ;;
    -*) stop "unknown option $1." ;;
    *) if [ -z "$command" ]; then command=$1; elif [ -z "$drive" ]; then drive=$1; elif [ -z "$dir" ]; then dir=$1; else stop "too many words."; fi ;;
  esac
  shift
done
case "$command" in fill|plug|unmount|mount|unplug|pull|status) ;; *) stop "say fill, plug, unmount, mount, unplug, pull or status." ;; esac
case "$command $drive" in "status "|*" usb"|*" sd"|"fill tablet") ;; *) stop "which one: usb or sd?" ;; esac
[ "$command $drive" != "fill tablet" ] || [ -z "$option" ] || stop "the tablet has no label."
[ "$command $drive $option" = "plug usb --hidden" ] || [[ $command = fill && $option =~ ^[A-Z0-9\ ]{0,11}$ || -z $option ]] || stop "--hidden goes with plug usb; a label goes with fill and is at most 11 capitals and numbers."

adb=${ANDROID_HOME:-/opt/android-sdk}/platform-tools/adb
adb() { timeout "${limit:-120}" "$adb" -s emulator-5554 "$@" </dev/null; }
adb get-state >/dev/null 2>&1 || stop "no emulator is running."

here=$(mktemp -d)
trap 'rm -rf "$here"' EXIT
cat >"$here/drive.sh" <<'DEVICE'
# Runs on the emulator as root, in the mount table of init.
command=$1 drive=$2 option=$3
home=/data/misc/vold
image=$home/showtime-$drive.img
start=1048576

disk() { # the disk as Android calls it, if it is in
  if [ $drive = usb ]; then sm list-disks | grep '^disk:7,56$'; else sm list-disks | grep '^disk:' | grep -v ':7,56$'; fi
}
volume() { local d=$(disk); [ -n "$d" ] && dumpsys mount | sed -n "s/.*VolumeInfo{\(public:[0-9,]*\)}.*/\1/p" | sort -u | while read v; do
  [ "$(vdisk $v)" = "$d" ] && echo $v; done; }
vdisk() { dumpsys mount | grep -A2 "VolumeInfo{$1}" | sed -n 's/.*diskId=\([^ ]*\).*/\1/p' | head -1; }
state() { sm list-volumes public | grep "^$1 " | cut -d' ' -f2; }
await() { local i=0; while [ $i -lt 40 ]; do [ "$(state "$(volume)")" = "$1" ] && return 0; sleep 0.5; i=$((i + 1)); done; echo "not $1 after 20 seconds" >&2; return 1; }
must_be_out() { [ -z "$(disk)" ] || { echo "the $drive drive is in. Unplug it first." >&2; exit 3; }; }
must_be_in() { [ -n "$(disk)" ] || { echo "the $drive drive is not in." >&2; exit 3; }; }

watch_usb() { # so that the volume daemon takes loop7 for a USB drive
  local line='/devices/virtual/block/loop7 auto auto defaults voldmanaged=usb:auto'
  # Android shows apps only the drives it could also adopt, and SD cards.
  [ "$option" = --hidden ] || line=$line,encryptable=userdata
  grep -qxF "$line" /vendor/etc/fstab.ranchu && return
  if grep -q loop7 /vendor/etc/fstab.ranchu; then
    sed /loop7/d $home/fstab >$home/fstab.old; cat $home/fstab.old >$home/fstab
  else
    cp /vendor/etc/fstab.ranchu $home/fstab
    chcon u:object_r:vendor_configs_file:s0 $home/fstab && chmod 644 $home/fstab
    mount -o bind $home/fstab /vendor/etc/fstab.ranchu || exit 1
  fi
  echo "$line" >>$home/fstab
  setprop ctl.restart vold
  local i=0
  while [ -z "$(sm list-disks | grep '^disk:7,56$')" ] && [ $i -lt 40 ]; do sleep 0.5; i=$((i + 1)); done
  # It takes the empty loop device for a drive nothing is on. Out with it.
  echo remove >/sys/block/loop7/uevent
  sleep 3
}

node() { [ -e /dev/block/loop7 ] || mknod /dev/block/loop7 b 7 56; } # Android removes it with the drive

take_out() {
  if [ $drive = usb ]; then
    echo remove >/sys/block/loop7/uevent
    i=0; while [ -n "$(disk)" ] && [ $i -lt 40 ]; do sleep 0.5; i=$((i + 1)); done
    node; losetup -d /dev/block/loop7
  else
    # Android throws the image away with the disk. Ours has a second name.
    sm set-virtual-disk false
    i=0; while [ -n "$(disk)" ] && [ $i -lt 40 ]; do sleep 0.5; i=$((i + 1)); done
  fi
}

case $command in
  fill)
    must_be_out
    rm -f $image
    truncate -s 256M $image
    # One FAT32 partition from 1 MB on, in an old-fashioned table, as on most sticks.
    printf '\000\376\377\377\014\376\377\377\000\010\000\000\000\370\007\000' | dd of=$image bs=1 seek=446 conv=notrunc 2>/dev/null
    printf '\125\252' | dd of=$image bs=1 seek=510 conv=notrunc 2>/dev/null
    losetup -o $start /dev/block/loop6 $image || exit 1
    newfs_msdos -F 32 -c 4 -O android ${option:+-L "$option"} /dev/block/loop6 >/dev/null 2>&1 || { losetup -d /dev/block/loop6; echo "cannot format it." >&2; exit 1; }
    mkdir -p /data/local/tmp/fill
    mount -t vfat -o utf8,shortname=mixed /dev/block/loop6 /data/local/tmp/fill || { losetup -d /dev/block/loop6; exit 1; }
    tar -C /data/local/tmp/fill -xof /data/local/tmp/films.tar; ok=$?
    echo "$(find /data/local/tmp/fill -type f | wc -l) files on the $drive drive"
    umount /data/local/tmp/fill; losetup -d /dev/block/loop6 2>/dev/null; rm -f /data/local/tmp/films.tar
    exit $ok ;;
  plug)
    must_be_out
    [ -f $image ] || { echo "fill it first." >&2; exit 3; }
    if [ $drive = usb ]; then
      watch_usb
      node
      losetup /dev/block/loop7 $image && echo add >/sys/block/loop7/uevent
    else
      rm -f $home/virtual_disk; ln $image $home/virtual_disk && sm set-virtual-disk true
    fi
    await mounted ;;
  unmount) must_be_in; v=$(volume); sm unmount $v; await unmounted ;;
  mount) must_be_in; v=$(volume); sm mount $v; await mounted ;;
  unplug) must_be_in; v=$(volume); [ "$(state $v)" = unmounted ] || sm unmount $v; await unmounted; take_out ;;
  pull) must_be_in; take_out ;;
esac
DEVICE

on_device() {
  adb push "$here/drive.sh" /data/local/tmp/drive.sh >/dev/null 2>&1 && adb shell "su 0 nsenter -t 1 -m sh /data/local/tmp/drive.sh $1 $2 '${3-}'; echo exit=\$?" >"$here/said"
  local code=$?
  tr -d '\r' <"$here/said" | grep -v '^exit='
  [ $code = 0 ] && tr -d '\r' <"$here/said" | grep '^exit=0$' >/dev/null
}

status() {
  # DiskInfo flags: 4 is an SD card, 8 is USB.
  adb shell dumpsys mount | tr -d '\r' | sed -n '/^Disks:/,/^Volumes:/p' | grep -E 'DiskInfo|flags'
  adb shell 'sm list-volumes public; for v in $(sm list-volumes public | cut -d" " -f3); do df -h /storage/$v | tail -1; done; echo films Android lists:; content query --uri content://media/external/video/media --projection volume_name | sed "s/.*=//" | sort | uniq -c'
}

case "$command" in
  status) status; exit ;;
  fill)
    dir=${dir:-/tmp/showtime-films/$drive}
    [ -d "$dir" ] || stop "there is no $dir. Make it with tools/test-films.sh."
    tar --format=ustar -C "$dir" -cf "$here/films.tar" . 2>/dev/null || tar --format=gnu -C "$dir" -cf "$here/films.tar" . || stop "cannot pack $dir."
    if [ "$drive" = tablet ]; then
      adb push "$here/films.tar" /data/local/tmp/films.tar >/dev/null 2>&1 || stop "cannot copy."
      adb shell 'tar -C /sdcard -xof /data/local/tmp/films.tar; ok=$?; rm /data/local/tmp/films.tar; exit $ok' || stop "cannot unpack on the tablet."
      # Files that arrive by a cable are read at once. These came by a back door, so Android has to be told.
      (cd "$dir" && find . -mindepth 1 -maxdepth 1 -printf '%P\n') | while read -r top; do
        adb shell "am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d 'file:///storage/emulated/0/${top//\'/\'\\\'\'}'" >/dev/null || exit 1
      done || stop "cannot tell Android about the films."
      exit
    fi
    adb push "$here/films.tar" /data/local/tmp/films.tar >/dev/null 2>&1 || stop "cannot copy."
    on_device fill "$drive" "$option" ;;
  *) on_device "$command" "$drive" "$option" && echo "$command $drive: done" ;;
esac
