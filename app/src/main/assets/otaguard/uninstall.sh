#!/system/bin/sh
# Magisk runs this when the module is removed. Stop the watcher and disarm.
pkill -f otaguard.sh 2>/dev/null
rm -f /sdcard/FytPlusPlus/otaguard_active 2>/dev/null
