#!/system/bin/sh
#
# Writes a boot image and proves that it arrived. Started by BootImages.flash, always detached (setsid):
# as a child of the app's adb connection it would be killed halfway once the app dies or stops waiting.
# The app only reads the status file, also after a restart.
# The bootloop protection (otaguard.sh) brings its own copy and uses it the same way.
#
# Usage: bootflash.sh ID KIND IMAGE IMAGE_SHA256 DEVICE STOCK STOCK_SHA256
#
# STOCK is written back if IMAGE doesn't arrive intact. States:
#   running   not finished; if the process is gone, it was interrupted and DEVICE may be damaged
#   refused   nothing was written, and DEVICE wasn't damaged before
#   done      DEVICE holds IMAGE
#   reverted  IMAGE didn't arrive, DEVICE holds STOCK
#   damaged   neither arrived

umask 022
trap '' HUP PIPE

# The status is kept next to the script, unless told otherwise (otaguard.sh).
DIR=${FYT_FLASH_DIR:-${0%/*}}
ID=$1
KIND=$2
IMAGE=$3
IMAGE_SHA=$4
DEVICE=$5
STOCK=$6
STOCK_SHA=$7

STATUS=$DIR/status
# Never deleted: a new file would be a new lock. Must match BootImages.LOCK_FILE.
LOCK=$DIR/flash.lock
BOOT=$(cat /proc/sys/kernel/random/boot_id)

# init kills everything in adbd's group when adbd restarts.
echo $$ 2>/dev/null > /sys/fs/cgroup/cgroup.procs

state() {
  printf 'id=%s\nkind=%s\nboot=%s\npid=%s\nstate=%s\ndetail=%s\n' "$ID" "$KIND" "$BOOT" "$$" "$1" "$2" > "$STATUS.$$" &&
    mv -f "$STATUS.$$" "$STATUS"
}

finish() {
  [ "$1" = refused ] && [ -n "$was_damaged" ] && set -- damaged "$2"
  state "$1" "$2"
  sync
  exit 0
}

sha() { sha256sum "$1" 2>/dev/null | cut -c1-64; }
size() { stat -L -c %s "$1" 2>/dev/null; }

check() {
  [ -n "$2" ] && [ "$(sha "$1")" = "$2" ] || finish refused "$3 image is damaged"
  [ "$(size "$1")" -le "$capacity" ] || finish refused "$3 image is larger than the partition"
}

write() {
  dd if="$1" of="$DEVICE" bs=1048576 conv=fsync 2>/dev/null || return 1
  sync
  # Read it back from the storage, not from memory.
  blockdev --flushbufs "$DEVICE" 2>/dev/null
  [ "$(head -c "$(size "$1")" "$DEVICE" | sha256sum | cut -c1-64)" = "$2" ]
}

main() {
  # One at a time. The lock ends with the last process that has it open, so a dd that outlives this script
  # still keeps others out.
  flock -n 9 || exit 1

  # Writing nothing doesn't repair what an earlier write of this boot left behind. With the lock held, one
  # that is still "running" was interrupted.
  was_damaged=
  grep -qx "boot=$BOOT" "$STATUS" 2>/dev/null && grep -qxE 'state=(running|damaged)' "$STATUS" && was_damaged=1

  # Without a status nobody could tell afterwards what happened.
  state running "" || exit 1

  [ -b "$DEVICE" ] || finish refused "no such partition"
  blockdev --setrw "$DEVICE" 2>/dev/null
  [ "$(blockdev --getro "$DEVICE" 2>/dev/null)" = 0 ] || finish refused "partition is read-only"
  capacity=$(blockdev --getsize64 "$DEVICE" 2>/dev/null)
  [ "${capacity:-0}" -gt 0 ] || finish refused "partition size unknown"

  # Both are checked before the first write: without a good way back nothing is written.
  check "$STOCK" "$STOCK_SHA" stock
  check "$IMAGE" "$IMAGE_SHA" new

  write "$IMAGE" "$IMAGE_SHA" && finish done ""
  if write "$STOCK" "$STOCK_SHA"; then
    [ "$STOCK_SHA" = "$IMAGE_SHA" ] && finish done ""
    finish reverted ""
  fi
  finish damaged ""
}

# Opened like this and not with "exec 9>": Android's shell doesn't pass such a file on to flock.
main 9>"$LOCK"
# Only gets here if the lock file couldn't be opened.
exit 1
