#!/system/bin/sh
#
# FYT++ bootloop protection — the on-unit watcher.
#
# Why it exists: dudu's in-app updater ships DELTA OTAs. A delta reads the active slot's boot image as
# its patch *source* and verifies its hash before applying. Magisk changed that boot, so the apply can
# fail ("Unrecoverable source hash mismatch found on partition"). To let the update apply cleanly, the
# moment update_engine starts applying, this writes the STOCK boot image back onto the active slot. The
# running system stays rooted (boot is already in RAM); update_engine then reads a stock source and the
# hash matches. After the reboot the unit is on stock (unrooted) boot — root is lost by design (no
# re-root); re-enable protection after rooting again.
#
# STABILITY FIRST — this only ever writes boot when ALL of these hold, so it can never flash a
# wrong-version image (the classic cause of a root bootloop):
#   1. the firmware running now is byte-for-byte the one protection was set up on (fingerprint match),
#   2. the stored image is a real Android boot image (ANDROID! magic, non-empty, sane size),
#   3. the boot by-name device for the active slot exists.
# Any mismatch disarms protection (removes the sentinel) and touches nothing. The image it writes is the
# exact stock boot of the current firmware — the same thing the "Restore stock boot" button writes — so
# the write itself is as safe as booting stock.

MODDIR=${0%/*}
SDDIR=/sdcard/FytPlusPlus
SENTINEL=$SDDIR/otaguard_active
LOG=$MODDIR/otaguard.log
PREFS=/data/misc/update_engine/prefs
STOCK=$MODDIR/stock_boot.img
STAMP=$MODDIR/stock_build
MARK=$MODDIR/.restored

log() { echo "$(date '+%m-%d %H:%M:%S') $*" >> "$LOG" 2>/dev/null; }
if [ -f "$LOG" ] && [ "$(wc -c < "$LOG" 2>/dev/null)" -gt 65536 ]; then : > "$LOG"; fi

slot=$(getprop ro.boot.slot_suffix)
BOOTDEV=/dev/block/by-name/boot$slot

# A version-specific fingerprint of the running firmware. Must match how EasyRoot records it at install.
cur_build() { printf '%s|%s' "$(getprop ro.build.fingerprint)" "$(getprop ro.fota.version)"; }

# Real Android boot image: present, non-empty, starts with the boot magic, and a sane size (8-128 MiB).
is_boot() {
  [ -s "$1" ] || return 1
  [ "$(head -c 8 "$1" 2>/dev/null)" = "ANDROID!" ] || return 1
  sz=$(wc -c < "$1" 2>/dev/null)
  [ "$sz" -ge 8388608 ] && [ "$sz" -le 134217728 ]
}

# Only the firmware this stock boot actually belongs to.
same_build() { [ -f "$STAMP" ] && [ "$(cat "$STAMP" 2>/dev/null)" = "$(cur_build)" ]; }

restore_stock() {
  is_boot "$STOCK" || { log "refuse: stored stock image is not a valid boot image"; return 1; }
  same_build || { log "refuse: firmware no longer matches the stored stock boot"; return 1; }
  [ -e "$BOOTDEV" ] || { log "refuse: boot device $BOOTDEV is missing"; return 1; }
  log "update in progress -> writing stock boot to $BOOTDEV"
  if dd if="$STOCK" of="$BOOTDEV" 2>>"$LOG"; then
    sync
    log "stock boot restored to active slot; the update's source hash now matches"
    return 0
  fi
  log "dd FAILED"
  return 1
}

# True only while update_engine is actively applying: the next-operation pref exists AND holds a
# non-negative op index. After a finished/aborted update the pref persists as -1, which is NOT updating.
updating() {
  f=$PREFS/update-state-next-operation
  [ -f "$f" ] || return 1
  v=$(cat "$f" 2>/dev/null)
  case "$v" in ''|*[!0-9]*) return 1 ;; esac
  return 0
}

maybe_restore() {
  if updating; then
    [ -f "$MARK" ] && return          # already restored for this update cycle
    restore_stock && : > "$MARK"
  else
    rm -f "$MARK" 2>/dev/null          # update over -> re-arm for the next one
  fi
}

# --- Arm check, once, at boot. Disarm (and do nothing further) unless everything is in order. ---
mkdir -p "$SDDIR" 2>/dev/null
if ! same_build; then
  rm -f "$SENTINEL" 2>/dev/null
  log "disarmed: running firmware differs from the one protection was set up on. Re-enable in FYT++ after rooting again."
  exit 0
fi
if ! is_boot "$STOCK"; then
  rm -f "$SENTINEL" 2>/dev/null
  log "disarmed: no valid stock boot image stored."
  exit 0
fi
printf '1' > "$SENTINEL"
log "armed on slot '$slot'"

# Wake immediately on any update_engine prefs activity (race-free); fall back to a slow poll.
if command -v inotifyd >/dev/null 2>&1 && [ -d "$PREFS" ]; then
  inotifyd - "$PREFS" 2>/dev/null | while read -r _line; do
    maybe_restore
  done
fi
while :; do
  maybe_restore
  sleep 2
done
