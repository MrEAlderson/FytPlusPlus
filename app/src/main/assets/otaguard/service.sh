#!/system/bin/sh
# Magisk runs this at every boot (late_start service, as root). It starts the bootloop-protection
# watcher once /data and /sdcard are ready.
MODDIR=${0%/*}
( "$MODDIR/otaguard.sh" ) >/dev/null 2>&1 &
