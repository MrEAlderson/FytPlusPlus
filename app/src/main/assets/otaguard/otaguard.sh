#!/system/bin/sh
#
# FYT++ bootloop protection — the on-unit watcher.
#
# Why it exists: dudu's in-app updater ships DELTA OTAs. A delta reads the active slot's boot image as
# its patch *source* and verifies its hash before applying. Magisk changed that boot, so the apply can
# fail ("Unrecoverable source hash mismatch found on partition"). To let the update apply cleanly, this
# writes the STOCK boot image back onto the active slot as soon as an update begins. The running system
# stays rooted (boot is already in RAM). After the reboot the unit is on stock (unrooted) boot — root is
# lost by design (no re-root); re-enable protection after rooting again.
#
# When: update_engine notes the ID of a new update in "update-check-response-hash" before it prepares the
# partitions and reads any source. Its progress ("update-state-next-operation") comes too late: boot is
# the first partition of this firmware's updates. It is also still there after an interrupted update, so
# acting on it could remove root long after. update_engine is paused while boot is written.
#
# STABILITY FIRST — this only ever writes boot when ALL of these hold:
#   1. the firmware running now is the one the stock boot was backed up from (fingerprint match),
#   2. the stored image still has the checksum it was verified with,
#   3. the boot by-name device for the active slot exists.
# The writing itself is done by bootflash.sh, like in the app: it reads back and compares what it wrote.

MODDIR=${0%/*}
# Readable without root, so the app can tell whether this is running. Not on /sdcard, which isn't there
# yet when this starts.
GUARD_DIR=/data/local/tmp/fytplusplus_guard
FLASH_DIR=/data/local/tmp/fytplusplus_flash
PREFS=/data/misc/update_engine/prefs
BOOTDEV=/dev/block/by-name/boot$(getprop ro.boot.slot_suffix)
NEW_UPDATE=update-check-response-hash

LOG=$MODDIR/otaguard.log
STOCK=$MODDIR/stock_boot.img
STAMP=$MODDIR/stock_build
SHA=$(cat "$MODDIR/stock_sha256" 2>/dev/null)

umask 022
log() { echo "$(date '+%m-%d %H:%M:%S') $*" >> "$LOG" 2>/dev/null; }
if [ -f "$LOG" ] && [ "$(wc -c < "$LOG" 2>/dev/null)" -gt 65536 ]; then : > "$LOG"; fi

# The app only believes a state of the current boot, and "armed" only while the process exists.
state() {
  mkdir -p "$GUARD_DIR"
  printf 'boot=%s\npid=%s\nstate=%s\n' "$(cat /proc/sys/kernel/random/boot_id)" "$$" "$1" > "$GUARD_DIR/status.$$" &&
    mv -f "$GUARD_DIR/status.$$" "$GUARD_DIR/status"
}

disarm() {
  state disarmed
  log "disarmed: $*"
  exit 0
}

# A version-specific fingerprint of the running firmware. Must match Firmware.stamp in BootImages.kt.
cur_build() { printf '%s|%s' "$(getprop ro.build.fingerprint)" "$(getprop ro.fota.version)"; }

restore_stock() {
  size=$(stat -c %s "$STOCK")
  if [ "$(head -c "$size" "$BOOTDEV" | sha256sum | cut -c1-64)" = "$SHA" ]; then
    log "boot is stock already"
    return
  fi
  mkdir -p "$FLASH_DIR"
  id=guard_$(date +%s)
  # It gives up at once while the app is writing.
  for _ in 1 2 3 4 5 6 7 8 9 10; do
    FYT_FLASH_DIR=$FLASH_DIR sh "$MODDIR/bootflash.sh" "$id" RESTORE "$STOCK" "$SHA" "$BOOTDEV" "$STOCK" "$SHA" && break
    sleep 1
  done
  if grep -q "^id=$id\$" "$FLASH_DIR/status" 2>/dev/null; then
    log "writing stock boot: $(sed -n 's/^state=//p' "$FLASH_DIR/status") $(sed -n 's/^detail=//p' "$FLASH_DIR/status")"
  else
    log "writing stock boot: the app was still writing"
  fi
}

on_new_update() {
  log "a new update begins"
  engine=$(pidof update_engine)
  # Whatever happens to this script, update_engine must not stay paused.
  trap '[ -n "$engine" ] && kill -CONT $engine 2>/dev/null' EXIT
  trap 'exit 1' HUP INT TERM
  [ -n "$engine" ] && kill -STOP $engine 2>/dev/null
  restore_stock
  [ -n "$engine" ] && kill -CONT $engine 2>/dev/null
  trap - EXIT HUP INT TERM
}

# --- Arm check, once, at boot. Do nothing further unless everything is in order. ---
[ "$(cat "$STAMP" 2>/dev/null)" = "$(cur_build)" ] ||
  disarm "running firmware differs from the one protection was set up on. Re-enable in FYT++ after rooting again."
[ -n "$SHA" ] && [ "$(sha256sum "$STOCK" 2>/dev/null | cut -c1-64)" = "$SHA" ] || disarm "the stored stock boot image is damaged."
[ -b "$BOOTDEV" ] || disarm "boot device $BOOTDEV is missing."
command -v inotifyd >/dev/null 2>&1 || disarm "no inotifyd on this firmware."

state armed
log "armed, boot device $BOOTDEV"

# Only writes, moves and new files: reading would wake this up by itself, endlessly. The doubled w is
# deliberate, toybox on Android 13 skips the first letter.
while :; do
  if [ -d "$PREFS" ]; then
    inotifyd - "$PREFS:wwmyn" 2>/dev/null | while read -r event _ name; do
      [ "$name" = "$NEW_UPDATE" ] || continue
      # Creating the file also reports "n"; the one that matters is when it was written or moved in.
      case $event in *w*|*m*) on_new_update ;; esac
    done
  fi
  # The folder isn't there yet, or was replaced.
  sleep 5
done
